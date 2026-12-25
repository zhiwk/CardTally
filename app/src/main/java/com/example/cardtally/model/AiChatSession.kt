package com.example.cardtally.model

data class AiChatSession(
    val id: Long,
    val title: String,
    val createdAt: Long,
    /** Effective last real sent/received message time; 0 when the session has no real messages. */
    val updatedAt: Long,
    val ledgerId: Long? = null,
    /** 0 when active; archive time otherwise. Never changes message timestamps. */
    val archivedAt: Long = 0L,
    /** Separate grace start written by restore/unarchive; never changes message timestamps. */
    val restoredAt: Long = 0L
) {
    val isArchived: Boolean get() = archivedAt > 0L
}
