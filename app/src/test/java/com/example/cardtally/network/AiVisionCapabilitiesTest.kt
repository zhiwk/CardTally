package com.example.cardtally.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Test

class AiVisionCapabilitiesTest {
    @Test
    fun onlyOfficialDeepSeekFlashChatCompletionsIsAccepted() {
        assertTrue(
            AiVisionCapabilities.supportsOfficialDeepSeekFlash(
                config("deepseek-flash", "https://api.deepseek.com/v1/chat/completions")
            )
        )
        assertFalse(
            AiVisionCapabilities.supportsOfficialDeepSeekFlash(
                config("deepseek-v4-pro", "https://api.deepseek.com/v1/chat/completions")
            )
        )
        assertFalse(
            AiVisionCapabilities.supportsOfficialDeepSeekFlash(
                config("deepseek-flash", "https://proxy.example/v1/chat/completions")
            )
        )
        assertFalse(
            AiVisionCapabilities.supportsOfficialDeepSeekFlash(
                config("deepseek-flash", "http://api.deepseek.com/v1/chat/completions")
            )
        )
        assertFalse(
            AiVisionCapabilities.supportsOfficialDeepSeekFlash(
                config("deepseek-flash", "https://api.deepseek.com:8443/v1/chat/completions")
            )
        )
    }

    @Test
    fun visualTransportNeverFollowsHttpOrSslRedirects() {
        val base = OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        val vision = AiVisionCapabilities.withoutRedirects(base)
        assertFalse(vision.followRedirects)
        assertFalse(vision.followSslRedirects)
        assertTrue("text transport is not silently changed", base.followRedirects)
    }

    @Test
    fun cancelledPreparationCannotEnqueueARequest() {
        val client = OkHttpClient()
        val call = client.newCall(
            Request.Builder().url("https://api.deepseek.com/v1/chat/completions").build()
        )
        val handle = MiniMaxRequestHandle {}
        handle.cancel()
        var enqueued = false
        assertFalse(handle.enqueueIfActive(call) { enqueued = true })
        assertFalse(enqueued)
        call.cancel()
    }

    private fun config(model: String, url: String) = MiniMaxConfig(
        apiKey = "test-key",
        model = model,
        requestUrl = url
    )
}
