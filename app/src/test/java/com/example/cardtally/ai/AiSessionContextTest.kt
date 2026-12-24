package com.example.cardtally.ai

import com.example.cardtally.model.AiChatAnalysis
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.model.AiClarificationCard
import com.example.cardtally.model.AiLocalNotice
import com.example.cardtally.model.AiRecordSnapshot
import com.example.cardtally.model.AiToolCard
import com.example.cardtally.model.AiToolCardType
import com.example.cardtally.model.AiToolStatus
import org.junit.Assert.*
import org.junit.Test

class AiSessionContextTest {
    private fun user(text: String, session: Long = 1) =
        AiChatMessage(sessionId = session, role = AiChatRole.USER, content = text)

    @Test fun restoredFinancialHistoryIsTextOnlyAndSessionScoped() {
        val history = listOf(user("记午餐"),
            AiChatMessage(sessionId = 1, role = AiChatRole.ASSISTANT, content = "已记录",
                reasoning = "不应外发", isLocalOnly = true),
            user("其他会话", 2), user("错误").copy(isError = true),
            AiChatMessage(role = AiChatRole.ASSISTANT, content = "未完成"))
        val restored = AiSessionContext.history(history, 1)
        assertEquals(listOf("记午餐", "已记录"), restored.map { it.content })
        assertTrue(restored.all { it.reasoning == null && !it.isLocalOnly && it.sessionId == 1L })
        assertEquals(restored, AiSessionContext.history(history, 1)) // Re-entry/API changes have no separate cache.
    }

    @Test fun analysisScopeAndIncompleteRepliesStayOutOfModelContext() {
        val receipt = "本机查询回执"
        val completed = AiChatMessage(
            sessionId = 1, role = AiChatRole.ASSISTANT, content = "$receipt\n\n建议",
            isLocalOnly = true, analysis = AiChatAnalysis(receipt.length, "本机范围", partial = true)
        )
        val history = AiSessionContext.history(listOf(user("复盘消费"), completed, user("继续"),
            completed.copy(content = "$receipt\n\n分析未完成", isError = true)), 1)
        assertEquals(listOf("复盘消费", "$receipt\n\n建议", "继续"), history.map { it.content })
        assertTrue(history.all { it.analysis == null })
    }

    @Test fun characterBudgetKeepsRecentMessagesWithoutCuttingText() {
        val restored = AiSessionContext.history(listOf(user("早期消息"), user("最近")), 1, 2)
        assertEquals(listOf("最近"), restored.map { it.content })
        assertTrue(AiSessionContext.history(listOf(user("太长")), 1, 1).isEmpty())
    }

    @Test fun countLimitNeverLeaksOtherSessions() {
        val restored = AiSessionContext.history((1..100).map { user("$it") } + user("其他", 2), 1)
        assertEquals(AiSessionContext.MAX_MESSAGES, restored.size)
        assertEquals("100", restored.last().content)
    }

    @Test fun toolCardSnapshotsAndNotesStayOutOfModelContext() {
        val receipt = "已完成：新增账单"
        val snapshot = AiRecordSnapshot(
            recordId = 1, ledgerId = 1, ledgerName = "日常", amount = "12.50",
            date = "2026-12-02", categoryPath = "餐饮", description = "私密备注", anchor = "a"
        )
        val card = AiToolCard(AiToolCardType.RECORD_CREATE, AiToolStatus.SUCCESS, after = snapshot)
        val message = AiChatMessage(
            sessionId = 1, role = AiChatRole.ASSISTANT, content = "$receipt\n\n答复",
            isLocalOnly = true, toolCards = listOf(card), transcriptPrefixLength = receipt.length,
            localNotice = AiLocalNotice.FOLLOWUP_FAILED, localStatus = "正在分析…",
            clarification = AiClarificationCard(
                id = "c", ledgerId = 1, sessionId = 1, createdAtMillis = 1,
                type = 0, date = "2026-12-24", amountHint = "6.00"
            ),
            foldProcessCards = true, explicitReplyRequest = true
        )
        val restored = AiSessionContext.history(listOf(user("记一笔"), message), 1)
        assertEquals(listOf("记一笔", "$receipt\n\n答复"), restored.map { it.content })
        assertTrue(restored.all {
            it.toolCards.isEmpty() && it.transcriptPrefixLength == null && it.analysis == null &&
                it.localNotice == null && it.localStatus == null && it.clarification == null &&
                !it.foldProcessCards && !it.explicitReplyRequest && !it.isLocalOnly
        })
        assertFalse(restored.joinToString("|") { it.content }.contains("私密备注"))
    }
}
