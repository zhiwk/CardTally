package com.example.cardtally.ai

import com.example.cardtally.diagnostics.AppDiagnostics
import com.example.cardtally.diagnostics.DiagnosticEvent
import com.example.cardtally.diagnostics.DiagnosticOutcome
import com.example.cardtally.network.AiThinkingProfiles
import com.example.cardtally.network.MiniMaxConfig
import com.example.cardtally.network.MiniMaxErrorType
import com.example.cardtally.network.MiniMaxPayloadParser
import com.example.cardtally.network.AiRequestTimeoutPolicy
import com.example.cardtally.network.AiRequestTimeouts
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException

/** Tools use non-streaming Chat Completions; ordinary chat keeps its existing streaming path. */
class RecordToolClient {
    sealed class Result {
        data class Success(val reply: RecordToolProtocol.Reply) : Result()
        data class Failure(val type: MiniMaxErrorType, val statusCode: Int? = null,
                           val protocolReason: RecordToolProtocol.FailureReason? = null) : Result()
    }
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false).build()
    @Volatile
    private var timeoutProvider: () -> AiRequestTimeouts = { AiRequestTimeoutPolicy.DEFAULTS }

    internal fun configureTimeoutProvider(provider: () -> AiRequestTimeouts) {
        timeoutProvider = provider
    }

    internal fun buildRequestBody(
        config: MiniMaxConfig,
        messages: JSONArray,
        allowWrites: Boolean,
        allowRecordRows: Boolean = true,
        allowAggregate: Boolean = true,
        allowRecordOptions: Boolean = true
    ): JSONObject {
        val body = JSONObject().put("model", config.model).put("messages", JSONArray(messages.toString()))
            .put(
                "tools",
                RecordToolProtocol.tools(
                    allowWrites, allowRecordRows, allowAggregate, allowRecordOptions
                )
            ).put("tool_choice", "auto").put("stream", false)
        return AiThinkingProfiles.applyTo(
            body, config.model, config.requestUrl, config.thinkingEffort
        )
    }

    fun send(
        config: MiniMaxConfig,
        messages: JSONArray,
        allowWrites: Boolean = true,
        allowRecordRows: Boolean = true,
        allowAggregate: Boolean = true,
        allowRecordOptions: Boolean = true,
        callback: (Result) -> Unit
    ): Call {
        val requestTimeouts = AiRequestTimeoutPolicy.normalizeStored(timeoutProvider())
        AppDiagnostics.event(DiagnosticEvent.AI_TOOLS, DiagnosticOutcome.STARTED)
        val body = buildRequestBody(
            config, messages, allowWrites, allowRecordRows, allowAggregate, allowRecordOptions
        )
        val request = Request.Builder().url(config.requestUrl)
            .header("Authorization", "Bearer ${config.apiKey}").header("Accept", "application/json")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        val requestClient = AiRequestTimeoutPolicy.applyTo(
            client, requestTimeouts
        )
        return requestClient.newCall(request).also { call -> call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val failure = requestFailure(call, e)
                AppDiagnostics.event(DiagnosticEvent.AI_TOOLS,
                    if (failure.type == MiniMaxErrorType.CANCELLED) DiagnosticOutcome.CANCELLED else DiagnosticOutcome.FAILED,
                    error = e, httpMethod = "POST", reason = failure.type)
                // OkHttp can cancel its own call on timeout. The turn owner drops late callbacks
                // after a user stop; suppressing all cancelled calls here would also lose timeouts.
                callback(failure)
            }
            override fun onResponse(call: Call, response: Response) {
                val result = response.use {
                    try {
                        val source = response.body?.source() ?: return@use Result.Failure(MiniMaxErrorType.EMPTY_REPLY)
                        val limit = 1024L * 1024L
                        source.request(limit + 1)
                        if (source.buffer.size > limit) return@use Result.Failure(MiniMaxErrorType.PARSE)
                        val text = source.readUtf8()
                        decodeResponse(response.code, text)
                    } catch (e: IOException) {
                        requestFailure(call, e)
                    } catch (_: Exception) {
                        Result.Failure(MiniMaxErrorType.PARSE)
                    }
                }
                AppDiagnostics.event(DiagnosticEvent.AI_TOOLS,
                    if ((result as? Result.Failure)?.type == MiniMaxErrorType.CANCELLED) DiagnosticOutcome.CANCELLED
                    else if (result is Result.Success) DiagnosticOutcome.SUCCEEDED else DiagnosticOutcome.FAILED,
                    httpMethod = "POST", httpStatus = response.code,
                    reason = (result as? Result.Failure)?.type)
                callback(result)
            }
        }) }
    }

    private fun requestFailure(call: Call, error: IOException): Result.Failure = Result.Failure(when {
        error is SocketTimeoutException || (error is InterruptedIOException && error.message == "timeout") ->
            MiniMaxErrorType.TIMEOUT
        call.isCanceled() -> MiniMaxErrorType.CANCELLED
        error is InterruptedIOException -> MiniMaxErrorType.INTERRUPTED
        else -> MiniMaxErrorType.NETWORK
    })

    /** Keep safe status/reason codes, never expose the provider body or its error message. */
    internal fun decodeResponse(statusCode: Int, body: String): Result {
        if (statusCode !in 200..299)
            return Result.Failure(MiniMaxPayloadParser.parseHttpFailure(statusCode, body).type, statusCode)
        return try {
            Result.Success(RecordToolProtocol.parse(body))
        } catch (error: RecordToolProtocol.ParseException) {
            Result.Failure(MiniMaxErrorType.PARSE, protocolReason = error.reason)
        }
    }
}
