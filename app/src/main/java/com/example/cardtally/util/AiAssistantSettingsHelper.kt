package com.example.cardtally.util

import android.content.Context
import com.example.cardtally.ai.AiAssistantPrompt
import com.example.cardtally.ai.AiChatArchivePolicy
import com.example.cardtally.ai.AiChatAutoArchiveSettings
import com.example.cardtally.ai.AiContextPolicy
import com.example.cardtally.ai.AiContextSettings
import com.example.cardtally.network.AiThinkingEffort
import com.example.cardtally.network.AiRequestTimeoutPolicy
import com.example.cardtally.network.AiRequestTimeouts
import com.example.cardtally.network.MiniMaxConfig
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object AiAssistantSettingsHelper {
    private const val PREFS_NAME = "ai_assistant_settings_prefs"
    private const val KEY_AI_ASSISTANT_ENABLED = "ai_assistant_enabled"
    private const val KEY_AI_API_KEY = "ai_api_key"
    private const val KEY_MINIMAX_MODEL = "minimax_model"
    private const val KEY_MINIMAX_REQUEST_URL = "minimax_base_url"
    private const val KEY_EXPLICIT_CONFIG = "explicit_api_config"
    private const val KEY_THINKING_EFFORT = "thinking_effort"
    private const val KEY_ACTIVE_SESSION_ID = "active_session_id"
    private const val KEY_NEW_SESSION_ON_ENTRY = "new_session_on_entry"
    private const val KEY_ASSISTANT_PROMPT = "assistant_prompt"
    private const val KEY_CONTEXT_WINDOW_TOKENS = "context_window_tokens"
    private const val KEY_COMPRESSION_TRIGGER_PERCENT = "compression_trigger_percent"
    private const val KEY_AUTO_ARCHIVE_ENABLED = "auto_archive_enabled"
    private const val KEY_AUTO_ARCHIVE_DAYS = "auto_archive_days"
    private const val KEY_AI_CONNECT_TIMEOUT_SECONDS = "ai_connect_timeout_seconds"
    private const val KEY_AI_READ_TIMEOUT_SECONDS = "ai_read_timeout_seconds"
    private const val KEY_AI_WRITE_TIMEOUT_SECONDS = "ai_write_timeout_seconds"
    private const val KEY_AI_CALL_TIMEOUT_SECONDS = "ai_call_timeout_seconds"
    private const val KEY_TEXT_DIRECTORY_SHARING = "text_directory_sharing"
    private const val KEY_LEGACY_TEXT_DIRECTORY_CONSENT_STATE = "text_directory_consent_state"
    private const val KEY_LEGACY_TEXT_DIRECTORY_CONSENT_SCOPE = "text_directory_consent_scope"
    internal val autoArchiveLock = Any()
    // Legacy editable target; ignored now, but retained in backup validation and cleared on save.
    private const val KEY_COMPRESSION_TARGET_TOKENS = "compression_target_tokens"

    fun getRecordToolsEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean("record_tools_enabled", false)

    fun saveRecordToolsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("record_tools_enabled", enabled).apply()
        if (!enabled) clearLegacyTextDirectoryConsent(context)
    }

    /** This preference alone controls optional directory sharing; callers still validate request scope. */
    fun getTextDirectorySharingPreference(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_TEXT_DIRECTORY_SHARING, true)

    fun isTextDirectorySharingAllowed(context: Context): Boolean =
        getRecordToolsEnabled(context) && getTextDirectorySharingPreference(context)

    fun saveTextDirectorySharingPreference(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_TEXT_DIRECTORY_SHARING, enabled).apply()
        clearLegacyTextDirectoryConsent(context)
    }

    /** Removes obsolete per-service/per-ledger decisions; they never grant sharing. */
    fun clearLegacyTextDirectoryConsent(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(KEY_LEGACY_TEXT_DIRECTORY_CONSENT_SCOPE)
            .remove(KEY_LEGACY_TEXT_DIRECTORY_CONSENT_STATE)
            .apply()
    }

    fun saveAiAssistantEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_AI_ASSISTANT_ENABLED, enabled).apply()
        if (!enabled) {
            StartupDestinationPreferences.onAiAssistantDisabled(context)
        }
    }

    fun getAiAssistantEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_AI_ASSISTANT_ENABLED, false)
    }

    fun saveApiKey(context: Context, apiKey: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_AI_API_KEY, apiKey.trim()).apply()
        clearLegacyTextDirectoryConsent(context)
    }

    fun getApiKey(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_AI_API_KEY, "").orEmpty()
    }

    fun hasApiKey(context: Context): Boolean {
        return getApiKey(context).isNotBlank()
    }

    fun saveModel(context: Context, model: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_MINIMAX_MODEL, model.trim()).apply()
        clearLegacyTextDirectoryConsent(context)
    }

    fun getModel(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val value = prefs.getString(KEY_MINIMAX_MODEL, "").orEmpty().trim()
        // Before explicit configuration, a stored key could rely on implicit MiniMax defaults.
        return value.ifBlank {
            if (isLegacyConfigured(context)) MiniMaxConfig.DEFAULT_MODEL else ""
        }
    }

    fun saveRequestUrl(context: Context, requestUrl: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_MINIMAX_REQUEST_URL, requestUrl.trim()).apply()
        clearLegacyTextDirectoryConsent(context)
    }

    fun getRequestUrl(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return MiniMaxConfig(
            apiKey = getApiKey(context),
            model = getModel(context),
            requestUrl = prefs.getString(KEY_MINIMAX_REQUEST_URL, "").orEmpty().ifBlank {
                if (isLegacyConfigured(context)) MiniMaxConfig.DEFAULT_REQUEST_URL else ""
            }
        ).normalized().requestUrl
    }

    private fun isLegacyConfigured(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getBoolean(KEY_EXPLICIT_CONFIG, false) && hasApiKey(context)
    }

    fun saveConfiguration(context: Context, config: MiniMaxConfig) {
        val normalized = config.normalized()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_AI_API_KEY, normalized.apiKey)
            .putString(KEY_MINIMAX_MODEL, normalized.model)
            .putString(KEY_MINIMAX_REQUEST_URL, normalized.requestUrl)
            .putString(KEY_THINKING_EFFORT, normalized.thinkingEffort.storageValue)
            .putBoolean(KEY_EXPLICIT_CONFIG, true)
            .apply()
        clearLegacyTextDirectoryConsent(context)
    }

    fun getMiniMaxConfig(context: Context): MiniMaxConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return MiniMaxConfig(
            apiKey = getApiKey(context),
            model = getModel(context),
            requestUrl = getRequestUrl(context),
            thinkingEffort = AiThinkingEffort.fromStorage(
                prefs.getString(KEY_THINKING_EFFORT, "").orEmpty()
            )
        ).normalized()
    }

    fun serviceDestinationLabel(config: MiniMaxConfig): String {
        val url = config.requestUrl.toHttpUrlOrNull() ?: return "configured service"
        val standardPort = (url.scheme == "https" && url.port == 443) ||
            (url.scheme == "http" && url.port == 80)
        return "${url.scheme}://${url.host}" + if (standardPort) "" else ":${url.port}"
    }

    fun isMiniMaxConfigComplete(context: Context): Boolean {
        return getMiniMaxConfig(context).isComplete()
    }

    fun saveActiveSessionId(context: Context, sessionId: Long) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putLong(KEY_ACTIVE_SESSION_ID, sessionId).apply()
    }

    fun getActiveSessionId(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_ACTIVE_SESSION_ID, 0L)
    }

    fun getNewSessionOnEntry(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_NEW_SESSION_ON_ENTRY, true)

    fun saveNewSessionOnEntry(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_NEW_SESSION_ON_ENTRY, enabled).apply()
    }

    /** Custom prompt only; the built-in default stays in code and is never overwritten. */
    fun getCustomAssistantPrompt(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ASSISTANT_PROMPT, "").orEmpty().trim()

    fun hasCustomAssistantPrompt(context: Context): Boolean =
        getCustomAssistantPrompt(context).isNotEmpty()

    fun getEffectiveAssistantPrompt(context: Context): String =
        AiAssistantPrompt.effectivePrompt(getCustomAssistantPrompt(context))

    fun saveAssistantPrompt(context: Context, prompt: String) {
        val normalized = AiAssistantPrompt.normalizeForSave(prompt) ?: return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_ASSISTANT_PROMPT, normalized).apply()
    }

    fun resetAssistantPrompt(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(KEY_ASSISTANT_PROMPT).apply()
    }

    fun getContextSettings(context: Context): AiContextSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return AiContextPolicy.normalize(AiContextSettings(
            windowTokens = prefs.getInt(
                KEY_CONTEXT_WINDOW_TOKENS, AiContextPolicy.DEFAULT_WINDOW_TOKENS
            ),
            triggerPercent = prefs.getInt(
                KEY_COMPRESSION_TRIGGER_PERCENT, AiContextPolicy.DEFAULT_TRIGGER_PERCENT
            )
        ))
    }

    fun saveContextSettings(context: Context, settings: AiContextSettings): Boolean {
        if (AiContextPolicy.validate(settings) != null) return false
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_CONTEXT_WINDOW_TOKENS, settings.windowTokens)
            .putInt(KEY_COMPRESSION_TRIGGER_PERCENT, settings.triggerPercent)
            .remove(KEY_COMPRESSION_TARGET_TOKENS)
            .apply()
        return true
    }

    fun getAutoArchiveSettings(context: Context): AiChatAutoArchiveSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return AiChatAutoArchiveSettings(
            enabled = prefs.getBoolean(KEY_AUTO_ARCHIVE_ENABLED, true),
            days = AiChatArchivePolicy.normalizeDays(
                prefs.getInt(KEY_AUTO_ARCHIVE_DAYS, AiChatArchivePolicy.DEFAULT_DAYS)
            )
        )
    }

    fun saveAutoArchiveSettings(context: Context, settings: AiChatAutoArchiveSettings): Boolean {
        if (!AiChatArchivePolicy.isValidDays(settings.days)) return false
        synchronized(autoArchiveLock) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_AUTO_ARCHIVE_ENABLED, settings.enabled)
                .putInt(KEY_AUTO_ARCHIVE_DAYS, settings.days)
                .apply()
        }
        return true
    }

    fun getAiRequestTimeouts(context: Context): AiRequestTimeouts {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return AiRequestTimeoutPolicy.normalizeStored(AiRequestTimeouts(
            connectSeconds = prefs.getInt(
                KEY_AI_CONNECT_TIMEOUT_SECONDS, AiRequestTimeoutPolicy.DEFAULTS.connectSeconds
            ),
            readSeconds = prefs.getInt(
                KEY_AI_READ_TIMEOUT_SECONDS, AiRequestTimeoutPolicy.DEFAULTS.readSeconds
            ),
            writeSeconds = prefs.getInt(
                KEY_AI_WRITE_TIMEOUT_SECONDS, AiRequestTimeoutPolicy.DEFAULTS.writeSeconds
            ),
            callSeconds = prefs.getInt(
                KEY_AI_CALL_TIMEOUT_SECONDS, AiRequestTimeoutPolicy.DEFAULTS.callSeconds
            )
        ))
    }

    fun saveAiRequestTimeouts(context: Context, settings: AiRequestTimeouts): Boolean {
        if (!AiRequestTimeoutPolicy.isValid(settings)) return false
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_AI_CONNECT_TIMEOUT_SECONDS, settings.connectSeconds)
            .putInt(KEY_AI_READ_TIMEOUT_SECONDS, settings.readSeconds)
            .putInt(KEY_AI_WRITE_TIMEOUT_SECONDS, settings.writeSeconds)
            .putInt(KEY_AI_CALL_TIMEOUT_SECONDS, settings.callSeconds)
            .apply()
        return true
    }
}
