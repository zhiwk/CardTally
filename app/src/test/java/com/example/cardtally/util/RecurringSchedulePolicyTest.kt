package com.example.cardtally.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class RecurringSchedulePolicyTest {
    @Test
    fun pendingFailureOnly_usesBoundedPositiveRetryInsteadOfZeroDelayLoop() {
        val delay = RecurringRecordScheduler.nextRecurringRunDelayMillis(
            healthyDueDelayMillis = null,
            hasPendingFailures = true
        )
        assertEquals(RecurringRecordScheduler.FAILURE_RETRY_DELAY_MS, delay)
        assertTrue(delay > 0L)
    }

    @Test
    fun healthyTaskDueSoonerIsNeverDelayedByFailureRetry() {
        val fiveMinutes = TimeUnit.MINUTES.toMillis(5)
        val twoHours = TimeUnit.HOURS.toMillis(2)
        assertEquals(
            fiveMinutes,
            RecurringRecordScheduler.nextRecurringRunDelayMillis(fiveMinutes, hasPendingFailures = true)
        )
        assertEquals(
            RecurringRecordScheduler.FAILURE_RETRY_DELAY_MS,
            RecurringRecordScheduler.nextRecurringRunDelayMillis(twoHours, hasPendingFailures = true)
        )
        assertEquals(
            twoHours,
            RecurringRecordScheduler.nextRecurringRunDelayMillis(twoHours, hasPendingFailures = false)
        )
    }

    @Test
    fun noDueTasksKeepsOneDayAndPastHealthyDueRunsImmediately() {
        assertEquals(
            TimeUnit.DAYS.toMillis(1),
            RecurringRecordScheduler.nextRecurringRunDelayMillis(null, hasPendingFailures = false)
        )
        assertEquals(
            0L,
            RecurringRecordScheduler.nextRecurringRunDelayMillis(-1_000L, hasPendingFailures = false)
        )
        assertEquals(
            0L,
            RecurringRecordScheduler.nextRecurringRunDelayMillis(-1_000L, hasPendingFailures = true)
        )
    }
}
