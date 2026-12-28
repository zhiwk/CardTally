package com.example.cardtally.network

import com.example.cardtally.diagnostics.AppDiagnostics
import com.example.cardtally.diagnostics.DiagnosticEvent
import com.example.cardtally.diagnostics.DiagnosticOutcome
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.Future
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import okio.BufferedSource

/**
 * A per-request cancellation handle. Owning a handle lets a caller cancel exactly
 * the request it created without disturbing any newer request, so a user stop of
 * request A cannot be re-enabled by starting request B.
 */
class MiniMaxRequestHandle internal constructor(
    private val cancelAction: () -> Unit
) {
    internal val cancelled = AtomicBoolean(false)
    private val call = AtomicReference<okhttp3.Call?>(null)
    private val stateLock = Any()

    /** Atomically attaches and enqueues only if cancellation has not already won. */
    internal fun enqueueIfActive(newCall: okhttp3.Call, enqueue: () -> Unit): Boolean =
        synchronized(stateLock) {
            if (cancelled.get()) return@synchronized false
            call.set(newCall)
            enqueue()
            true
        }

    fun cancel() {
        val owned = synchronized(stateLock) {
            if (!cancelled.compareAndSet(false, true)) return@synchronized null
            cancelAction()
            call.getAndSet(null)
        }
        owned?.cancel()
    }

    fun isCancelled(): Boolean = cancelled.get()
}

/**
 * The minimal contract the Agent page uses to start an AI request. A fake can
 * implement this in a test to deterministically drive stop/restart/late-callback
 * sequences without a real network call.
 */
fun interface AiChatSender {
    fun sendChat(
        config: MiniMaxConfig,
        messages: List<AiChatMessage>,
        callback: (MiniMaxChatResult) -> Unit
    ): MiniMaxRequestHandle

    /** Multimodal requests are opt-in; other senders fail rather than dropping the image. */
    fun sendVisionChat(
        config: MiniMaxConfig,
        messages: List<AiChatMessage>,
        imageDataUrl: String,
        callback: (MiniMaxChatResult) -> Unit
    ): MiniMaxRequestHandle {
        callback(MiniMaxChatResult.Failure(MiniMaxErrorType.INVALID_REQUEST))
        return MiniMaxRequestHandle {}
    }

    fun sendVisionChatWithPrompt(
        config: MiniMaxConfig,
        messages: List<AiChatMessage>,
        imageDataUrl: String,
        systemPrompt: String,
        callback: (MiniMaxChatResult) -> Unit
    ): MiniMaxRequestHandle = sendVisionChat(config, messages, imageDataUrl, callback)

    /** Ordinary chat with an optional system/persona prompt; fakes may keep overriding sendChat. */
    fun sendPromptChat(
        config: MiniMaxConfig,
        systemPrompt: String,
        messages: List<AiChatMessage>,
        callback: (MiniMaxChatResult) -> Unit
    ): MiniMaxRequestHandle = sendChat(config, messages, callback)
}

object AiVisionCapabilities {
    fun supportsOfficialDeepSeekFlash(config: MiniMaxConfig): Boolean {
        val normalized = config.normalized()
        val url = normalized.requestUrl.toHttpUrlOrNull() ?: return false
        return normalized.model == "deepseek-flash" &&
            url.scheme == "https" &&
            url.host.equals("api.deepseek.com", ignoreCase = true) &&
            url.port == 443 &&
            url.encodedPath.trimEnd('/') in setOf("/chat/completions", "/v1/chat/completions") &&
            url.querySize == 0 &&
            url.username.isEmpty() && url.password.isEmpty() &&
            url.fragment == null
    }

    fun withoutRedirects(client: OkHttpClient): OkHttpClient =
        client.newBuilder().followRedirects(false).followSslRedirects(false).build()
}

