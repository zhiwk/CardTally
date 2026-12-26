package com.example.cardtally.model

/** Read-only drawer projection of a session and its latest real message. */
data class AiChatSessionPreview(
    val session: AiChatSession,
    val lastMessage: AiChatMessage?
)
