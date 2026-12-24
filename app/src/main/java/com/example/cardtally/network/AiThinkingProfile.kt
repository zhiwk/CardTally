package com.example.cardtally.network

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.util.Locale

/** Canonical options shown by the API configuration page. Wire values match official docs. */
enum class AiThinkingEffort(val storageValue: String) {
    SERVER_DEFAULT("server_default"),
    NONE("none"),
    LOW("low"),
    HIGH("high"),
    MAX("max");

    companion object {
        fun fromStorage(value: String?): AiThinkingEffort =
            entries.firstOrNull { it.storageValue == value?.trim()?.lowercase(Locale.ROOT) }
                ?: SERVER_DEFAULT
    }
}

/**
 * Maps the app's thinking-effort setting to provider request fields only where the public
 * official API contract documents them. Unknown models, hosts or legacy endpoints receive
 * no extra fields at all.
 */
object AiThinkingProfiles {
    private val DEEPSEEK_CHAT_COMPLETIONS_MODELS = setOf("deepseek-flash", "deepseek-v4-pro")
    private const val DEEPSEEK_OFFICIAL_HOST = "api.deepseek.com"
    private val SUPPORTED_EFFORTS = listOf(
        AiThinkingEffort.SERVER_DEFAULT,
        AiThinkingEffort.NONE,
        AiThinkingEffort.LOW,
        AiThinkingEffort.HIGH,
        AiThinkingEffort.MAX
    )

    fun supports(model: String, requestUrl: String): Boolean = isDeepSeekOfficialChatCompletions(model, requestUrl)

    fun availableEfforts(model: String, requestUrl: String): List<AiThinkingEffort> =
        if (supports(model, requestUrl)) SUPPORTED_EFFORTS else listOf(AiThinkingEffort.SERVER_DEFAULT)

    fun normalize(model: String, requestUrl: String, effort: AiThinkingEffort): AiThinkingEffort =
        if (supports(model, requestUrl)) effort else AiThinkingEffort.SERVER_DEFAULT

    fun applyTo(
        body: JSONObject,
        model: String,
        requestUrl: String,
        effort: AiThinkingEffort
    ): JSONObject {
        val effective = normalize(model, requestUrl, effort)
        when (effective) {
            AiThinkingEffort.SERVER_DEFAULT -> Unit
            AiThinkingEffort.NONE -> body.put("thinking", JSONObject().put("type", "disabled"))
            AiThinkingEffort.LOW,
            AiThinkingEffort.HIGH,
            AiThinkingEffort.MAX -> {
                body.put("thinking", JSONObject().put("type", "enabled"))
                body.put("reasoning_effort", effective.storageValue)
            }
        }
        return body
    }

    /**
     * Official DeepSeek Chat Completions with tools enables thinking by default or when
     * `thinking.type=enabled`. That path requires every assistant message in the request to
     * carry its own `reasoning_content`, so older text-only chat history must not be emitted
     * as assistant messages. Explicit thinking-off requests and unsupported profiles keep
     * normal role history and never replay reasoning fields.
     */
    fun requiresDeepSeekToolThinking(
        model: String,
        requestUrl: String,
        effort: AiThinkingEffort = AiThinkingEffort.SERVER_DEFAULT
    ): Boolean = isDeepSeekOfficialChatCompletions(model, requestUrl) &&
        normalize(model, requestUrl, effort) != AiThinkingEffort.NONE

    /** True only when the current in-memory tool chain should replay its reasoning_content. */
    fun requiresToolReasoningReplay(
        model: String,
        requestUrl: String,
        effort: AiThinkingEffort = AiThinkingEffort.SERVER_DEFAULT
    ): Boolean = requiresDeepSeekToolThinking(model, requestUrl, effort)

    private fun isDeepSeekOfficialChatCompletions(model: String, requestUrl: String): Boolean {
        val normalizedModel = model.trim().lowercase(Locale.ROOT)
        if (normalizedModel !in DEEPSEEK_CHAT_COMPLETIONS_MODELS) return false
        val url = requestUrl.trim().toHttpUrlOrNull() ?: return false
        if (!url.host.equals(DEEPSEEK_OFFICIAL_HOST, ignoreCase = true)) return false
        val path = url.encodedPath.trimEnd('/').lowercase(Locale.ROOT)
        return path.endsWith("/chat/completions") && !path.contains("/text/chatcompletion_v2")
    }
}
