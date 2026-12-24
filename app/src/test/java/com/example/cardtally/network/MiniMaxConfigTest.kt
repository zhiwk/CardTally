package com.example.cardtally.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniMaxConfigTest {

    @Test
    fun normalized_trimsValuesAndPreservesFullRequestUrl() {
        val config = MiniMaxConfig(
            apiKey = "  secret-key  ",
            model = "  MiniMax-Text-01  ",
            requestUrl = " https://api.minimax.io/v1/text/chatcompletion_v2 "
        )

        val normalized = config.normalized()

        assertEquals("secret-key", normalized.apiKey)
        assertEquals("MiniMax-Text-01", normalized.model)
        assertEquals("https://api.minimax.io/v1/text/chatcompletion_v2", normalized.requestUrl)
    }

    @Test
    fun isComplete_requiresNonBlankApiKey() {
        assertFalse(
            MiniMaxConfig(
                apiKey = "   ",
                model = "M2-her",
                requestUrl = "https://api.minimax.io/v1/text/chatcompletion_v2"
            ).isComplete()
        )

        assertTrue(
            MiniMaxConfig(
                apiKey = "secret-key",
                model = "M2-her",
                requestUrl = "https://api.minimax.io/v1/text/chatcompletion_v2"
            ).isComplete()
        )
    }

    @Test
    fun normalized_keepsBlankConfigurationIncomplete() {
        val normalized = MiniMaxConfig(
            apiKey = "secret-key",
            model = "",
            requestUrl = "   "
        ).normalized()

        assertEquals("", normalized.model)
        assertEquals("", normalized.requestUrl)
        assertFalse(normalized.isComplete())
    }

    @Test
    fun normalized_migratesLegacyDefaultBaseUrlToFullRequestUrl() {
        val normalized = MiniMaxConfig(
            apiKey = "secret-key",
            model = "M2-her",
            requestUrl = "https://api.minimax.io"
        ).normalized()

        assertEquals(MiniMaxConfig.DEFAULT_REQUEST_URL, normalized.requestUrl)
    }

    @Test
    fun hasValidRequestUrl_rejectsUnusableValuesThatIsCompleteAccepts() {
        val unusable = MiniMaxConfig(
            apiKey = "secret-key",
            model = "M2-her",
            requestUrl = "not-a-url"
        )

        // isComplete only checks presence, which is exactly why the caller must
        // pre-validate the URL before starting a request.
        assertTrue(unusable.isComplete())
        assertFalse(unusable.hasValidRequestUrl())
    }

    @Test
    fun hasValidRequestUrl_acceptsAnHttpUrl() {
        assertTrue(
            MiniMaxConfig(
                apiKey = "secret-key",
                model = "M2-her",
                requestUrl = "https://api.minimax.io/v1/text/chatcompletion_v2"
            ).hasValidRequestUrl()
        )
    }

    @Test
    fun normalized_sanitizesUnsupportedThinkingEffortAndPreservesSupportedChoice() {
        val supported = MiniMaxConfig(
            apiKey = "secret-key",
            model = "deepseek-flash",
            requestUrl = "https://api.deepseek.com/chat/completions",
            thinkingEffort = AiThinkingEffort.HIGH
        ).normalized()
        assertEquals(AiThinkingEffort.HIGH, supported.thinkingEffort)

        val unsupportedModel = MiniMaxConfig(
            apiKey = "secret-key",
            model = "M2-her",
            requestUrl = "https://api.minimax.io/v1/text/chatcompletion_v2",
            thinkingEffort = AiThinkingEffort.MAX
        ).normalized()
        assertEquals(AiThinkingEffort.SERVER_DEFAULT, unsupportedModel.thinkingEffort)

        val unsupportedHost = MiniMaxConfig(
            apiKey = "secret-key",
            model = "deepseek-flash",
            requestUrl = "https://proxy.example/v1/chat/completions",
            thinkingEffort = AiThinkingEffort.LOW
        ).normalized()
        assertEquals(AiThinkingEffort.SERVER_DEFAULT, unsupportedHost.thinkingEffort)
    }
}
