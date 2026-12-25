package com.example.cardtally.model

data class AiChatSession(
    val id: Long,
    val title: String,
    val createdAt: Long,
    /** Effective last real sent/received message time; 0 when the session has no real messages. */
    val updatedAt: Long,
    val ledgerId: Long? = null
)
