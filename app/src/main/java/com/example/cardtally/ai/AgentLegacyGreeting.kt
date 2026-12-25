package com.example.cardtally.ai

import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole

/**
 * Older app versions persisted an automatic opening welcome as the first assistant message.
 * Keep those rows in SQLite, but never show or treat them as real conversation content.
 */
object AgentLegacyGreeting {
    val contents: Set<String> = setOf(
        "你好！有什么我可以帮助你的吗？",
        "你好，我已接入 MiniMax 文本对话。你可以先问我预算思路、消费复盘，或让我们一起梳理一段财务想法。",
        "你好，我是小猫记帐的 AI 助手。可以和我聊聊消费、预算和财务安排。开启账单操作后，可请求查询、新增、修改或删除当前账本的账单；新增、修改和删除需你核对并确认后执行。",
        "你好，我是卡片记账的 AI 助手。可以和我聊聊消费、预算和财务安排。开启账单操作后，可请求查询、新增、修改或删除当前账本的账单；新增、修改和删除需你核对并确认后执行。",
        "Hello. How can I help you today?",
        "Hello. MiniMax text chat is ready here. Ask for budget thinking, spending reflections, or help structuring a financial thought.",
        "Hello, I am the AI assistant in 小猫记帐. We can discuss spending, budgets and financial plans. With bill operations enabled, you can request searches, additions, edits or deletions in the current ledger. Additions, edits and deletions run only after you review and confirm.",
        "Hello, I am the AI assistant in 卡片记账. We can discuss spending, budgets and financial plans. With bill operations enabled, you can request searches, additions, edits or deletions in the current ledger. Additions, edits and deletions run only after you review and confirm."
    )

    fun isPlaceholder(message: AiChatMessage): Boolean =
        message.role == AiChatRole.ASSISTANT &&
            !message.isError &&
            !message.isLocalOnly &&
            message.reasoning.isNullOrBlank() &&
            message.analysis == null &&
            message.toolCards.isEmpty() &&
            message.clarification == null &&
            message.content in contents

    fun withoutLeadingPlaceholder(messages: List<AiChatMessage>): List<AiChatMessage> {
        val first = messages.firstOrNull() ?: return messages
        return if (isPlaceholder(first)) messages.drop(1) else messages
    }
}
