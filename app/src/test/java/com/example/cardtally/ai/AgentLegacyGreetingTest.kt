package com.example.cardtally.ai

import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.model.AiToolCard
import com.example.cardtally.model.AiToolCardType
import com.example.cardtally.model.AiToolStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLegacyGreetingTest {
    @Test fun allHistoricalAutoGreetingsAreRecognizedAndStripOnlyLeadingPlaceholder() {
        assertTrue(AgentLegacyGreeting.contents.size >= 8)
        for (content in AgentLegacyGreeting.contents) {
            val greeting = AiChatMessage(
                sessionId = 1L,
                role = AiChatRole.ASSISTANT,
                content = content,
                createdAt = 100L
            )
            assertTrue(content, AgentLegacyGreeting.isPlaceholder(greeting))
            val real = AiChatMessage(
                sessionId = 1L,
                role = AiChatRole.USER,
                content = "真实问题",
                createdAt = 200L
            )
            assertEquals(listOf(real), AgentLegacyGreeting.withoutLeadingPlaceholder(listOf(greeting, real)))
            assertEquals(emptyList<AiChatMessage>(),
                AgentLegacyGreeting.withoutLeadingPlaceholder(listOf(greeting)))
        }
    }

    @Test fun greetingLikeRealMessagesAndMetadataCarriersAreNotHidden() {
        val real = AiChatMessage(
            sessionId = 1L,
            role = AiChatRole.ASSISTANT,
            content = "你好！有什么我可以帮助你的吗？",
            reasoning = "模型真实回复",
            createdAt = 100L
        )
        val error = real.copy(reasoning = null, isError = true)
        val localOnly = real.copy(reasoning = null, isLocalOnly = true)
        val cards = real.copy(
            reasoning = null,
            toolCards = listOf(AiToolCard(AiToolCardType.QUERY, AiToolStatus.SUCCESS))
        )
        val different = real.copy(reasoning = null, content = "你好！有什么我可以帮助你的吗？ ")
        assertFalse(AgentLegacyGreeting.isPlaceholder(real))
        assertFalse(AgentLegacyGreeting.isPlaceholder(error))
        assertFalse(AgentLegacyGreeting.isPlaceholder(localOnly))
        assertFalse(AgentLegacyGreeting.isPlaceholder(cards))
        assertFalse(AgentLegacyGreeting.isPlaceholder(different))
        val messages = listOf(real, different)
        assertEquals(messages, AgentLegacyGreeting.withoutLeadingPlaceholder(messages))
        val user = AiChatMessage(
            sessionId = 1L, role = AiChatRole.USER, content = "继续", createdAt = 200L
        )
        val laterSameText = AiChatMessage(
            sessionId = 1L,
            role = AiChatRole.ASSISTANT,
            content = "你好！有什么我可以帮助你的吗？",
            createdAt = 300L
        )
        assertEquals(listOf(user, laterSameText),
            AgentLegacyGreeting.withoutLeadingPlaceholder(listOf(user, laterSameText)))
    }

    @Test fun legacyGreetingNeverEntersModelHistory() {
        val greeting = AiChatMessage(
            sessionId = 1L,
            role = AiChatRole.ASSISTANT,
            content = "你好，我是卡片记账的 AI 助手。可以和我聊聊消费、预算和财务安排。开启账单操作后，可请求查询、新增、修改或删除当前账本的账单；新增、修改和删除需你核对并确认后执行。",
            createdAt = 100L
        )
        val user = AiChatMessage(
            sessionId = 1L,
            role = AiChatRole.USER,
            content = "真实问题",
            createdAt = 200L
        )
        val answer = AiChatMessage(
            sessionId = 1L,
            role = AiChatRole.ASSISTANT,
            content = "真实回答",
            createdAt = 300L
        )
        assertEquals(emptyList<AiChatMessage>(), AiSessionContext.history(listOf(greeting), 1L))
        assertEquals(listOf("真实问题", "真实回答"),
            AiSessionContext.history(listOf(greeting, user, answer), 1L).map { it.content })
    }
}
