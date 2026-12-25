package com.example.cardtally.model

enum class AiChatRole(val apiValue: String) {
    USER("user"),
    ASSISTANT("assistant")
}

/** Local presentation notices stored only in the local chat supplement. */
enum class AiLocalNotice(val wire: String) {
    FOLLOWUP_FAILED("followup_failed"),
    ANALYSIS_INCOMPLETE("analysis_incomplete"),
    WRITE_ALREADY_COMPLETED("write_already_completed");

    companion object {
        fun fromWire(value: String?): AiLocalNotice? = entries.firstOrNull { it.wire == value }
    }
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
    val analysis: AiChatAnalysis? = null,
    /** Local-only structured results for AI financial tools; never sent as context. */
    val toolCards: List<AiToolCard> = emptyList(),
    /** Length of the local receipt prefix kept in [content] for context but hidden behind cards. */
    val transcriptPrefixLength: Int? = null,
    /** Local native notice rendered outside model text; persisted in the local supplement only. */
    val localNotice: AiLocalNotice? = null,
    /** Transient streaming status shown while cards arrive; never persisted. */
    val localStatus: String? = null,
    /** Local interactive clarification suggestion; persisted in the local supplement only. */
    val clarification: AiClarificationCard? = null,
    /** Local-only flag keeping clarification-turn intermediate cards behind one process toggle. */
    val foldProcessCards: Boolean = false,
    /** Local-only flag for explicit analysis/detail/composite requests or user-initiated continuations. */
    val explicitReplyRequest: Boolean = false,
    /** Opaque local-only thumbnail token for a user-sent single image; never sent or backed up. */
    val localThumbnail: String? = null
) {
    /** Keep the existing transcript for session context; the chat renders the answer first. */
    val visibleContent: String
        get() {
            val prefixLength = analysis?.receiptLength ?: transcriptPrefixLength ?: return content
            if (prefixLength < 0 || prefixLength > content.length) return content
            if (prefixLength == content.length) return ""
            if (content.length >= prefixLength + 2 && content.startsWith("\n\n", prefixLength)) {
                return content.substring(prefixLength + 2)
            }
            return content
        }
}

/** Native query presentation. The receipt itself is the prefix of the saved transcript. */
data class AiChatAnalysis(
    val receiptLength: Int,
    val scope: String,
    val partial: Boolean,
    /** Concise actual effective date/filter scope when partial; null for legacy sessions. */
    val partialScope: String? = null
)
