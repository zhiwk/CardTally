package com.example.cardtally.ai

import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.network.AiThinkingEffort
import com.example.cardtally.network.MiniMaxConfig
import com.example.cardtally.network.MiniMaxErrorType
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RecordToolClientTest {
    private val client = RecordToolClient()

    @Test fun rejectedRequest_keepsStatusWithoutExposingProviderDetails() {
        val result = client.decodeResponse(400, """{"error":{"message":"private provider request details"}}""")
            as RecordToolClient.Result.Failure
        assertEquals(MiniMaxErrorType.INVALID_REQUEST, result.type)
        assertEquals(400, result.statusCode)
        assertNull(result.protocolReason)
        assertFalse(result.toString().contains("private provider"))
    }

    @Test fun successfulHttpWithInvalidPayload_isAProtocolFailure() {
        val result = client.decodeResponse(200, "<html>private upstream failure</html>")
            as RecordToolClient.Result.Failure
        assertEquals(MiniMaxErrorType.PARSE, result.type)
        assertEquals(RecordToolProtocol.FailureReason.MALFORMED_RESPONSE, result.protocolReason)
        assertNull(result.statusCode)
        assertFalse(result.toString().contains("private upstream"))
    }

    @Test fun authAndRateLimits_remainSeparateFromToolCompatibility() {
        listOf(401 to MiniMaxErrorType.AUTH, 429 to MiniMaxErrorType.RATE_LIMIT).forEach { (status, type) ->
            val result = client.decodeResponse(status, "{}") as RecordToolClient.Result.Failure
            assertEquals(type, result.type)
            assertEquals(status, result.statusCode)
            assertNull(result.protocolReason)
        }
    }

    @Test fun normalMultiCallResponse_isAcceptedByTheClient() {
        val body = """{"choices":[{"message":{"content":null,"tool_calls":[
            {"id":"accounts","type":"function","function":{"name":"record_options","arguments":"{\"keyword\":\"Wallet\"}"}},
            {"id":"categories","type":"function","function":{"name":"record_options","arguments":"{\"keyword\":\"Food\"}"}}
        ]}}]}"""
        val result = client.decodeResponse(200, body) as RecordToolClient.Result.Success
        assertEquals(listOf("accounts", "categories"), result.reply.calls.map { it.id })
    }

    @Test fun toolRequestBody_appliesDeepSeekThinkingOnlyForSupportedProfile() {
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", "hello"))
        val deepSeek = RecordToolClient().buildRequestBody(
            MiniMaxConfig(
                apiKey = "test-key",
                model = "deepseek-v4-pro",
                requestUrl = "https://api.deepseek.com/chat/completions",
                thinkingEffort = AiThinkingEffort.MAX
            ),
            messages,
            allowWrites = true
        )
        assertEquals("enabled", deepSeek.getJSONObject("thinking").getString("type"))
        assertEquals("max", deepSeek.getString("reasoning_effort"))
        assertEquals("auto", deepSeek.getString("tool_choice"))
        assertFalse(deepSeek.getBoolean("stream"))

        val unsupported = RecordToolClient().buildRequestBody(
            MiniMaxConfig(
                apiKey = "test-key",
                model = "M2-her",
                requestUrl = "https://api.minimax.io/v1/text/chatcompletion_v2",
                thinkingEffort = AiThinkingEffort.HIGH
            ),
            messages,
            allowWrites = true
        )
        assertFalse(unsupported.has("thinking"))
        assertFalse(unsupported.has("reasoning_effort"))
    }

    @Test fun deepSeekToolRequestBody_keepsToolsAndContainsHistoryOnlyInsideUserBlock() {
        val history = listOf(
            AiChatMessage(sessionId = 1, role = AiChatRole.USER, content = "之前问过午餐"),
            AiChatMessage(sessionId = 1, role = AiChatRole.ASSISTANT, content = "之前答复：午餐 12 元",
                reasoning = "历史思考不应发送")
        )
        val messages = JSONArray()
            .put(RecordToolProtocol.systemMessage("2026-12-23", readOnlyHistoryContext = true))
        RecordToolProtocol.appendToolUserContext(messages, history, "本轮查账", flattenHistory = true)
        val body = RecordToolClient().buildRequestBody(
            MiniMaxConfig(
                apiKey = "test-key",
                model = "deepseek-flash",
                requestUrl = "https://api.deepseek.com/chat/completions",
                thinkingEffort = AiThinkingEffort.SERVER_DEFAULT
            ),
            messages,
            allowWrites = true
        )
        assertFalse(body.has("thinking"))
        assertFalse(body.has("reasoning_effort"))
        assertTrue(body.getJSONArray("tools").length() > 0)
        assertEquals("auto", body.getString("tool_choice"))
        val sent = body.getJSONArray("messages")
        assertEquals(listOf("system", "user"), (0 until sent.length()).map {
            sent.getJSONObject(it).getString("role")
        })
        val userBlock = JSONObject(sent.getJSONObject(1).getString("content"))
        assertEquals("本轮查账", userBlock.getString("current_user_request"))
        val prior = userBlock.getJSONObject("read_only_history").getJSONArray("messages")
        assertEquals(listOf("user", "assistant"), (0 until prior.length()).map {
            prior.getJSONObject(it).getString("role")
        })
        assertFalse(body.toString().contains("历史思考不应发送"))
    }

    @Test fun structuredRequestBody_doesNotRegisterRecordOptions() {
        val body = RecordToolClient().buildRequestBody(
            MiniMaxConfig(
                apiKey = "test-key",
                model = "deepseek-flash",
                requestUrl = "https://api.deepseek.com/v1/chat/completions"
            ),
            JSONArray(),
            allowWrites = false,
            allowRecordRows = false,
            allowAggregate = true,
            allowRecordOptions = false
        )
        val names = (0 until body.getJSONArray("tools").length()).map {
            body.getJSONArray("tools").getJSONObject(it).getJSONObject("function").getString("name")
        }
        assertEquals(listOf("analyze_records"), names)
    }
}
