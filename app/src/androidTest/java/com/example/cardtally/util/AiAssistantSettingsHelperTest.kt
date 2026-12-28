package com.example.cardtally.util

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.ai.AiAssistantPrompt
import com.example.cardtally.ai.AiChatArchivePolicy
import com.example.cardtally.ai.AiChatAutoArchiveSettings
import com.example.cardtally.ai.AiContextPolicy
import com.example.cardtally.ai.AiContextSettings
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.network.AiThinkingEffort
import com.example.cardtally.network.AiRequestTimeoutPolicy
import com.example.cardtally.network.AiRequestTimeouts
import com.example.cardtally.network.MiniMaxConfig
import com.example.cardtally.testing.IsolatedTestGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiAssistantSettingsHelperTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences("ai_assistant_settings_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun missingSettings_haveNoPresetConfigurationOrActiveSession() {
        assertEquals(0L, AiAssistantSettingsHelper.getActiveSessionId(context))
        assertEquals("", AiAssistantSettingsHelper.getModel(context))
        assertEquals("", AiAssistantSettingsHelper.getRequestUrl(context))
        assertFalse(AiAssistantSettingsHelper.isMiniMaxConfigComplete(context))
        assertEquals(true, AiAssistantSettingsHelper.getNewSessionOnEntry(context))
        assertEquals(
            AiChatAutoArchiveSettings(enabled = true, days = AiChatArchivePolicy.DEFAULT_DAYS),
            AiAssistantSettingsHelper.getAutoArchiveSettings(context)
        )
        assertEquals(AiAssistantPrompt.DEFAULT_PROMPT, AiAssistantSettingsHelper.getEffectiveAssistantPrompt(context))
        assertFalse(AiAssistantSettingsHelper.hasCustomAssistantPrompt(context))
        val defaults = AiAssistantSettingsHelper.getContextSettings(context)
        assertEquals(AiContextPolicy.DEFAULT_WINDOW_TOKENS, defaults.windowTokens)
        assertEquals(AiContextPolicy.DEFAULT_TRIGGER_PERCENT, defaults.triggerPercent)
        assertEquals(16_384L, AiContextPolicy.targetTokens(defaults))
    }

    @Test
    fun directoryPreferenceDefaultsOnAndToolSwitchIsTheOtherGate() {
        assertTrue(AiAssistantSettingsHelper.getTextDirectorySharingPreference(context))
        assertFalse(AiAssistantSettingsHelper.isTextDirectorySharingAllowed(context))
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        assertTrue(AiAssistantSettingsHelper.isTextDirectorySharingAllowed(context))
        assertEquals(
            "boolean",
            expectedPreferenceType("ai_assistant_settings_prefs", "text_directory_sharing")
        )
        assertNull(expectedPreferenceType("ai_assistant_settings_prefs", "text_directory_consent_state"))

        AiAssistantSettingsHelper.saveTextDirectorySharingPreference(context, false)
        assertFalse(AiAssistantSettingsHelper.isTextDirectorySharingAllowed(context))
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, false)
        assertFalse(AiAssistantSettingsHelper.isTextDirectorySharingAllowed(context))
    }

    @Test
    fun legacyPerServiceConsentCannotGrantOrBlockCurrentPreference() {
        val preferences = context.getSharedPreferences(
            "ai_assistant_settings_prefs", Context.MODE_PRIVATE
        )
        preferences.edit()
            .putString("text_directory_consent_state", "declined")
            .putString("text_directory_consent_scope", "stale-scope")
            .commit()
        AiAssistantSettingsHelper.saveRecordToolsEnabled(context, true)
        assertTrue(
            "old per-service declines do not override the default-on preference",
            AiAssistantSettingsHelper.isTextDirectorySharingAllowed(context)
        )

        AiAssistantSettingsHelper.saveTextDirectorySharingPreference(context, false)
        assertFalse(
            "explicitly turning sharing off revokes regardless of legacy grant",
            AiAssistantSettingsHelper.isTextDirectorySharingAllowed(context)
        )
        assertNull(preferences.getString("text_directory_consent_state", null))
        assertNull(preferences.getString("text_directory_consent_scope", null))
    }

    @Test
    fun promptAndSessionPreferences_keepDefaultIndependentAndPersistReset() {
        AiAssistantSettingsHelper.saveNewSessionOnEntry(context, false)
        assertEquals(false, AiAssistantSettingsHelper.getNewSessionOnEntry(context))

        AiAssistantSettingsHelper.saveAssistantPrompt(context, "自定义角色：严谨的侦探")
        assertEquals("自定义角色：严谨的侦探", AiAssistantSettingsHelper.getCustomAssistantPrompt(context))
        assertEquals("自定义角色：严谨的侦探", AiAssistantSettingsHelper.getEffectiveAssistantPrompt(context))
        AiAssistantSettingsHelper.saveAssistantPrompt(context, "   ")
        assertEquals("自定义角色：严谨的侦探", AiAssistantSettingsHelper.getCustomAssistantPrompt(context))
        AiAssistantSettingsHelper.resetAssistantPrompt(context)
        assertFalse(AiAssistantSettingsHelper.hasCustomAssistantPrompt(context))
        assertEquals(AiAssistantPrompt.DEFAULT_PROMPT,
            AiAssistantSettingsHelper.getEffectiveAssistantPrompt(context))
    }

    @Test
    fun contextSettings_validateAndSaveWindowAndTriggerAndIgnoreLegacyTarget() {
        val custom = AiContextSettings(windowTokens = 64_000, triggerPercent = 70)
        assertEquals(true, AiAssistantSettingsHelper.saveContextSettings(context, custom))
        assertEquals(custom, AiAssistantSettingsHelper.getContextSettings(context))
        assertFalse(AiAssistantSettingsHelper.saveContextSettings(
            context, custom.copy(triggerPercent = 100)
        ))
        assertEquals(custom, AiAssistantSettingsHelper.getContextSettings(context))

        val prefs = context.getSharedPreferences("ai_assistant_settings_prefs", Context.MODE_PRIVATE)
        prefs.edit().putInt("compression_target_tokens", 50_000).commit()
        assertEquals(custom, AiAssistantSettingsHelper.getContextSettings(context))

        // Small windows with low trigger ratios stay savable; a later save clears the legacy key.
        val lowThreshold = AiContextSettings(windowTokens = 1_024, triggerPercent = 10)
        assertEquals(true, AiAssistantSettingsHelper.saveContextSettings(context, lowThreshold))
        assertEquals(lowThreshold, AiAssistantSettingsHelper.getContextSettings(context))
        assertFalse(prefs.contains("compression_target_tokens"))
    }

    @Test
    fun autoArchiveSettings_validateDaysPersistAndKeepDaysWhenDisabled() {
        val custom = AiChatAutoArchiveSettings(enabled = true, days = 45)
        assertEquals(true, AiAssistantSettingsHelper.saveAutoArchiveSettings(context, custom))
        assertEquals(custom, AiAssistantSettingsHelper.getAutoArchiveSettings(context))

        assertEquals(false, AiAssistantSettingsHelper.saveAutoArchiveSettings(
            context, custom.copy(days = 0)
        ))
        assertEquals(false, AiAssistantSettingsHelper.saveAutoArchiveSettings(
            context, custom.copy(days = AiChatArchivePolicy.MAX_DAYS + 1)
        ))
        assertEquals(custom, AiAssistantSettingsHelper.getAutoArchiveSettings(context))

        val disabled = custom.copy(enabled = false)
        assertEquals(true, AiAssistantSettingsHelper.saveAutoArchiveSettings(context, disabled))
        assertEquals(disabled, AiAssistantSettingsHelper.getAutoArchiveSettings(context))

        val prefs = context.getSharedPreferences("ai_assistant_settings_prefs", Context.MODE_PRIVATE)
        prefs.edit().putInt("auto_archive_days", 0).commit()
        assertEquals(AiChatArchivePolicy.DEFAULT_DAYS,
            AiAssistantSettingsHelper.getAutoArchiveSettings(context).days)
    }

    @Test
    fun aiRequestTimeouts_defaultPersistIndependentlyRejectInvalidAndRecoverCorruptValues() {
        assertEquals(AiRequestTimeoutPolicy.DEFAULTS, AiAssistantSettingsHelper.getAiRequestTimeouts(context))
        val custom = AiRequestTimeouts(20, 240, 45, 300)
        assertTrue(AiAssistantSettingsHelper.saveAiRequestTimeouts(context, custom))
        assertEquals(custom, AiAssistantSettingsHelper.getAiRequestTimeouts(context))
        listOf(
            custom.copy(connectSeconds = 0),
            custom.copy(readSeconds = AiRequestTimeoutPolicy.MAX_SECONDS + 1),
            custom.copy(writeSeconds = -1),
            custom.copy(callSeconds = 0)
        ).forEach { invalid ->
            assertFalse(AiAssistantSettingsHelper.saveAiRequestTimeouts(context, invalid))
        }
        assertEquals(custom, AiAssistantSettingsHelper.getAiRequestTimeouts(context))

        val prefs = context.getSharedPreferences("ai_assistant_settings_prefs", Context.MODE_PRIVATE)
        assertEquals("int", expectedPreferenceType("ai_assistant_settings_prefs", "ai_connect_timeout_seconds"))
        assertEquals("int", expectedPreferenceType("ai_assistant_settings_prefs", "ai_read_timeout_seconds"))
        assertEquals("int", expectedPreferenceType("ai_assistant_settings_prefs", "ai_write_timeout_seconds"))
        assertEquals("int", expectedPreferenceType("ai_assistant_settings_prefs", "ai_call_timeout_seconds"))

        prefs.edit().putInt("ai_connect_timeout_seconds", Int.MAX_VALUE)
            .putInt("ai_read_timeout_seconds", 0).commit()
        assertEquals(
            AiRequestTimeouts(
                AiRequestTimeoutPolicy.DEFAULTS.connectSeconds,
                AiRequestTimeoutPolicy.DEFAULTS.readSeconds,
                custom.writeSeconds,
                custom.callSeconds
            ),
            AiAssistantSettingsHelper.getAiRequestTimeouts(context)
        )
    }

    @Test
    fun autoArchiveRunnerRespectsDisabledAndEnabledSettings() {
        val now = 1_000L * AiChatArchivePolicy.DAY_MILLIS
        context.deleteDatabase("CardTally.db")
        AiChatArchiveGuard.resetForTest()
        try {
            val sessionId = DatabaseHelper(context).use { helper ->
                val id = helper.addAiChatSession("待归档", createdAt = 1_000L)
                helper.addAiChatMessage(AiChatMessage(
                    sessionId = id, role = AiChatRole.USER, content = "旧消息",
                    createdAt = now - 31L * AiChatArchivePolicy.DAY_MILLIS
                ))
                id
            }
            AiAssistantSettingsHelper.saveAutoArchiveSettings(
                context, AiChatAutoArchiveSettings(enabled = false, days = 30)
            )
            assertEquals(0, AiChatArchiveRunner.runIfEnabled(context, now))
            DatabaseHelper(context).use { helper ->
                assertFalse(helper.getAiChatSessionById(sessionId)!!.isArchived)
            }
            AiAssistantSettingsHelper.saveAutoArchiveSettings(
                context, AiChatAutoArchiveSettings(enabled = true, days = 30)
            )
            assertEquals(1, AiChatArchiveRunner.runIfEnabled(context, now))
            DatabaseHelper(context).use { helper ->
                assertTrue(helper.getAiChatSessionById(sessionId)!!.isArchived)
            }
        } finally {
            AiChatArchiveGuard.resetForTest()
            context.deleteDatabase("CardTally.db")
        }
    }

    @Test
    fun savedConfiguration_preservesLegacyDefaultsAndExplicitValues() {
        AiAssistantSettingsHelper.saveActiveSessionId(context, 42L)

        assertEquals(42L, AiAssistantSettingsHelper.getActiveSessionId(context))
        // Older versions allowed a stored key to rely on implicit MiniMax defaults.
        AiAssistantSettingsHelper.saveApiKey(context, "legacy-key")
        assertEquals(MiniMaxConfig.DEFAULT_MODEL, AiAssistantSettingsHelper.getModel(context))
        assertEquals(MiniMaxConfig.DEFAULT_REQUEST_URL, AiAssistantSettingsHelper.getRequestUrl(context))
        val custom = MiniMaxConfig("new-key", "chosen-model", "https://service.example/v1/chat/completions")
        AiAssistantSettingsHelper.saveConfiguration(context, custom)
        assertEquals(custom, AiAssistantSettingsHelper.getMiniMaxConfig(context))
        // An explicitly blank configuration must never resurrect legacy defaults.
        AiAssistantSettingsHelper.saveConfiguration(context, MiniMaxConfig(""))
        assertEquals("", AiAssistantSettingsHelper.getModel(context))
        assertEquals("", AiAssistantSettingsHelper.getRequestUrl(context))
    }

    @Test
    fun thinkingEffort_roundTripsAndOldOrUnsupportedConfigsFollowServer() {
        val deepSeek = MiniMaxConfig(
            apiKey = "test-key",
            model = "deepseek-flash",
            requestUrl = "https://api.deepseek.com/chat/completions",
            thinkingEffort = AiThinkingEffort.HIGH
        )
        AiAssistantSettingsHelper.saveConfiguration(context, deepSeek)
        assertEquals(deepSeek, AiAssistantSettingsHelper.getMiniMaxConfig(context))

        AiAssistantSettingsHelper.saveConfiguration(context, MiniMaxConfig(
            apiKey = "test-key",
            model = "M2-her",
            requestUrl = "https://api.minimax.io/v1/text/chatcompletion_v2",
            thinkingEffort = AiThinkingEffort.MAX
        ))
        assertEquals(AiThinkingEffort.SERVER_DEFAULT,
            AiAssistantSettingsHelper.getMiniMaxConfig(context).thinkingEffort)

        // Legacy configuration has no thinking_effort key: follow the server without attaching fields.
        context.getSharedPreferences("ai_assistant_settings_prefs", Context.MODE_PRIVATE).edit()
            .clear()
            .putString("ai_api_key", "test-key")
            .putString("minimax_model", "deepseek-flash")
            .putString("minimax_base_url", "https://api.deepseek.com/chat/completions")
            .commit()
        val legacy = AiAssistantSettingsHelper.getMiniMaxConfig(context)
        assertEquals(AiThinkingEffort.SERVER_DEFAULT, legacy.thinkingEffort)
        assertEquals("deepseek-flash", legacy.model)
    }
}
