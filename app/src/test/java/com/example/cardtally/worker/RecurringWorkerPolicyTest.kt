package com.example.cardtally.worker

import org.junit.Assert.assertEquals
import org.junit.Test

class RecurringWorkerPolicyTest {
    @Test
    fun processedRunRetriesWhenSuccessorSchedulingFailed() {
        assertEquals(
            RecurringWorkerOutcome.RETRY,
            recurringWorkerOutcome(processed = true, stopped = false, successorScheduled = false)
        )
        assertEquals(
            RecurringWorkerOutcome.SUCCESS,
            recurringWorkerOutcome(processed = true, stopped = false, successorScheduled = true)
        )
    }

    @Test
    fun globalProcessingFailureRetriesAndStoppedWorkerDoesNotFightReplacement() {
        assertEquals(
            RecurringWorkerOutcome.RETRY,
            recurringWorkerOutcome(processed = false, stopped = false, successorScheduled = true)
        )
        assertEquals(
            RecurringWorkerOutcome.SUCCESS,
            recurringWorkerOutcome(processed = true, stopped = true, successorScheduled = false)
        )
    }
}
