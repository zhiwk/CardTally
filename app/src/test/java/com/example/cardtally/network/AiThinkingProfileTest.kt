package com.example.cardtally.network

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiThinkingProfileTest {
    private val deepSeekUrl = "https://api.deepseek.com/chat/completions"

    @Test
    fun deepSeekV4OfficialChatCompletions_supportsOnlyDocumentedEfforts() {
        listOf("deepseek-flash", "deepseek-v4-pro").forEach { model ->
            assertTrue(AiThinkingProfiles.supports(model, deepSeekUrl))
            assertTrue(AiThinkingProfiles.supports(model, "https://api.deepseek.com/v1/chat/completions"))
            assertEquals(
                listOf(
                    AiThinkingEffort.SERVER_DEFAULT,
                    AiThinkingEffort.NONE,
                    AiThinkingEffort.LOW,
                    AiThinkingEffort.HIGH,
                    AiThinkingEffort.MAX
                ),
                AiThinkingProfiles.availableEfforts(model, deepSeekUrl)
            )
        }
    }

    @Test
    fun unsupportedModelsHostsAndLegacyEndpoints_doNotAttachThinkingFields() {
        listOf(
            "M2-her" to deepSeekUrl,
            "deepseek-flash" to "https://api.minimax.io/v1/chat/completions",
            "deepseek-flash" to "https://api.deepseek.com/v1/text/chatcompletion_v2",
            "deepseek-flash" to "https://proxy.example/v1/chat/completions",
            "deepseek-chat" to deepSeekUrl
        ).forEach { (model, url) ->
            assertFalse("$model @ $url", AiThinkingProfiles.supports(model, url))
            assertEquals(
                listOf(AiThinkingEffort.SERVER_DEFAULT),
                AiThinkingProfiles.availableEfforts(model, url)
            )
            val body = AiThinkingProfiles.applyTo(
                JSONObject().put("model", model), model, url, AiThinkingEffort.HIGH
            )
            assertFalse(body.has("thinking"))
            assertFalse(body.has("reasoning_effort"))
        }
    }

    @Test
    fun toolThinkingPredicate_requiresOfficialDeepSeekWithThinkingEnabledOrDefault() {
        listOf("deepseek-flash", "deepseek-v4-pro").forEach { model ->
            assertTrue(AiThinkingProfiles.requiresDeepSeekToolThinking(
                model, deepSeekUrl, AiThinkingEffort.SERVER_DEFAULT
            ))
            assertTrue(AiThinkingProfiles.requiresToolReasoningReplay(
                model, "https://api.deepseek.com/v1/chat/completions", AiThinkingEffort.HIGH
            ))
            assertFalse(AiThinkingProfiles.requiresDeepSeekToolThinking(
                model, deepSeekUrl, AiThinkingEffort.NONE
            ))
            assertFalse(AiThinkingProfiles.requiresToolReasoningReplay(
                model, deepSeekUrl, AiThinkingEffort.NONE
            ))
        }
        listOf(
            "deepseek-flash" to "https://api.minimax.io/v1/chat/completions",
            "deepseek-flash" to "https://proxy.example/v1/chat/completions",
            "deepseek-flash" to "https://api.deepseek.com/v1/text/chatcompletion_v2",
            "M2-her" to deepSeekUrl
        ).forEach { (model, url) ->
            assertFalse(AiThinkingProfiles.requiresDeepSeekToolThinking(
                model, url, AiThinkingEffort.HIGH
            ))
        }
    }

    @Test
    fun officialFields_mapCanonicalEffortValuesAndServerDefaultAddsNothing() {
        val defaultBody = AiThinkingProfiles.applyTo(
            JSONObject(), "deepseek-flash", deepSeekUrl, AiThinkingEffort.SERVER_DEFAULT
        )
        assertFalse(defaultBody.has("thinking"))
        assertFalse(defaultBody.has("reasoning_effort"))

        val offBody = AiThinkingProfiles.applyTo(
            JSONObject(), "deepseek-flash", deepSeekUrl, AiThinkingEffort.NONE
        )
        assertEquals("disabled", offBody.getJSONObject("thinking").getString("type"))
        assertFalse(offBody.has("reasoning_effort"))

        AiThinkingEffort.entries.filter { it in setOf(AiThinkingEffort.LOW, AiThinkingEffort.HIGH, AiThinkingEffort.MAX) }
            .forEach { effort ->
                val body = AiThinkingProfiles.applyTo(JSONObject(), "deepseek-flash", deepSeekUrl, effort)
                assertEquals("enabled", body.getJSONObject("thinking").getString("type"))
                assertEquals(effort.storageValue, body.getString("reasoning_effort"))
            }
    }
}
