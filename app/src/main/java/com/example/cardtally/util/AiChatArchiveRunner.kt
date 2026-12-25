package com.example.cardtally.util

import android.content.Context
import com.example.cardtally.database.DatabaseHelper

/** Background entry point shared by WorkManager and targeted tests. */
object AiChatArchiveRunner {
    fun runIfEnabled(context: Context, nowMillis: Long): Int {
        val appContext = context.applicationContext
        synchronized(AiAssistantSettingsHelper.autoArchiveLock) {
            val settings = AiAssistantSettingsHelper.getAutoArchiveSettings(appContext)
            if (!settings.enabled) return 0
            val protectedIds = AiChatArchiveGuard.protectedSessionIds()
            return DatabaseHelper(appContext).use { helper ->
                helper.archiveEligibleAiChatSessions(nowMillis, settings.days, protectedIds)
            }
        }
    }
}
