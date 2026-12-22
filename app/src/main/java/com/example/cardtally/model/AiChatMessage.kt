package com.example.cardtally.model

enum class AiChatRole(val apiValue: String) {
    USER("user"),
    ASSISTANT("assistant")
}

data class AiChatMessage(
    val id: Long = 0L,
    val sessionId: Long = 0L,
    val role: AiChatRole,
    val content: String,
    /** Model reasoning/thinking text for assistant replies; null when none was returned. */
    val reasoning: String? = null,
    val isError: Boolean = false,
    val createdAt: Long = 0L,
    /** Legacy financial-turn marker; session-scoped context explicitly permits text reuse. */
    val isLocalOnly: Boolean = false,
    val analysis: AiChatAnalysis? = null
) {
    /** Keep the existing transcript for session context; the chat renders the answer first. */
    val visibleContent: String
        get() = analysis?.let { content.substring(it.receiptLength + 2) } ?: content
}

/** Native query presentation. The receipt itself is the prefix of the saved transcript. */
data class AiChatAnalysis(
    val receiptLength: Int,
    val scope: String,
    val partial: Boolean,
    /** Concise actual effective date/filter scope when partial; null for legacy sessions. */
    val partialScope: String? = null
)
