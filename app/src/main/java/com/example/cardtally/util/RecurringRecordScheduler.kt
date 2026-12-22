package com.example.cardtally.util

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.WorkManager
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.worker.RecurringRecordWorker
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

object RecurringRecordScheduler {
    private const val UNIQUE_WORK_NAME = "recurring-records-due"
    private val NO_WORK_DELAY_MS = TimeUnit.DAYS.toMillis(1)
    internal val FAILURE_RETRY_DELAY_MS: Long = TimeUnit.MINUTES.toMillis(15)

    fun schedule(context: Context) {
        enqueue(context, ExistingWorkPolicy.REPLACE, failedTemplateIds = emptySet())
    }

    /** Awaits the enqueue result so the running worker can retry instead of silently breaking the chain. */
    internal fun scheduleAfterCurrentRun(
        context: Context,
        failedTemplateIds: Set<Long> = emptySet()
    ): Boolean {
        val operation = try {
            enqueue(context, ExistingWorkPolicy.APPEND_OR_REPLACE, failedTemplateIds)
        } catch (_: Exception) {
            return false
        }
        return try {
            operation.result.get() == Operation.SUCCESS
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun enqueue(
        context: Context,
        policy: ExistingWorkPolicy,
        failedTemplateIds: Set<Long>
    ): Operation {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        val plan = DatabaseHelper(appContext).use { it.getRecurringSchedulePlan(failedTemplateIds) }
        val healthyDelay = plan.earliestHealthyDueDate?.let { delayUntilStartOfDate(it, now) }
        val delay = nextRecurringRunDelayMillis(healthyDelay, plan.hasPendingFailures)
        val request = OneTimeWorkRequestBuilder<RecurringRecordWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .build()
        return WorkManager.getInstance(appContext).enqueueUniqueWork(
            UNIQUE_WORK_NAME,
            policy,
            request
        )
    }

    internal fun delayUntilStartOfDate(date: String, nowMillis: Long): Long {
        val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
        val target = runCatching { parser.parse(date)?.time }.getOrNull() ?: return 0L
        return target - nowMillis
    }

    internal fun nextRecurringRunDelayMillis(
        healthyDueDelayMillis: Long?,
        hasPendingFailures: Boolean
    ): Long {
        val healthyDelay = healthyDueDelayMillis?.coerceAtLeast(0L) ?: NO_WORK_DELAY_MS
        return if (hasPendingFailures) minOf(healthyDelay, FAILURE_RETRY_DELAY_MS) else healthyDelay
    }
}
