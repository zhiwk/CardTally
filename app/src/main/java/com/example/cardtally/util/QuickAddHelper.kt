package com.example.cardtally.util

import android.content.Context

/**
 * Legacy quick-add compatibility facade. Startup choice now lives in
 * [StartupDestinationPreferences] on the same preference file; saving still mirrors
 * quick_add_enabled for old backups and older app versions.
 */
object QuickAddHelper {
    fun saveQuickAdd(context: Context, enabled: Boolean) {
        StartupDestinationPreferences.save(
            context,
            if (enabled) StartupDestination.ADD_RECORD else StartupDestination.LEDGER
        )
    }

    fun getQuickAdd(context: Context): Boolean =
        StartupDestinationPreferences.get(context) == StartupDestination.ADD_RECORD
}
