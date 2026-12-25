package com.example.cardtally.util

import android.content.Context
import android.os.SystemClock
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.cardtally.worker.AiChatArchiveWorker
import java.util.concurrent.TimeUnit

/** Local-only WorkManager scheduling: daily periodic check plus an on-entry catch-up. */
object AiChatArchiveScheduler {
    private const val PERIODIC_WORK_NAME = "ai-chat-auto-archive-daily"
    private const val CATCH_UP_WORK_NAME = "ai-chat-auto-archive-catch-up"
    private const val ENTRY_CHECK_INTERVAL_MS = 60L * 60L * 1000L

    private var lastEntryCheckElapsed = 0L

    fun onAppStart(context: Context) {
        val appContext = context.applicationContext
        val settings = AiAssistantSettingsHelper.getAutoArchiveSettings(appContext)
        if (!settings.enabled) {
            cancel(appContext, cancelCatchUp = true)
            return
        }
        val work = WorkManager.getInstance(appContext)
        work.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<AiChatArchiveWorker>(1, TimeUnit.DAYS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build()
        )
        val now = SystemClock.elapsedRealtime()
        val shouldCatchUp = synchronized(this) {
            if (lastEntryCheckElapsed == 0L || now - lastEntryCheckElapsed >= ENTRY_CHECK_INTERVAL_MS) {
                lastEntryCheckElapsed = now
                true
            } else false
        }
        if (shouldCatchUp) enqueueCatchUp(appContext, ExistingWorkPolicy.KEEP)
    }

    /** Saves are applied immediately: enable/change triggers a check, disable cancels work. */
    fun applySettings(context: Context) {
        val appContext = context.applicationContext
        val settings = AiAssistantSettingsHelper.getAutoArchiveSettings(appContext)
        if (!settings.enabled) {
            cancel(appContext, cancelCatchUp = true)
            return
        }
        val work = WorkManager.getInstance(appContext)
        work.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<AiChatArchiveWorker>(1, TimeUnit.DAYS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build()
        )
        synchronized(this) { lastEntryCheckElapsed = SystemClock.elapsedRealtime() }
        enqueueCatchUp(appContext, ExistingWorkPolicy.REPLACE)
    }

    private fun enqueueCatchUp(context: Context, policy: ExistingWorkPolicy) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            CATCH_UP_WORK_NAME,
            policy,
            OneTimeWorkRequestBuilder<AiChatArchiveWorker>()
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build()
        )
    }

    private fun cancel(context: Context, cancelCatchUp: Boolean) {
        val work = WorkManager.getInstance(context)
        work.cancelUniqueWork(PERIODIC_WORK_NAME)
        if (cancelCatchUp) work.cancelUniqueWork(CATCH_UP_WORK_NAME)
    }

    internal fun resetEntryCheckThrottleForTest() {
        synchronized(this) { lastEntryCheckElapsed = 0L }
    }
}
