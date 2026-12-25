package com.example.cardtally.util

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.ai.AiAssistantPrompt
import com.example.cardtally.ai.AiContextPolicy
import com.example.cardtally.ai.AiContextSettings
import com.example.cardtally.network.AiThinkingEffort
import com.example.cardtally.network.MiniMaxConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiAssistantSettingsHelperTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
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
        assertEquals(AiAssistantPrompt.DEFAULT_PROMPT, AiAssistantSettingsHelper.getEffectiveAssistantPrompt(context))
        assertFalse(AiAssistantSettingsHelper.hasCustomAssistantPrompt(context))
        val defaults = AiAssistantSettingsHelper.getContextSettings(context)
        assertEquals(AiContextPolicy.DEFAULT_WINDOW_TOKENS, defaults.windowTokens)
        assertEquals(AiContextPolicy.DEFAULT_TRIGGER_PERCENT, defaults.triggerPercent)
        assertEquals(16_384L, AiContextPolicy.targetTokens(defaults))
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
