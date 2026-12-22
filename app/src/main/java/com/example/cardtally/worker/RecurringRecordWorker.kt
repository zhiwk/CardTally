package com.example.cardtally.worker

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.diagnostics.AppDiagnostics
import com.example.cardtally.diagnostics.DiagnosticEvent
import com.example.cardtally.util.RecurringRecordScheduler

class RecurringRecordWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : Worker(appContext, workerParams) {
    override fun doWork(): Result {
        return try {
            val run = AppDiagnostics.operation(
                DiagnosticEvent.RECURRING_RUN,
                { it.failedTemplateIds.isEmpty() }
            ) {
                DatabaseHelper(applicationContext).use { it.processDueRecurringRecordsForWorker() }
            }
            // Local task failures keep their due dates and are retried by a delayed successor;
            // healthy tasks retain their own schedule. Only global/enqueue failures use WorkManager retry.
            val scheduled = !isStopped &&
                RecurringRecordScheduler.scheduleAfterCurrentRun(applicationContext, run.failedTemplateIds)
            when (recurringWorkerOutcome(processed = true, stopped = isStopped, successorScheduled = scheduled)) {
                RecurringWorkerOutcome.SUCCESS -> Result.success()
                RecurringWorkerOutcome.RETRY -> Result.retry()
            }
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
