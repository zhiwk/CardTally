package com.example.cardtally.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiChatArchivePolicyTest {
    @Test
    fun defaultsAndRangeRejectInvalidDaysAndNormalizeStoredValues() {
        assertEquals(30, AiChatArchivePolicy.DEFAULT_DAYS)
        assertEquals(1, AiChatArchivePolicy.MIN_DAYS)
        assertEquals(3650, AiChatArchivePolicy.MAX_DAYS)
        assertTrue(AiChatArchivePolicy.isValidDays(1))
        assertTrue(AiChatArchivePolicy.isValidDays(3650))
        assertFalse(AiChatArchivePolicy.isValidDays(0))
        assertFalse(AiChatArchivePolicy.isValidDays(-1))
        assertFalse(AiChatArchivePolicy.isValidDays(3651))
        assertEquals(30, AiChatArchivePolicy.normalizeDays(0))
        assertEquals(30, AiChatArchivePolicy.normalizeDays(9999))
        assertEquals(45, AiChatArchivePolicy.normalizeDays(45))
    }

    @Test
    fun eligibilityUsesLastRealMessageTimeAndSkipsEmptySessions() {
        val now = 2_000_000_000_000L
        val day = AiChatArchivePolicy.DAY_MILLIS
        assertFalse(AiChatArchivePolicy.isEligible(null, 0L, now, 30))
        assertFalse(AiChatArchivePolicy.isEligible(now - 29 * day, 0L, now, 30))
        assertTrue(AiChatArchivePolicy.isEligible(now - 30 * day, 0L, now, 30))
        assertTrue(AiChatArchivePolicy.isEligible(now - 31 * day, 0L, now, 30))
        assertFalse(AiChatArchivePolicy.isEligible(now - 31 * day, 0L, now, 0))
    }

    @Test
    fun restoreGraceStartsSeparatelyAndNewMessageRenewsTimer() {
        val now = 2_000_000_000_000L
        val day = AiChatArchivePolicy.DAY_MILLIS
        val oldMessage = now - 60 * day
        assertEquals(now, AiChatArchivePolicy.effectiveActivityMillis(oldMessage, now))
        assertFalse(AiChatArchivePolicy.isEligible(oldMessage, now, now, 30))
        assertFalse(AiChatArchivePolicy.isEligible(oldMessage, now, now + 29 * day, 30))
        assertTrue(AiChatArchivePolicy.isEligible(oldMessage, now, now + 30 * day, 30))

        val newMessage = now + 10 * day
        assertFalse(AiChatArchivePolicy.isEligible(newMessage, now, now + 30 * day, 30))
        assertFalse(AiChatArchivePolicy.isEligible(newMessage, now, now + 39 * day, 30))
        assertTrue(AiChatArchivePolicy.isEligible(newMessage, now, now + 40 * day, 30))
    }
}
