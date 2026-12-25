package com.example.cardtally.util

/**
 * In-memory protection for sessions the user is looking at, typing in or waiting on.
 * Background auto-archive skips these until the page/draft/request no longer needs them.
 */
object AiChatArchiveGuard {
    private var visibleSessionId = 0L
    private var draftSessionId = 0L
    private var inFlightSessionId = 0L

    @Synchronized fun setVisibleSession(sessionId: Long) {
        visibleSessionId = sessionId.takeIf { it > 0L } ?: 0L
    }

    @Synchronized fun setDraftSession(sessionId: Long) {
        draftSessionId = sessionId.takeIf { it > 0L } ?: 0L
    }

    @Synchronized fun setInFlightSession(sessionId: Long) {
        inFlightSessionId = sessionId.takeIf { it > 0L } ?: 0L
    }

    @Synchronized fun protectedSessionIds(): Set<Long> = buildSet {
        listOf(visibleSessionId, draftSessionId, inFlightSessionId)
            .filterTo(this) { it > 0L }
    }

    @Synchronized fun clearAll() {
        visibleSessionId = 0L
        draftSessionId = 0L
        inFlightSessionId = 0L
    }

    internal fun resetForTest() = clearAll()
}
