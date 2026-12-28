package com.example.cardtally.network

import com.example.cardtally.diagnostics.AppDiagnostics
import com.example.cardtally.diagnostics.DiagnosticEvent
import com.example.cardtally.diagnostics.DiagnosticOutcome
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import java.io.IOException

sealed class ApiModelsResult {
    data class Success(
        val models: List<String>,
        val details: List<ApiModelInfo> = emptyList()
    ) : ApiModelsResult() {
        fun detailFor(modelId: String): ApiModelInfo? =
            details.firstOrNull { it.id == modelId.trim() }
    }
    data class Failure(val reason: Reason, val statusCode: Int? = null) : ApiModelsResult()
    enum class Reason { AUTH, UNSUPPORTED, HTTP, NETWORK, INVALID_RESPONSE, EMPTY }
}

class ApiModelClient {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /** Only called by explicit model-list/window-fetch buttons; no conversation or financial data is sent. */
    fun fetch(
        endpoints: ApiEndpoints,
        apiKey: String,
        timeouts: AiRequestTimeouts = AiRequestTimeoutPolicy.DEFAULTS,
        callback: (ApiModelsResult) -> Unit
    ): Call {
        AppDiagnostics.event(DiagnosticEvent.AI_MODELS, DiagnosticOutcome.STARTED)
        val request = Request.Builder().url(endpoints.models)
            .header("Authorization", "Bearer ${apiKey.trim()}")
            .header("Accept", "application/json")
            .get().build()
        val requestClient = AiRequestTimeoutPolicy.applyTo(
            client, AiRequestTimeoutPolicy.normalizeStored(timeouts)
        )
        return requestClient.newCall(request).also { call ->
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    AppDiagnostics.event(DiagnosticEvent.AI_MODELS,
                        if (call.isCanceled()) DiagnosticOutcome.CANCELLED else DiagnosticOutcome.FAILED,
                        error = e, httpMethod = "GET")
                    if (!call.isCanceled()) callback(ApiModelsResult.Failure(ApiModelsResult.Reason.NETWORK))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = response.use {
                        when {
                            response.code == 401 || response.code == 403 ->
                                ApiModelsResult.Failure(ApiModelsResult.Reason.AUTH)
                            response.code == 404 || response.code == 405 ->
                                ApiModelsResult.Failure(ApiModelsResult.Reason.UNSUPPORTED)
                            !response.isSuccessful ->
                                ApiModelsResult.Failure(ApiModelsResult.Reason.HTTP, response.code)
                            else -> readModels(response)
                        }
                    }
                    AppDiagnostics.event(DiagnosticEvent.AI_MODELS,
                        if (call.isCanceled()) DiagnosticOutcome.CANCELLED
                        else if (result is ApiModelsResult.Success) DiagnosticOutcome.SUCCEEDED else DiagnosticOutcome.FAILED,
                        httpMethod = "GET", httpStatus = response.code,
                        reason = (result as? ApiModelsResult.Failure)?.reason)
                    if (!call.isCanceled()) callback(result)
                }
            })
        }
    }

    private fun readModels(response: Response): ApiModelsResult {
        return try {
            val source = response.body?.source()
                ?: return ApiModelsResult.Failure(ApiModelsResult.Reason.INVALID_RESPONSE)
            // Bound response size and do not display or log provider bodies or credentials.
            val limit = 1024L * 1024L
            source.request(limit + 1)
            if (source.buffer.size > limit) return ApiModelsResult.Failure(ApiModelsResult.Reason.INVALID_RESPONSE)
            val details = ApiModelCatalog.parseModels(source.readUtf8())
            if (details.isEmpty()) ApiModelsResult.Failure(ApiModelsResult.Reason.EMPTY)
            else ApiModelsResult.Success(details.map { it.id }, details)
        } catch (_: JSONException) {
            ApiModelsResult.Failure(ApiModelsResult.Reason.INVALID_RESPONSE)
        } catch (_: IOException) {
            ApiModelsResult.Failure(ApiModelsResult.Reason.NETWORK)
        }
    }
}
