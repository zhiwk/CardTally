package com.example.cardtally.worker

internal enum class RecurringWorkerOutcome { SUCCESS, RETRY }

/**
 * A completed batch (including isolated local task failures) must not report success
 * unless its delayed successor was scheduled, or WorkManager itself has already
 * stopped this worker (for example on REPLACE).
 */
internal fun recurringWorkerOutcome(
    processed: Boolean,
    stopped: Boolean,
    successorScheduled: Boolean
): RecurringWorkerOutcome = when {
    !processed -> RecurringWorkerOutcome.RETRY
    stopped -> RecurringWorkerOutcome.SUCCESS
    successorScheduled -> RecurringWorkerOutcome.SUCCESS
    else -> RecurringWorkerOutcome.RETRY
}