class MiniMaxClient(
    private val okHttpClient: OkHttpClient = DEFAULT_CLIENT
) : AiChatSender {
    @Volatile
    private var timeoutProvider: () -> AiRequestTimeouts = { AiRequestTimeoutPolicy.DEFAULTS }

    /** The provider is sampled at request start; changing settings cannot mutate an active Call. */
    fun configureTimeoutProvider(provider: () -> AiRequestTimeouts) {
        timeoutProvider = provider
    }

    // The single most-recent in-flight call, kept only so a legacy broad cancel
    // can be routed to the current request if needed. Each handle owns its own
    // cancellation flag and call reference.
    private val activeCall = AtomicReference<okhttp3.Call?>(null)
    private val visionClient = AiVisionCapabilities.withoutRedirects(okHttpClient)

    override fun sendChat(
        config: MiniMaxConfig,
        messages: List<AiChatMessage>,
        callback: (MiniMaxChatResult) -> Unit
    ): MiniMaxRequestHandle {
        return sendConfigured(
            config, messages, null, okHttpClient, prepareBodyOffMain = false, callback = callback
        )
    }

    override fun sendPromptChat(
        config: MiniMaxConfig,
        systemPrompt: String,
        messages: List<AiChatMessage>,
        callback: (MiniMaxChatResult) -> Unit
    ): MiniMaxRequestHandle {
        return sendConfigured(
            config, messages, null, okHttpClient, prepareBodyOffMain = false,
            systemPrompt = systemPrompt, callback = callback
        )
    }

    override fun sendVisionChat(
        config: MiniMaxConfig,
        messages: List<AiChatMessage>,
        imageDataUrl: String,
        callback: (MiniMaxChatResult) -> Unit
    ): MiniMaxRequestHandle = sendVisionChatWithPrompt(
        config, messages, imageDataUrl, "", callback
    )

    override fun sendVisionChatWithPrompt(
        config: MiniMaxConfig,
        messages: List<AiChatMessage>,
        imageDataUrl: String,
        systemPrompt: String,
        callback: (MiniMaxChatResult) -> Unit
    ): MiniMaxRequestHandle {
        val normalized = config.normalized()
        if (!AiVisionCapabilities.supportsOfficialDeepSeekFlash(normalized) ||
            !imageDataUrl.startsWith("data:image/jpeg;base64,") ||
            imageDataUrl.length > 12 * 1024 * 1024 ||
            messages.size != 1 ||
            messages.singleOrNull()?.role != AiChatRole.USER ||
            messages.singleOrNull()?.isLocalOnly != false ||
            messages.singleOrNull()?.content?.isBlank() != false ||
            messages.singleOrNull()?.isError != false
        ) {
            callback(MiniMaxChatResult.Failure(MiniMaxErrorType.INVALID_REQUEST))
            return MiniMaxRequestHandle {}
        }
        return sendConfigured(
            normalized, messages, imageDataUrl, visionClient, prepareBodyOffMain = true,
            systemPrompt = systemPrompt,
            callback = callback
        )
    }

    private fun sendConfigured(
        config: MiniMaxConfig,
        messages: List<AiChatMessage>,
        imageDataUrl: String?,
        requestClient: OkHttpClient,
        prepareBodyOffMain: Boolean,
        systemPrompt: String? = null,
        callback: (MiniMaxChatResult) -> Unit
    ): MiniMaxRequestHandle {
        AppDiagnostics.event(DiagnosticEvent.AI_CHAT, DiagnosticOutcome.STARTED)
        return send(config, messages, imageDataUrl, requestClient, prepareBodyOffMain, systemPrompt) { result ->
            val outcome = when (result) {
                is MiniMaxChatResult.Failure -> if (result.type == MiniMaxErrorType.CANCELLED)
                    DiagnosticOutcome.CANCELLED else DiagnosticOutcome.FAILED
                is MiniMaxChatResult.StreamingChunk -> null
                else -> DiagnosticOutcome.SUCCEEDED
            }
            if (outcome != null) AppDiagnostics.event(DiagnosticEvent.AI_CHAT, outcome,
                reason = (result as? MiniMaxChatResult.Failure)?.type)
            callback(result)
        }
    }

    private fun send(
        config: MiniMaxConfig,
        messages: List<AiChatMessage>,
        imageDataUrl: String?,
        requestClient: OkHttpClient,
        prepareBodyOffMain: Boolean,
        systemPrompt: String?,
        callback: (MiniMaxChatResult) -> Unit
    ): MiniMaxRequestHandle {
        val requestTimeouts = AiRequestTimeoutPolicy.normalizeStored(timeoutProvider())
        val timedRequestClient = AiRequestTimeoutPolicy.applyTo(requestClient, requestTimeouts)
        val ownedCall = AtomicReference<okhttp3.Call?>(null)
        val preparationTask = AtomicReference<Future<*>?>(null)
        val handle = MiniMaxRequestHandle(cancelAction = {
            preparationTask.get()?.cancel(true)
            ownedCall.get()?.let { activeCall.compareAndSet(it, null) }
        })

        val normalizedConfig = config.normalized()
        if (!normalizedConfig.isComplete()) {
            callback(MiniMaxChatResult.Failure(MiniMaxErrorType.INVALID_CONFIG))
            return handle
        }

        val prepare = {
            if (!handle.isCancelled()) {
                prepareAndEnqueue(
                    handle = handle,
                    config = normalizedConfig,
                    messages = messages,
                    imageDataUrl = imageDataUrl,
                    requestClient = timedRequestClient,
                    ownedCall = ownedCall,
                    systemPrompt = systemPrompt,
                    callback = callback
                )
            }
        }
        if (prepareBodyOffMain) {
            preparationTask.set(VISION_BODY_EXECUTOR.submit { prepare() })
        } else prepare()
        return handle
    }

    private fun prepareAndEnqueue(
        handle: MiniMaxRequestHandle,
        config: MiniMaxConfig,
        messages: List<AiChatMessage>,
        imageDataUrl: String?,
        requestClient: OkHttpClient,
        ownedCall: AtomicReference<okhttp3.Call?>,
        systemPrompt: String?,
        callback: (MiniMaxChatResult) -> Unit
    ) {
        if (handle.isCancelled()) return
        val request = try {
            MiniMaxPayloadParser.buildRequestBody(
                model = config.model,
                messages = messages,
                requestUrl = config.requestUrl,
                thinkingEffort = config.thinkingEffort,
                imageDataUrl = imageDataUrl,
                systemPrompt = systemPrompt
            ).toRequestBody(JSON_MEDIA_TYPE).let { requestBody ->
                Request.Builder()
                    .url(config.requestUrl)
                    .addHeader("Authorization", "Bearer ${config.apiKey}")
                    .addHeader("Accept", "text/event-stream, application/json")
                    .post(requestBody)
                    .build()
            }
        } catch (_: IllegalArgumentException) {
            if (!handle.isCancelled()) callback(MiniMaxChatResult.Failure(MiniMaxErrorType.INVALID_URL))
            return
        } catch (_: Exception) {
            if (!handle.isCancelled()) callback(MiniMaxChatResult.Failure(MiniMaxErrorType.INVALID_REQUEST))
            return
        }
        if (handle.isCancelled()) return
        val call = requestClient.newCall(request)
        ownedCall.set(call)
        activeCall.set(call)
        val enqueued = handle.enqueueIfActive(call) {
            call.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: IOException) {
                    activeCall.compareAndSet(call, null)

                    if (handle.isCancelled()) {
                        callback(MiniMaxChatResult.Failure(MiniMaxErrorType.CANCELLED))
                        return
                    }

                    val errorType = when (e) {
                        is SocketTimeoutException -> MiniMaxErrorType.TIMEOUT
                        is InterruptedIOException -> {
                            when {
                                handle.isCancelled() -> MiniMaxErrorType.CANCELLED
                                e.message == "timeout" -> MiniMaxErrorType.TIMEOUT
                                else -> MiniMaxErrorType.INTERRUPTED
                            }
                        }
                        else -> MiniMaxErrorType.NETWORK
                    }

                    AppDiagnostics.event(DiagnosticEvent.AI_CHAT, DiagnosticOutcome.FAILED, error = e, httpMethod = "POST")
                    callback(
                        MiniMaxChatResult.Failure(
                            type = errorType,
                            detail = e.localizedMessage
                        )
                    )
                }

                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    activeCall.compareAndSet(call, null)

                    if (handle.isCancelled()) {
                        callback(MiniMaxChatResult.Failure(MiniMaxErrorType.CANCELLED))
                        response.close()
                        return
                    }

                    response.use { resp ->
                        if (!resp.isSuccessful) {
                            handleHttpError(resp, callback)
                            return
                        }

                        val body = resp.body
                        if (body == null) {
                            callback(MiniMaxChatResult.Failure(MiniMaxErrorType.EMPTY_REPLY))
                            return
                        }

                        handleSuccessBody(body.source(), callback, handle)
                    }
                }
            })
        }
        if (!enqueued) {
            activeCall.compareAndSet(call, null)
            call.cancel()
        }
    }

    fun cancel() {
        // Legacy broad cancel: cancels whatever single call is currently active.
        val call = activeCall.getAndSet(null)
        call?.cancel()
    }

    private fun handleHttpError(response: okhttp3.Response, callback: (MiniMaxChatResult) -> Unit) {
        val body = response.body?.string().orEmpty()
        AppDiagnostics.event(DiagnosticEvent.AI_CHAT, DiagnosticOutcome.FAILED,
            httpMethod = "POST", httpStatus = response.code)
        callback(
            MiniMaxPayloadParser.parseHttpFailure(
                statusCode = response.code,
                responseBody = body
            )
        )
    }

    private fun handleSuccessBody(
        source: BufferedSource,
        callback: (MiniMaxChatResult) -> Unit,
        handle: MiniMaxRequestHandle
    ) {
        try {
            source.use { bufferedSource ->
                val bufferedLines = mutableListOf<String>()

                while (true) {
                    if (handle.isCancelled()) {
                        callback(MiniMaxChatResult.Failure(MiniMaxErrorType.CANCELLED))
                        return
                    }

                    val line = bufferedSource.readUtf8Line()
                    if (line == null) {
                        val fullBody = bufferedLines.joinToString("\n")
                        if (fullBody.isBlank()) {
                            callback(MiniMaxChatResult.Failure(MiniMaxErrorType.EMPTY_REPLY))
                        } else {
                            callback(MiniMaxPayloadParser.parseAssistantReply(fullBody))
                        }
                        return
                    }

                    bufferedLines.add(line)

                    if (line.isBlank()) {
                        continue
                    }

                    val parsedChunk = MiniMaxPayloadParser.parseStreamingChunk(line)
                    val trimmed = line.trim()
                    val looksLikeStreamingFrame = parsedChunk !is MiniMaxPayloadParser.StreamingParseResult.Empty ||
                        trimmed.startsWith("data:") ||
                        trimmed.startsWith("event:") ||
                        trimmed.startsWith("id:") ||
                        trimmed.startsWith(":")

                    if (looksLikeStreamingFrame) {
                        processStreamingSource(
                            source = bufferedSource,
                            firstChunk = parsedChunk,
                            callback = callback,
                            handle = handle
                        )
                        return
                    }

                    val remainder = bufferedSource.readUtf8()
                    val fullBody = buildString {
                        append(bufferedLines.joinToString("\n"))
                        if (remainder.isNotEmpty()) {
                            append("\n")
                            append(remainder)
                        }
                    }

                    if (handle.isCancelled()) {
                        callback(MiniMaxChatResult.Failure(MiniMaxErrorType.CANCELLED))
                    } else {
                        callback(MiniMaxPayloadParser.parseAssistantReply(fullBody))
                    }
                    return
                }
            }
        } catch (e: SocketTimeoutException) {
            callback(MiniMaxChatResult.Failure(MiniMaxErrorType.TIMEOUT, e.localizedMessage))
        } catch (e: InterruptedIOException) {
            callback(
                MiniMaxChatResult.Failure(
                    when {
                        handle.isCancelled() -> MiniMaxErrorType.CANCELLED
                        e.message == "timeout" -> MiniMaxErrorType.TIMEOUT
                        else -> MiniMaxErrorType.INTERRUPTED
                    },
                    e.localizedMessage
                )
            )
        } catch (e: IOException) {
            callback(
                MiniMaxChatResult.Failure(
                    if (handle.isCancelled()) MiniMaxErrorType.CANCELLED else MiniMaxErrorType.NETWORK,
                    e.localizedMessage
                )
            )
        }
    }

    private fun processStreamingSource(
        source: BufferedSource,
        firstChunk: MiniMaxPayloadParser.StreamingParseResult,
        callback: (MiniMaxChatResult) -> Unit,
        handle: MiniMaxRequestHandle
    ) {
        val accumulatedContent = StringBuilder()
        val accumulatedReasoning = StringBuilder()

        fun emitChunkResult(result: MiniMaxPayloadParser.StreamingParseResult): Boolean {
            return when (result) {
                is MiniMaxPayloadParser.StreamingParseResult.Content -> {
                    result.content?.let { accumulatedContent.append(it) }
                    result.reasoning?.let { accumulatedReasoning.append(it) }
                    callback(
                        MiniMaxChatResult.StreamingChunk(
                            accumulatedContent.toString(),
                            accumulatedReasoning.toString()
                        )
                    )
                    false
                }
                is MiniMaxPayloadParser.StreamingParseResult.Done -> {
                    val finalContent = accumulatedContent.toString()
                    if (finalContent.isNotBlank()) {
                        callback(MiniMaxChatResult.StreamingDone(finalContent, accumulatedReasoning.toString()))
                    } else {
                        callback(MiniMaxChatResult.Failure(MiniMaxErrorType.EMPTY_REPLY))
                    }
                    true
                }
                is MiniMaxPayloadParser.StreamingParseResult.Empty -> false
            }
        }

        try {
            if (emitChunkResult(firstChunk)) {
                return
            }

            while (true) {
                if (handle.isCancelled()) {
                    val partial = accumulatedContent.toString()
                    callback(
                        MiniMaxChatResult.Failure(
                            type = MiniMaxErrorType.CANCELLED,
                            detail = partial.ifBlank { null }
                        )
                    )
                    return
                }

                val line = source.readUtf8Line()
                if (line == null) {
                    val finalContent = accumulatedContent.toString()
                    if (finalContent.isNotBlank()) {
                        callback(MiniMaxChatResult.StreamingDone(finalContent, accumulatedReasoning.toString()))
                    } else {
                        callback(MiniMaxChatResult.Failure(MiniMaxErrorType.EMPTY_REPLY))
                    }
                    return
                }

                if (emitChunkResult(MiniMaxPayloadParser.parseStreamingChunk(line))) {
                    return
                }
            }
        } catch (e: SocketTimeoutException) {
            val partial = accumulatedContent.toString()
            callback(
                MiniMaxChatResult.Failure(
                    type = MiniMaxErrorType.TIMEOUT,
                    detail = partial.ifBlank { e.localizedMessage }
                )
            )
        } catch (e: InterruptedIOException) {
            val partial = accumulatedContent.toString()
            callback(
                MiniMaxChatResult.Failure(
                    type = when {
                        handle.isCancelled() -> MiniMaxErrorType.CANCELLED
                        e.message == "timeout" -> MiniMaxErrorType.TIMEOUT
                        else -> MiniMaxErrorType.INTERRUPTED
                    },
                    detail = partial.ifBlank { e.localizedMessage }
                )
            )
        } catch (e: IOException) {
            val partial = accumulatedContent.toString()
            callback(
                MiniMaxChatResult.Failure(
                    type = if (partial.isNotBlank()) MiniMaxErrorType.INTERRUPTED else if (handle.isCancelled()) MiniMaxErrorType.CANCELLED else MiniMaxErrorType.NETWORK,
                    detail = partial.ifBlank { e.localizedMessage }
                )
            )
        }
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val VISION_BODY_EXECUTOR: ExecutorService = Executors.newSingleThreadExecutor()

        val DEFAULT_CLIENT = AiRequestTimeoutPolicy.applyTo(
            OkHttpClient.Builder().build(), AiRequestTimeoutPolicy.DEFAULTS
        )
    }
}
