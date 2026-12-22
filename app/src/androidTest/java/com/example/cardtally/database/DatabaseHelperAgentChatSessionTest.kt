package com.example.cardtally.database

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.model.AiChatAnalysis
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseHelperAgentChatSessionTest {

    private lateinit var databaseHelper: DatabaseHelper

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("CardTally.db")
        databaseHelper = DatabaseHelper(context)
    }

    @After
    fun tearDown() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        databaseHelper.close()
        context.deleteDatabase("CardTally.db")
    }

    @Test
    fun aiChatSessions_areReturnedByLatestUpdateDescending() {
        val olderId = databaseHelper.addAiChatSession(
            title = "旧会话",
            createdAt = 1_000L,
            updatedAt = 2_000L
        )
        val newerId = databaseHelper.addAiChatSession(
            title = "新会话",
            createdAt = 3_000L,
            updatedAt = 4_000L
        )

        val sessions = databaseHelper.getAiChatSessions()

        assertEquals(listOf(newerId, olderId), sessions.map { it.id })
        assertEquals(listOf("新会话", "旧会话"), sessions.map { it.title })
        val ledgerId = databaseHelper.getCurrentLedger()!!.id
        assertTrue(sessions.all { it.ledgerId == ledgerId })
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val otherLedger = databaseHelper.addLedger("其他账本")
        DatabaseHelper(context, otherLedger).use { other ->
            val otherSession = other.addAiChatSession("隔离会话")
            assertEquals(listOf(otherSession), other.getAiChatSessions().map { it.id })
            assertNull(other.getAiChatSessionById(olderId))
            assertTrue(other.getAiChatMessages(olderId).isEmpty())
        }
        databaseHelper.writableDatabase.execSQL("UPDATE ai_chat_sessions SET ledger_id = NULL WHERE id = ?", arrayOf(olderId))
        assertNull(databaseHelper.getAiChatSessionById(olderId)?.ledgerId)
        assertTrue(databaseHelper.bindAiChatSession(olderId, ledgerId))
        org.junit.Assert.assertFalse(databaseHelper.bindAiChatSession(olderId, otherLedger))
    }

    @Test
    fun updateAiChatSessionTitle_renamesSessionAndUpdatesTimestamp() {
        val sessionId = databaseHelper.addAiChatSession(
            title = "未命名会话",
            createdAt = 1_000L,
            updatedAt = 1_000L
        )

        val affectedRows = databaseHelper.updateAiChatSessionTitle(
            id = sessionId,
            title = "预算复盘",
            updatedAt = 5_000L
        )
        val session = databaseHelper.getAiChatSessionById(sessionId)

        assertEquals(1, affectedRows)
        assertEquals("预算复盘", session?.title)
        assertEquals(5_000L, session?.updatedAt)
    }

    @Test
    fun aiChatMessages_areScopedToSessionAndOrderedByCreatedTime() {
        val firstSessionId = databaseHelper.addAiChatSession("会话一", createdAt = 1_000L, updatedAt = 1_000L)
        val secondSessionId = databaseHelper.addAiChatSession("会话二", createdAt = 2_000L, updatedAt = 2_000L)

        databaseHelper.addAiChatMessage(
            AiChatMessage(
                sessionId = firstSessionId,
                role = AiChatRole.ASSISTANT,
                content = "第一条",
                createdAt = 3_000L
            )
        )
        databaseHelper.addAiChatMessage(
            AiChatMessage(
                sessionId = secondSessionId,
                role = AiChatRole.USER,
                content = "不应出现在会话一",
                createdAt = 3_500L
            )
        )
        databaseHelper.addAiChatMessage(
            AiChatMessage(
                sessionId = firstSessionId,
                role = AiChatRole.USER,
                content = "第二条",
                createdAt = 4_000L,
                isError = true
            )
        )

        val firstSessionMessages = databaseHelper.getAiChatMessages(firstSessionId)

        assertEquals(listOf("第一条", "第二条"), firstSessionMessages.map { it.content })
        assertEquals(listOf(AiChatRole.ASSISTANT, AiChatRole.USER), firstSessionMessages.map { it.role })
        assertTrue(firstSessionMessages.last().isError)
        assertEquals(listOf(3_000L, 4_000L), firstSessionMessages.map { it.createdAt })
    }

    @Test
    fun aiChatMessage_reasoningRoundTripsAndDefaultsToNull() {
        val sessionId = databaseHelper.addAiChatSession("会话", createdAt = 1_000L, updatedAt = 1_000L)
        databaseHelper.addAiChatMessage(
            AiChatMessage(
                sessionId = sessionId,
                role = AiChatRole.ASSISTANT,
                content = "回答",
                reasoning = "思考内容",
                isLocalOnly = true,
                createdAt = 3_000L
            )
        )
        databaseHelper.addAiChatMessage(
            AiChatMessage(
                sessionId = sessionId,
                role = AiChatRole.USER,
                content = "问题",
                createdAt = 4_000L
            )
        )

        val receipt = "本机查询回执"
        val analysis = AiChatAnalysis(
            receipt.length, "查询日期：2026-12-01 至 2026-12-10", partial = true,
            partialScope = "查询日期：2026-12-01 至 2026-12-10 · 关键词：咖啡"
        )
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = sessionId, role = AiChatRole.ASSISTANT,
            content = "$receipt\n\n分析未完成", reasoning = "模型说明",
            isError = true, createdAt = 5_000L, isLocalOnly = true, analysis = analysis
        ))

        val messages = databaseHelper.getAiChatMessages(sessionId)

        assertEquals("思考内容", messages.first { it.role == AiChatRole.ASSISTANT }.reasoning)
        assertNull(messages.first { it.role == AiChatRole.USER }.reasoning)
        assertTrue(messages.first { it.role == AiChatRole.ASSISTANT }.isLocalOnly)
        org.junit.Assert.assertFalse(messages.first { it.role == AiChatRole.USER }.isLocalOnly)
        assertNull(messages.first().analysis)
        assertEquals(analysis, messages.last().analysis)
        assertEquals("$receipt\n\n分析未完成", messages.last().content)
        assertEquals("分析未完成", messages.last().visibleContent)
        assertEquals("模型说明", messages.last().reasoning)
        assertTrue(messages.last().isError)
    }

    @Test
    fun legacyAnalysisSupplement_withoutPartialScope_stillDecodesAndKeepsTranscript() {
        val sessionId = databaseHelper.addAiChatSession("旧会话", createdAt = 1_000L, updatedAt = 1_000L)
        val receipt = "旧查询回执"
        val content = "$receipt\n\n旧建议正文"
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = sessionId, role = AiChatRole.ASSISTANT, content = content,
            reasoning = "旧思考", createdAt = 3_000L, isLocalOnly = true
        ))
        val legacySupplement = "CardTally/chat-analysis/v1:" + JSONObject()
            .put("receipt_length", receipt.length)
            .put("scope", "旧查询日期范围")
            .put("partial", true)
            .put("model_reasoning", "旧模型说明")
            .toString()
        databaseHelper.writableDatabase.execSQL(
            "UPDATE ai_chat_messages SET reasoning_content = ? WHERE session_id = ?",
            arrayOf(legacySupplement, sessionId)
        )
        val message = databaseHelper.getAiChatMessages(sessionId).single()
        val analysis = message.analysis
        assertEquals(AiChatAnalysis(receipt.length, "旧查询日期范围", partial = true), analysis)
        assertNull(analysis?.partialScope)
        assertEquals("旧模型说明", message.reasoning)
        assertEquals(content, message.content)
        assertEquals("旧建议正文", message.visibleContent)
    }
}
