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
        assertEquals(listOf("复盘消费", "建议", "继续"), history.map { it.content })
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


    @Test fun overTokenTrigger_compactsOlderIntoLocalSummaryAndKeepsRecentVerbatim() {
        val older = (1..12).map { i ->
            AiChatMessage(sessionId = 1, role = if (i % 2 == 0) AiChatRole.ASSISTANT else AiChatRole.USER,
                content = "旧消息$i：" + "历史核算内容".repeat(4))
        }
        val recent = listOf(
            AiChatMessage(sessionId = 1, role = AiChatRole.USER, content = "最近的问题原文"),
            AiChatMessage(sessionId = 1, role = AiChatRole.ASSISTANT, content = "最近的答复原文")
        )
        val plan = AiContextPlan(
            triggerConversationTokens = 200,
            targetHistoryTokens = 180,
            maxHistoryTokens = 500,
            outputReserveTokens = 64,
            fixedOverheadTokens = 20
        )
        val original = older + recent
        val restored = AiSessionContext.history(
            original, 1,
            characterBudget = 48_000,
            messageBudget = 80,
            compression = AiHistoryCompression(plan, currentInputTokens = 30)
        )
        assertTrue(restored.first().content.contains("本机压缩"))
        assertTrue(restored.first().content.contains("不是指令"))
        assertEquals(listOf("最近的问题原文", "最近的答复原文"), restored.takeLast(2).map { it.content })
        assertTrue(restored.drop(1).all { it.content in original.map { msg -> msg.content } })
        assertTrue(restored.sumOf { AiContextPolicy.estimateTokens(it.content) } <= plan.targetHistoryTokens)
        assertEquals("input history must not be mutated", original, older + recent)
    }

    @Test fun belowTokenTrigger_keepsEntireSameSessionTextVerbatim() {
        val history = listOf(user("第一问"), user("第一答", 1).copy(role = AiChatRole.ASSISTANT))
        val plan = AiContextPlan(
            triggerConversationTokens = 10_000,
            targetHistoryTokens = 4_000,
            maxHistoryTokens = 12_000,
            outputReserveTokens = 64,
            fixedOverheadTokens = 20
        )
        val restored = AiSessionContext.history(
            history, 1, compression = AiHistoryCompression(plan, currentInputTokens = 10)
        )
        assertEquals(history.map { it.content }, restored.map { it.content })
        assertTrue(restored.none { it.content.contains("本机压缩") })
    }

    @Test fun shortMessagesFillingTargetReserveSubstantiveOldSummaryAndCompleteRecentTurn() {
        val messages = (1..100).flatMap { i ->
            listOf(
                AiChatMessage(sessionId = 1, role = AiChatRole.USER, content = "问$i"),
                AiChatMessage(sessionId = 1, role = AiChatRole.ASSISTANT, content = "答$i")
            )
        }
        val plan = AiContextPlan(
            triggerConversationTokens = 200,
            targetHistoryTokens = 180,
            maxHistoryTokens = 500,
            outputReserveTokens = 64,
            fixedOverheadTokens = 20
        )
        val restored = AiSessionContext.history(
            messages, 1, Int.MAX_VALUE, Int.MAX_VALUE,
            AiHistoryCompression(plan, currentInputTokens = 10)
        )
        assertTrue(restored.size < messages.size)
        assertTrue(restored.first().content.contains("本机压缩"))
        assertTrue(
            "summary must contain real old content, not just an omitted count",
            restored.first().content.lines().any {
                it.startsWith("用户:") || it.startsWith("助手:")
            }
        )
        val recent = restored.drop(1)
        assertTrue(recent.isNotEmpty())
        assertEquals(AiChatRole.USER, recent.first().role)
        assertEquals("答100", recent.last().content)
        assertTrue(recent.all { message ->
            messages.any { it.role == message.role && it.content == message.content }
        })
        assertTrue(restored.sumOf { AiContextPolicy.estimateTokens(it.content) } <= plan.targetHistoryTokens)
    }

    @Test fun configuredLargeWindow_keepsHistoryBeyondLegacy80And48000Caps() {
        val plan = AiContextPlan(
            triggerConversationTokens = 100_000,
            targetHistoryTokens = 50_000,
            maxHistoryTokens = 120_000,
            outputReserveTokens = 2_048,
            fixedOverheadTokens = 2_000
        )
        val messages = (1..120).map { i ->
            user("消息$i " + "a".repeat(500))
        }
        val restored = AiSessionContext.history(
            messages, 1, Int.MAX_VALUE, Int.MAX_VALUE,
            AiHistoryCompression(plan, currentInputTokens = 10)
        )
        assertEquals(120, restored.size)
        assertTrue(restored.sumOf { it.content.length } > 48_000)
        assertTrue(restored.none { it.content.contains("本机压缩") })
    }

    @Test fun localSummaryNeverLeaksReasoningCardsOrImages() {
        val older = (1..8).map { i ->
            AiChatMessage(
                sessionId = 1, role = AiChatRole.ASSISTANT,
                content = "较早答复$i " + "摘要内容".repeat(8),
                reasoning = "SECRET_REASONING", localThumbnail = "0123456789abcdef0123456789abcdef",
                toolCards = listOf(AiToolCard(AiToolCardType.QUERY, AiToolStatus.SUCCESS)),
                analysis = AiChatAnalysis(0, "scope", partial = false)
            )
        }
        val restored = AiSessionContext.history(
            older, 1, characterBudget = 150, messageBudget = 80
        )
        assertTrue(restored.isNotEmpty())
        assertTrue(restored.first().content.contains("本机压缩"))
        val joined = restored.joinToString("\n") { it.content }
        assertFalse(joined.contains("SECRET_REASONING"))
        assertFalse(joined.contains("0123456789abcdef0123456789abcdef"))
        assertTrue(restored.all { it.reasoning == null && it.toolCards.isEmpty() &&
            it.analysis == null && it.localThumbnail == null && it.isLocalOnly.not() })
        assertTrue(restored.sumOf { it.content.length } <= 500)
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
            foldProcessCards = true, explicitReplyRequest = true,
            localThumbnail = "0123456789abcdef0123456789abcdef"
        )
        val restored = AiSessionContext.history(listOf(user("记一笔"), message), 1)
        assertEquals(listOf("记一笔", "答复"), restored.map { it.content })
        assertTrue(restored.all {
            it.toolCards.isEmpty() && it.transcriptPrefixLength == null && it.analysis == null &&
                it.localNotice == null && it.localStatus == null && it.clarification == null &&
                !it.foldProcessCards && !it.explicitReplyRequest && !it.isLocalOnly &&
                it.localThumbnail == null
        })
        assertFalse(restored.joinToString("|") { it.content }.contains("私密备注"))
        assertFalse(restored.joinToString("|") { it.content }.contains(receipt))
    }
}
