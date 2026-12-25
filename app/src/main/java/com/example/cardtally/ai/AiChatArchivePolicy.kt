package com.example.cardtally.ai

/** Local-only rules for archiving quiet AI chat sessions. */
object AiChatArchivePolicy {
    const val DEFAULT_DAYS = 30
    const val MIN_DAYS = 1
    const val MAX_DAYS = 3650
    const val DAY_MILLIS = 24L * 60L * 60L * 1000L

    fun isValidDays(days: Int): Boolean = days in MIN_DAYS..MAX_DAYS

    fun normalizeDays(days: Int): Int = if (isValidDays(days)) days else DEFAULT_DAYS

    fun cutoffMillis(nowMillis: Long, days: Int): Long {
        require(isValidDays(days))
        return nowMillis - days.toLong() * DAY_MILLIS
    }

    /** Restoring records a separate grace start without rewriting message timestamps. */
    fun effectiveActivityMillis(lastRealMessageAt: Long, restoredAt: Long): Long =
        maxOf(lastRealMessageAt, restoredAt.coerceAtLeast(0L))

    fun isEligible(
        lastRealMessageAt: Long?,
        restoredAt: Long,
        nowMillis: Long,
        days: Int
    ): Boolean {
        if (!isValidDays(days) || lastRealMessageAt == null) return false
        return effectiveActivityMillis(lastRealMessageAt, restoredAt) <= cutoffMillis(nowMillis, days)
    }
}

data class AiChatAutoArchiveSettings(
    val enabled: Boolean = true,
    val days: Int = AiChatArchivePolicy.DEFAULT_DAYS
)
