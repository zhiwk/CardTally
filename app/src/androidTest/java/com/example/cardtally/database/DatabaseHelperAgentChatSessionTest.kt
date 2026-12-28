package com.example.cardtally.database

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.util.AiChatThumbnailCoordinator
import com.example.cardtally.util.AiChatThumbnailStore
import com.example.cardtally.util.DataTransferManager
import com.example.cardtally.ai.AiChatArchivePolicy
import com.example.cardtally.ai.AgentLegacyGreeting
import com.example.cardtally.ai.AiRecordAuditStore
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Record
import com.example.cardtally.model.AiChatAnalysis
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.model.AiClarificationCard
import com.example.cardtally.model.AiLocalNotice
import com.example.cardtally.model.AiQueryCard
import com.example.cardtally.model.AiRecordSnapshot
import com.example.cardtally.model.AiToolCard
import com.example.cardtally.model.AiToolCardType
import com.example.cardtally.model.AiToolStatus
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class DatabaseHelperAgentChatSessionTest {

    private lateinit var databaseHelper: DatabaseHelper

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        AiChatThumbnailCoordinator.clearPendingForTest()
        context.deleteDatabase("CardTally.db")
        databaseHelper = DatabaseHelper(context)
    }

    @After
    fun tearDown() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        AiChatThumbnailCoordinator.clearPendingForTest()
        databaseHelper.close()
        context.deleteDatabase("CardTally.db")
    }

    @Test
    fun aiChatSessions_areReturnedByLatestMessageTimeDescending() {
        val olderId = databaseHelper.addAiChatSession(
            title = "旧会话",
            createdAt = 1_000L
        )
        val newerId = databaseHelper.addAiChatSession(
            title = "新会话",
            createdAt = 3_000L
        )
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = olderId, role = AiChatRole.USER, content = "旧消息", createdAt = 3_000L
        ))
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = newerId, role = AiChatRole.USER, content = "新消息", createdAt = 4_000L
        ))

        val sessions = databaseHelper.getAiChatSessions()

        assertEquals(listOf(newerId, olderId), sessions.map { it.id })
        assertEquals(listOf("新会话", "旧会话"), sessions.map { it.title })
        assertEquals(listOf(4_000L, 3_000L), sessions.map { it.updatedAt })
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

        val firstMessage = databaseHelper.addAiChatSessionWithFirstMessage(
            "延迟创建会话",
            AiChatMessage(
                sessionId = -101L,
                role = AiChatRole.USER,
                content = "第一次已发送",
                createdAt = 6_000L
            )
        )
        assertTrue(firstMessage.sessionId > 0L)
        assertTrue(firstMessage.id > 0L)
        assertEquals(
            listOf("第一次已发送"),
            databaseHelper.getAiChatMessages(firstMessage.sessionId).map { it.content }
        )
        assertEquals(
            6_000L,
            databaseHelper.getAiChatSessionById(firstMessage.sessionId)?.updatedAt
        )

        databaseHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_first_ai_message BEFORE INSERT ON ai_chat_messages " +
                "BEGIN SELECT RAISE(ABORT, 'synthetic first-message failure'); END"
        )
        var failedAtomically = false
        try {
            databaseHelper.addAiChatSessionWithFirstMessage(
                "不得留下空会话",
                AiChatMessage(
                    sessionId = -102L,
                    role = AiChatRole.USER,
                    content = "首条消息故障注入",
                    createdAt = 7_000L
                )
            )
        } catch (_: Exception) {
            failedAtomically = true
        } finally {
            databaseHelper.writableDatabase.execSQL(
                "DROP TRIGGER IF EXISTS fail_first_ai_message"
            )
        }
        assertTrue(failedAtomically)
        assertTrue(
            "failed first-message insert rolls back its session row",
            databaseHelper.getAiChatSessions().none { it.title == "不得留下空会话" }
        )
    }

    @Test
    fun crossLedgerSessionPreviewsKeepOnlyEachSessionsLatestRealMessage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val selectedLedgerId = requireNotNull(databaseHelper.getCurrentLedger()).id
        val currentLedgerSession = databaseHelper.addAiChatSession("当前账本会话")
        val legacyEmptySession = databaseHelper.addAiChatSession("旧空行", createdAt = 500L)
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = currentLedgerSession,
            role = AiChatRole.USER,
            content = "旧问题",
            createdAt = 1_000L
        ))
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = currentLedgerSession,
            role = AiChatRole.ASSISTANT,
            content = "最后的 AI 回复",
            createdAt = 2_000L
        ))

        val otherLedgerId = databaseHelper.addLedger("另一个账本")
        var otherLedgerSession = 0L
        var archivedSession = 0L
        DatabaseHelper(context, otherLedgerId).use { otherLedger ->
            otherLedgerSession = otherLedger.addAiChatSession("另一账本会话")
            otherLedger.addAiChatMessage(AiChatMessage(
                sessionId = otherLedgerSession,
                role = AiChatRole.USER,
                content = "最后的用户消息",
                createdAt = 3_000L
            ))
            archivedSession = otherLedger.addAiChatSession("归档账本会话")
            otherLedger.addAiChatMessage(AiChatMessage(
                sessionId = archivedSession,
                role = AiChatRole.ASSISTANT,
                content = "归档会话回复",
                createdAt = 4_000L
            ))
            assertTrue(otherLedger.archiveAiChatSession(archivedSession))
        }

        val ordinary = databaseHelper.getAiChatSessionPreviews()
        assertEquals(
            AiChatRole.ASSISTANT,
            ordinary.single { it.session.id == currentLedgerSession }.lastMessage?.role
        )
        assertEquals(
            "最后的 AI 回复",
            ordinary.single { it.session.id == currentLedgerSession }.lastMessage?.content
        )
        assertEquals(
            AiChatRole.USER,
            ordinary.single { it.session.id == otherLedgerSession }.lastMessage?.role
        )
        assertTrue(ordinary.none { it.session.id == archivedSession })
        assertTrue("legacy empty rows are hidden from history, not deleted",
            ordinary.none { it.session.id == legacyEmptySession })
        assertNotNull(databaseHelper.getAiChatSessionById(legacyEmptySession))
        assertEquals(
            listOf(archivedSession),
            databaseHelper.getAiChatSessionPreviews(archived = true).map { it.session.id }
        )
        assertEquals(selectedLedgerId, DatabaseHelper(context).use { it.getCurrentLedger()?.id })
    }

    @Test
    fun pollutedViewedTimeAndEmptySessionsDoNotOverrideMessageSort() {
        val older = databaseHelper.addAiChatSession("较早", createdAt = 1_000L, updatedAt = 9_000L)
        val newer = databaseHelper.addAiChatSession("较新", createdAt = 2_000L)
        val tiedOlder = databaseHelper.addAiChatSession("同时间旧", createdAt = 1_500L)
        val emptyNewest = databaseHelper.addAiChatSession("空会话", createdAt = 10_000L, updatedAt = 8_000L)
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = older, role = AiChatRole.USER, content = "旧问题", createdAt = 1_000L
        ))
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = older, role = AiChatRole.ASSISTANT, content = "旧回答", createdAt = 2_000L
        ))
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = newer, role = AiChatRole.USER, content = "新问题", createdAt = 5_000L
        ))
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = tiedOlder, role = AiChatRole.USER, content = "同时问题", createdAt = 5_000L
        ))
        // Old builds bumped updated_at whenever a session was opened or switched.
        databaseHelper.writableDatabase.execSQL("UPDATE ai_chat_sessions SET updated_at = 999999")
        val rawBefore = rawSessionUpdatedAt(newer)

        val sessions = databaseHelper.getAiChatSessions()

        assertEquals(listOf(newer, tiedOlder, older, emptyNewest), sessions.map { it.id })
        assertEquals(listOf(5_000L, 5_000L, 2_000L, 0L), sessions.map { it.updatedAt })
        assertEquals("reading sessions must stay read-only, not migrate", rawBefore, rawSessionUpdatedAt(newer))
        assertEquals(0L, databaseHelper.getAiChatSessionById(emptyNewest)?.updatedAt)
    }

    @Test
    fun metadataUpdatesResolveMessageTimeWithoutBumpingOrKeepingPollution() {
        val sessionId = databaseHelper.addAiChatSession("会话", createdAt = 1_000L, updatedAt = 5_000L)
        val userId = databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = sessionId, role = AiChatRole.USER, content = "问题", createdAt = 3_000L
        ))
        val assistantId = databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = sessionId, role = AiChatRole.ASSISTANT, content = "回答", createdAt = 3_500L
        ))
        databaseHelper.writableDatabase.execSQL("UPDATE ai_chat_sessions SET updated_at = 999999")
        assertEquals(3_500L, databaseHelper.getAiChatSessionById(sessionId)?.updatedAt)

        databaseHelper.updateAiChatSessionTitle(sessionId, "改名")
        assertEquals(3_500L, databaseHelper.getAiChatSessionById(sessionId)?.updatedAt)

        val loadedUser = databaseHelper.getAiChatMessages(sessionId).single { it.id == userId }
        assertEquals(1, databaseHelper.updateAiChatMessage(
            loadedUser.copy(localThumbnail = "0123456789abcdef0123456789abcdef")
        ))
        assertEquals(3_500L, databaseHelper.getAiChatSessionById(sessionId)?.updatedAt)
        assertEquals(3_500L, rawSessionUpdatedAt(sessionId))

        val loadedAssistant = databaseHelper.getAiChatMessages(sessionId).single { it.id == assistantId }
        assertEquals(1, databaseHelper.updateAiChatMessage(
            loadedAssistant.copy(content = "回答（更新）")
        ))
        assertEquals(3_500L, databaseHelper.getAiChatSessionById(sessionId)?.updatedAt)

        // A received reply that finishes an existing row advances the message and session time.
        assertEquals(1, databaseHelper.updateAiChatMessage(
            loadedAssistant.copy(content = "回答（完成）", createdAt = 4_200L)
        ))
        assertEquals(4_200L, databaseHelper.getAiChatSessionById(sessionId)?.updatedAt)
        assertEquals(4_200L, rawSessionUpdatedAt(sessionId))
    }

    @Test
    fun legacyGreetingOnlySessionHasNoMessageTimeAndSortsAfterRealHistory() {
        val real = databaseHelper.addAiChatSession("真实会话", createdAt = 1_000L)
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = real, role = AiChatRole.USER, content = "真实问题", createdAt = 3_000L
        ))
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = real, role = AiChatRole.ASSISTANT, content = "真实回答", createdAt = 3_500L
        ))
        val greetingOnly = databaseHelper.addAiChatSession("仅欢迎", createdAt = 5_000L, updatedAt = 9_000L)
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = greetingOnly,
            role = AiChatRole.ASSISTANT,
            content = "你好，我是卡片记账的 AI 助手。可以和我聊聊消费、预算和财务安排。开启账单操作后，可请求查询、新增、修改或删除当前账本的账单；新增、修改和删除需你核对并确认后执行。",
            createdAt = 9_000L
        ))
        val greetingAndReal = databaseHelper.addAiChatSession("欢迎加真实", createdAt = 2_000L)
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = greetingAndReal,
            role = AiChatRole.ASSISTANT,
            content = "Hello. How can I help you today?",
            createdAt = 100L
        ))
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = greetingAndReal, role = AiChatRole.USER, content = "继续问", createdAt = 4_000L
        ))
        val greetingOnlySecond = databaseHelper.addAiChatSession(
            "第二个仅欢迎", createdAt = 6_000L, updatedAt = 9_500L
        )
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = greetingOnlySecond,
            role = AiChatRole.ASSISTANT,
            content = "Hello. How can I help you today?",
            createdAt = 9_500L
        ))

        val sessions = databaseHelper.getAiChatSessions()

        assertEquals(
            listOf(greetingAndReal, real, greetingOnlySecond, greetingOnly),
            sessions.map { it.id }
        )
        assertEquals(4_000L, sessions[0].updatedAt)
        assertEquals(3_500L, sessions[1].updatedAt)
        assertEquals("first greeting-only empty session has no message time", 0L, sessions[2].updatedAt)
        assertEquals("second greeting-only empty session has no message time", 0L, sessions[3].updatedAt)
        assertEquals(9000L, databaseHelper.getAiChatMessages(greetingOnly).single().createdAt)
        assertEquals(9500L, databaseHelper.getAiChatMessages(greetingOnlySecond).single().createdAt)
    }

    @Test
    fun greetingTextAfterRealUserMessageIsNotTreatedAsOpeningPlaceholder() {
        val session = databaseHelper.addAiChatSession("后置同文", createdAt = 1_000L)
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = session, role = AiChatRole.USER, content = "继续", createdAt = 2_000L
        ))
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = session,
            role = AiChatRole.ASSISTANT,
            content = "你好！有什么我可以帮助你的吗？",
            createdAt = 2_500L
        ))

        assertEquals(2_500L, databaseHelper.getAiChatSessionById(session)?.updatedAt)
    }

    private fun rawSessionUpdatedAt(sessionId: Long): Long =
        databaseHelper.readableDatabase.rawQuery(
            "SELECT updated_at FROM ai_chat_sessions WHERE id = ?", arrayOf(sessionId.toString())
        ).use { cursor ->
            require(cursor.moveToFirst())
            cursor.getLong(0)
        }

    @Test
    fun updateAiChatSessionTitle_renamesSessionWithoutChangingMessageTime() {
        val sessionId = databaseHelper.addAiChatSession(
            title = "未命名会话",
            createdAt = 1_000L
        )
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = sessionId, role = AiChatRole.USER, content = "消息", createdAt = 3_000L
        ))

        val affectedRows = databaseHelper.updateAiChatSessionTitle(
            id = sessionId,
            title = "预算复盘"
        )
        val session = databaseHelper.getAiChatSessionById(sessionId)

        assertEquals(1, affectedRows)
        assertEquals("预算复盘", session?.title)
        assertEquals(3_000L, session?.updatedAt)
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

    @Test
    fun toolCards_roundTripHidesTranscriptPrefixAndUpdateKeepsSingleRow() {
        val sessionId = databaseHelper.addAiChatSession("卡片会话", createdAt = 1_000L, updatedAt = 1_000L)
        val receipt = "已完成：新增账单\n账单 1"
        val content = "$receipt\n\n模型答复"
        val snapshot = AiRecordSnapshot(
            recordId = 1L, ledgerId = 2L, ledgerName = "日常账本", type = 0,
            amount = "12.50", fee = "0.00", date = "2026-12-02",
            categoryId = 3L, categoryPath = "餐饮食品 / 餐饮", categoryName = "餐饮",
            categoryIcon = "tabler_tools_kitchen", assetId = 4L, assetName = "钱包",
            description = "午餐", anchor = "anchor-1"
        )
        val cards = listOf(
            AiToolCard(AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot),
            AiToolCard(
                AiToolCardType.QUERY, AiToolStatus.SUCCESS,
                query = AiQueryCard(
                    ledgerName = "日常账本", startDate = "2026-12-01", endDate = "2026-12-31",
                    keyword = "午餐", returnedCount = 1, hasMore = false, explicitDetails = true,
                    rows = listOf(snapshot)
                )
            )
        )
        val clarification = AiClarificationCard(
            id = "clarify-test", ledgerId = 2L, sessionId = sessionId,
            createdAtMillis = 1234L,
            type = 0, date = "2026-12-24", categoryId = 3L,
            categoryPath = "医疗 / 药品", categoryHint = "药品", categorySuggested = true,
            categorySuggestionIds = listOf(3L, 4L),
            categorySuggestionPaths = listOf("医疗 / 药品", "医疗 / 中药"),
            description = "买药",
            amount = null, amountHint = "6.00", assetResolved = false,
            paymentHint = "支付宝", question = "请确认", isVisionCandidate = true
        )
        val id = databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = sessionId, role = AiChatRole.ASSISTANT, content = content,
            reasoning = "思考", createdAt = 10L, isLocalOnly = true,
            toolCards = cards, transcriptPrefixLength = receipt.length,
            localNotice = AiLocalNotice.FOLLOWUP_FAILED, clarification = clarification,
            foldProcessCards = true, explicitReplyRequest = true
        ))
        val loaded = databaseHelper.getAiChatMessages(sessionId).single()
        assertEquals(cards, loaded.toolCards)
        assertEquals("模型答复", loaded.visibleContent)
        assertEquals(receipt.length, loaded.transcriptPrefixLength)
        assertEquals("思考", loaded.reasoning)
        assertEquals(AiLocalNotice.FOLLOWUP_FAILED, loaded.localNotice)
        assertEquals(clarification, loaded.clarification)
        assertTrue(loaded.foldProcessCards)
        assertTrue(loaded.explicitReplyRequest)
        val rawSupplement = databaseHelper.readableDatabase.rawQuery(
            "SELECT reasoning_content FROM ai_chat_messages WHERE id = ?", arrayOf(id.toString())
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
        }
        assertFalse("active API-derived fingerprint must never be persisted", rawSupplement.contains("config_fingerprint"))
        assertFalse("API key itself must never be persisted in cards", rawSupplement.contains("test-key-no-network"))

        val badFeeSession = databaseHelper.addAiChatSession("坏手续费", createdAt = 9_000L, updatedAt = 9_000L)
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = badFeeSession, role = AiChatRole.ASSISTANT, content = "坏手续费",
            createdAt = 9_000L, isLocalOnly = true,
            clarification = clarification.copy(id = "bad-fee", sessionId = badFeeSession, fee = "bad")
        ))
        val invalidCard = databaseHelper.getAiChatMessages(badFeeSession).single()
        assertNull("invalid persisted fee must drop the local card instead of defaulting to zero", invalidCard.clarification)

        val updatedContent = "$receipt\n\n最终答复"
        assertEquals(1, databaseHelper.updateAiChatMessage(loaded.copy(content = updatedContent, isError = true)))
        val messages = databaseHelper.getAiChatMessages(sessionId)
        assertEquals(1, messages.size)
        assertEquals(id, messages.single().id)
        assertEquals(updatedContent, messages.single().content)
        assertEquals("最终答复", messages.single().visibleContent)
        assertEquals(cards, messages.single().toolCards)
        assertEquals(clarification, messages.single().clarification)
        assertTrue(messages.single().explicitReplyRequest)
        assertTrue(messages.single().isError)
    }

    @Test
    fun malformedToolCardMetadata_fallsBackToReadableTranscript() {
        val sessionId = databaseHelper.addAiChatSession("损坏元数据", createdAt = 1_000L, updatedAt = 1_000L)
        val content = "本机回执\n\n正文"
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = sessionId, role = AiChatRole.ASSISTANT, content = content,
            createdAt = 3_000L, isLocalOnly = true
        ))
        val malformed = "CardTally/chat-analysis/v1:" + JSONObject()
            .put("tool_cards", JSONArray().put(JSONObject().put("type", "unknown")))
            .put("transcript_prefix_length", 4)
            .toString()
        databaseHelper.writableDatabase.execSQL(
            "UPDATE ai_chat_messages SET reasoning_content = ? WHERE session_id = ?",
            arrayOf(malformed, sessionId)
        )
        val message = databaseHelper.getAiChatMessages(sessionId).single()
        assertNull(message.reasoning)
        assertTrue(message.toolCards.isEmpty())
        assertNull(message.transcriptPrefixLength)
        assertEquals(content, message.visibleContent)

        val nonLocalId = databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = sessionId, role = AiChatRole.ASSISTANT, content = "异常元数据正文",
            reasoning = "CardTally/chat-analysis/v1:" + "{\"transcript_prefix_length\":4}",
            createdAt = 4_000L, isLocalOnly = false
        ))
        val repaired = databaseHelper.getAiChatMessages(sessionId).single { it.id == nonLocalId }
        assertNull("local metadata must never leak as reasoning", repaired.reasoning)
        assertTrue(repaired.toolCards.isEmpty())
        assertNull(repaired.transcriptPrefixLength)
        assertEquals("异常元数据正文", repaired.visibleContent)
    }

    @Test
    fun localThumbnail_persistsReloadsSanitizesBackupsAndCleansOrphansAndSessions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        AiChatThumbnailStore.directory(context).deleteRecursively()
        val sessionId = databaseHelper.addAiChatSession(
            "图片会话", createdAt = 1_000L, updatedAt = 1_000L
        )
        val token = requireNotNull(AiChatThumbnailStore.save(context, byteArrayOf(1, 2, 3)))
        val orphan = requireNotNull(AiChatThumbnailStore.save(context, byteArrayOf(4, 5, 6)))
        val temp = File(AiChatThumbnailStore.directory(context), ".tmp-orphan").apply {
            writeBytes(byteArrayOf(7))
        }
        databaseHelper.addAiChatMessage(
            AiChatMessage(
                sessionId = sessionId,
                role = AiChatRole.USER,
                content = "请看这张图",
                createdAt = 2_000L,
                localThumbnail = token
            )
        )
        assertNotNull(AiChatThumbnailStore.file(context, token))

        databaseHelper.close()
        databaseHelper = DatabaseHelper(context)
        val reloaded = databaseHelper.getAiChatMessages(sessionId).single()
        assertEquals(token, reloaded.localThumbnail)
        assertEquals("请看这张图", reloaded.content)
        assertNull("opaque thumbnail metadata must not leak as reasoning", reloaded.reasoning)

        val exported = DataTransferManager(context).use { it.exportJson() }
        assertFalse("backup must not contain the opaque local image token", exported.contains(token))
        assertFalse("backup must strip local_thumbnail metadata", exported.contains("local_thumbnail"))

        databaseHelper.cleanupAiChatThumbnailOrphans()
        assertNull(AiChatThumbnailStore.file(context, orphan))
        assertFalse(temp.exists())
        assertNotNull("referenced thumbnail survives orphan cleanup",
            AiChatThumbnailStore.file(context, token))

        assertTrue(databaseHelper.deleteAiChatSession(sessionId))
        assertNull(AiChatThumbnailStore.file(context, token))
        assertTrue(databaseHelper.getAiChatMessages(sessionId).isEmpty())
        assertFalse("missing session deletion is a safe no-op",
            databaseHelper.deleteAiChatSession(sessionId))
        assertNull(AiChatThumbnailStore.file(context, "f".repeat(32)))

        // Global serial queue: a cleanup submitted while a sent-image write is in flight must run
        // after file+DB commit, and new views immediately see the pending preview/token event.
        val session2 = databaseHelper.addAiChatSession("并发会话", createdAt = 3_000L, updatedAt = 3_000L)
        val savedMessage2 = AiChatMessage(
            sessionId = session2, role = AiChatRole.USER, content = "方便面", createdAt = 3_100L
        )
        val message2Id = databaseHelper.addAiChatMessage(savedMessage2)
        val message2 = savedMessage2.copy(id = message2Id)
        val ledgerId = requireNotNull(databaseHelper.getCurrentLedger()).id
        val imageFile = File.createTempFile("coordinator-", ".jpg", context.cacheDir)
        val bitmap = Bitmap.createBitmap(48, 32, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(0xFF336699.toInt())
            imageFile.outputStream().use { output ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output))
            }
        } finally {
            bitmap.recycle()
        }
        val preview = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val bound = CountDownLatch(1)
        val boundToken = AtomicReference<String?>()
        val listener = object : AiChatThumbnailCoordinator.Listener {
            override fun onTokenBound(sessionId: Long, messageId: Long, token: String) {
                if (sessionId == session2 && messageId == message2Id) {
                    boundToken.set(token)
                    bound.countDown()
                }
            }
        }
        AiChatThumbnailCoordinator.addListener(listener)
        val pendingTemp = File(AiChatThumbnailStore.directory(context), ".tmp-race-cleanup").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1))
        }
        try {
            AiChatThumbnailCoordinator.enqueueSentImage(
                context, Uri.fromFile(imageFile),
                message2, session2, ledgerId, preview
            )
            assertNotNull("new view sees the memory preview before file commit",
                AiChatThumbnailCoordinator.pendingBitmap(session2, message2Id))
            // Both cleanup and write share the global queue; cleanup is queued after the write.
            AiChatThumbnailCoordinator.enqueueOrphanCleanup(context)
            assertTrue("token publication reaches listeners", bound.await(10, TimeUnit.SECONDS))
            val publishedToken = requireNotNull(boundToken.get())
            val deadline = SystemClock.elapsedRealtime() + 10_000L
            while (pendingTemp.exists() && SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(20L)
            }
            assertFalse("queued cleanup ran after the write task", pendingTemp.exists())
            assertNotNull("cleanup keeps the just-committed referenced token",
                AiChatThumbnailStore.file(context, publishedToken))
            assertEquals(publishedToken,
                DatabaseHelper(context).use { helper ->
                    helper.getAiChatMessages(session2).single { it.id == message2Id }.localThumbnail
                })
            AiChatThumbnailCoordinator.releasePending(session2, message2Id, publishedToken)
            assertTrue(databaseHelper.deleteAiChatSession(session2))
            assertNull(AiChatThumbnailStore.file(context, publishedToken))

            val existingToken = requireNotNull(
                AiChatThumbnailStore.save(context, byteArrayOf(8, 8, 8))
            )
            val session3 = databaseHelper.addAiChatSession("既有图会话", 4_000L, 4_000L)
            val existingMessage = AiChatMessage(
                sessionId = session3, role = AiChatRole.USER, content = "已有图",
                createdAt = 4_100L, localThumbnail = existingToken
            )
            val existingId = databaseHelper.addAiChatMessage(existingMessage)
            AiChatThumbnailCoordinator.rememberPendingPreview(session3, existingId, preview)
            AiChatThumbnailCoordinator.cancelPendingForSession(session3)
            assertNull("cancelling unbound pending clears only pending preview",
                AiChatThumbnailCoordinator.pendingBitmap(session3, existingId))
            assertNotNull("cancelling pending never deletes an existing image",
                AiChatThumbnailStore.file(context, existingToken))
            assertEquals(existingToken,
                databaseHelper.getAiChatMessages(session3).single { it.id == existingId }.localThumbnail)
            assertTrue(databaseHelper.deleteAiChatSession(session3))
            assertNull(AiChatThumbnailStore.file(context, existingToken))
        } finally {
            AiChatThumbnailCoordinator.removeListener(listener)
            AiChatThumbnailCoordinator.releasePending(session2, message2Id, null)
            AiChatThumbnailCoordinator.cancelPendingForSession(session2)
            AiChatThumbnailCoordinator.cancelPendingForSession(
                databaseHelper.getAiChatSessions().firstOrNull { it.title == "既有图会话" }?.id ?: -1L
            )
            imageFile.delete()
            AiChatThumbnailStore.directory(context).deleteRecursively()
        }
    }

    @Test
    fun autoArchiveUsesLastRealMessageSkipsEmptyGreetingAndProtectedAndHonorsRestoreGrace() {
        val day = AiChatArchivePolicy.DAY_MILLIS
        val now = 1_000L * day
        fun realSession(title: String, messageAt: Long): Long {
            val id = databaseHelper.addAiChatSession(title, createdAt = messageAt - 10L)
            databaseHelper.addAiChatMessage(AiChatMessage(
                sessionId = id, role = AiChatRole.USER, content = "$title 问题", createdAt = messageAt - 5L
            ))
            databaseHelper.addAiChatMessage(AiChatMessage(
                sessionId = id, role = AiChatRole.ASSISTANT, content = "$title 回答", createdAt = messageAt
            ))
            return id
        }
        val oldReal = realSession("旧真实", now - 30L * day)
        val renamedOld = realSession("旧改名", now - 40L * day)
        assertTrue(databaseHelper.updateAiChatSessionTitle(renamedOld, "新名字") > 0)
        val recent = realSession("较新", now - 29L * day)
        val empty = databaseHelper.addAiChatSession("空会话", createdAt = now - 50L * day)
        val greetingOnly = databaseHelper.addAiChatSession("仅欢迎", createdAt = now - 50L * day)
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = greetingOnly,
            role = AiChatRole.ASSISTANT,
            content = AgentLegacyGreeting.contents.first(),
            createdAt = now - 50L * day
        ))
        val greetingThenReal = databaseHelper.addAiChatSession("欢迎后真实", createdAt = now - 50L * day)
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = greetingThenReal,
            role = AiChatRole.ASSISTANT,
            content = AgentLegacyGreeting.contents.first(),
            createdAt = now - 50L * day
        ))
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = greetingThenReal,
            role = AiChatRole.USER,
            content = "旧问题",
            createdAt = now - 31L * day
        ))
        val protectedOld = realSession("受保护", now - 60L * day)
        val oldRealUpdatedAt = requireNotNull(databaseHelper.getAiChatSessionById(oldReal)).updatedAt
        val oldRealMessages = databaseHelper.getAiChatMessages(oldReal).map { it.content to it.createdAt }

        val archived = databaseHelper.archiveEligibleAiChatSessions(now, 30, setOf(protectedOld))

        assertEquals(3, archived)
        assertEquals(listOf(oldReal, renamedOld, greetingThenReal).toSet(),
            databaseHelper.getAiChatSessions(archived = true).map { it.id }.toSet())
        assertEquals(setOf(recent, empty, greetingOnly, protectedOld),
            databaseHelper.getAiChatSessions().map { it.id }.toSet())
        assertFalse(databaseHelper.getAiChatSessionById(recent)!!.isArchived)
        assertFalse(databaseHelper.getAiChatSessionById(empty)!!.isArchived)
        assertFalse(databaseHelper.getAiChatSessionById(greetingOnly)!!.isArchived)
        assertFalse(databaseHelper.getAiChatSessionById(protectedOld)!!.isArchived)
        val archivedOld = requireNotNull(databaseHelper.getAiChatSessionById(oldReal))
        assertTrue(archivedOld.isArchived)
        assertEquals(oldRealUpdatedAt, archivedOld.updatedAt)
        assertEquals(oldRealMessages, databaseHelper.getAiChatMessages(oldReal).map { it.content to it.createdAt })

        // Restore records a separate grace start; no immediate re-archive and no message-time rewrite.
        val restoredAt = now
        assertTrue(databaseHelper.unarchiveAiChatSession(oldReal, restoredAt))
        val restored = requireNotNull(databaseHelper.getAiChatSessionById(oldReal))
        assertFalse(restored.isArchived)
        assertEquals(restoredAt, restored.restoredAt)
        assertEquals(oldRealUpdatedAt, restored.updatedAt)
        databaseHelper.archiveEligibleAiChatSessions(restoredAt + 29L * day, 30, emptySet())
        assertFalse(databaseHelper.getAiChatSessionById(oldReal)!!.isArchived)

        // A real message after restore renews the timer from that message's time.
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = oldReal, role = AiChatRole.USER, content = "恢复后再问",
            createdAt = restoredAt + 10L * day
        ))
        databaseHelper.archiveEligibleAiChatSessions(restoredAt + 31L * day, 30, emptySet())
        assertFalse(databaseHelper.getAiChatSessionById(oldReal)!!.isArchived)
        databaseHelper.archiveEligibleAiChatSessions(restoredAt + 41L * day, 30, emptySet())
        assertTrue(databaseHelper.getAiChatSessionById(oldReal)!!.isArchived)
    }

    @Test
    fun upgradeFrom46AddsArchiveColumnsAndKeepsExistingSessions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sessionId = databaseHelper.addAiChatSession("旧结构会话", createdAt = 1_000L)
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = sessionId, role = AiChatRole.USER, content = "留在原地", createdAt = 1_100L
        ))
        databaseHelper.close()
        SQLiteDatabase.openDatabase(
            context.getDatabasePath("CardTally.db").path, null, SQLiteDatabase.OPEN_READWRITE
        ).use { legacy ->
            legacy.execSQL("ALTER TABLE ai_chat_sessions RENAME TO ai_chat_sessions_v47")
            legacy.execSQL(
                "CREATE TABLE ai_chat_sessions (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, " +
                    "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, ledger_id INTEGER)"
            )
            legacy.execSQL(
                "INSERT INTO ai_chat_sessions (id, title, created_at, updated_at, ledger_id) " +
                    "SELECT id, title, created_at, updated_at, ledger_id FROM ai_chat_sessions_v47"
            )
            legacy.execSQL("DROP TABLE ai_chat_sessions_v47")
            listOf(
                "ledger_asset_override",
                "asset_ledger_allow",
                "asset_ledger_policy",
                "ledger_asset_allow",
                "ledger_asset_policy"
            ).forEach { table -> legacy.execSQL("DROP TABLE IF EXISTS $table") }
            legacy.version = 46
            DatabaseHelper(context).use { migrationHelper ->
                migrationHelper.upgradeSyntheticDatabasePreservingDataForVerification(legacy, 46)
            }
            // SQLiteOpenHelper normally advances the version after onUpgrade succeeds.
            legacy.version = 52
        }

        databaseHelper = DatabaseHelper(context)
        val upgraded = requireNotNull(databaseHelper.getAiChatSessionById(sessionId))
        assertEquals("旧结构会话", upgraded.title)
        assertFalse(upgraded.isArchived)
        assertEquals(0L, upgraded.archivedAt)
        assertEquals(0L, upgraded.restoredAt)
        assertEquals(listOf("留在原地"),
            databaseHelper.getAiChatMessages(sessionId).map { message -> message.content })
        databaseHelper.writableDatabase.rawQuery(
            "PRAGMA table_info(ai_chat_sessions)", null
        ).use { cursor ->
            val names = buildSet {
                while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
            }
            assertTrue(names.containsAll(setOf("archived_at", "restored_at")))
        }
    }

    @Test
    fun manualArchiveUnarchiveAndDeleteAreLedgerScopedAndKeepFinancialDataAndAudit() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val currentLedger = requireNotNull(databaseHelper.getCurrentLedger()).id
        val otherLedger = databaseHelper.addLedger("隔离账本")
        val currentSession = databaseHelper.addAiChatSession("当前会话", createdAt = 1_000L)
        databaseHelper.addAiChatMessage(AiChatMessage(
            sessionId = currentSession, role = AiChatRole.USER, content = "保留消息", createdAt = 1_000L
        ))
        val otherSession = DatabaseHelper(context, otherLedger).use { other ->
            val id = other.addAiChatSession("其他账本会话", createdAt = 1_000L)
            other.addAiChatMessage(AiChatMessage(
                sessionId = id, role = AiChatRole.USER, content = "其他消息", createdAt = 1_000L
            ))
            id
        }
        databaseHelper.addAsset(Asset(name = "钱包", amount = 100.0))
        databaseHelper.addRecord(Record(date = "2026-12-01", amount = 12.0, category = "餐饮", type = 0))
        val audit = AiRecordAuditStore(databaseHelper.writableDatabase)
        audit.propose("archive-scope-audit", currentSession, currentLedger, "provider", "model",
            "create_record", null, "fingerprint")

        assertTrue(databaseHelper.archiveAiChatSession(currentSession, 100L))
        assertTrue(databaseHelper.getAiChatSessionById(currentSession)!!.isArchived)
        assertFalse(DatabaseHelper(context, otherLedger).use { it.archiveAiChatSession(currentSession, 100L) })
        assertFalse(DatabaseHelper(context, otherLedger).use { it.unarchiveAiChatSession(currentSession, 200L) })
        assertTrue(databaseHelper.unarchiveAiChatSession(currentSession, 200L))
        assertFalse(databaseHelper.getAiChatSessionById(currentSession)!!.isArchived)
        assertEquals(200L, databaseHelper.getAiChatSessionById(currentSession)!!.restoredAt)

        assertTrue(DatabaseHelper(context, otherLedger).use { it.archiveAiChatSession(otherSession, 300L) })
        assertNull(databaseHelper.getAiChatSessionById(otherSession))
        assertTrue(databaseHelper.getAiChatSessions(archived = true).isEmpty())
        assertEquals(listOf(otherSession),
            DatabaseHelper(context, otherLedger).use { it.getAiChatSessions(archived = true).map { session -> session.id } })

        assertFalse(databaseHelper.deleteAiChatSession(otherSession))
        assertTrue(databaseHelper.deleteAiChatSession(currentSession))
        assertNull(databaseHelper.getAiChatSessionById(currentSession))
        assertTrue(databaseHelper.getAiChatMessages(currentSession).isEmpty())
        assertEquals(1, databaseHelper.getAllRecords().size)
        assertEquals(1, databaseHelper.getAllAssets().size)
        assertEquals("proposed", audit.state("archive-scope-audit"))
        DatabaseHelper(context, otherLedger).use { other ->
            assertNotNull(other.getAiChatSessionById(otherSession))
            assertEquals(listOf("其他消息"),
                other.getAiChatMessages(otherSession).map { message -> message.content })
        }
    }
}
