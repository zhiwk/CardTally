package com.example.cardtally.worker

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.example.cardtally.util.AiChatArchiveRunner

class AiChatArchiveWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : Worker(appContext, workerParams) {
    override fun doWork(): Result {
        return try {
            if (!isStopped) {
                AiChatArchiveRunner.runIfEnabled(applicationContext, System.currentTimeMillis())
            }
            Result.success()
        } catch (_: Exception) {
            if (isStopped) Result.success() else Result.retry()
        }
    }
}
