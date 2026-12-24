package com.example.cardtally.util

import android.content.Context

/** Page opened only on a fresh cold launch; in-app and restored navigation stays unchanged. */
enum class StartupDestination(val storageValue: String) {
    LEDGER("ledger"),
    ADD_RECORD("add_record"),
    AGENT("agent");

    companion object {
        fun fromStorage(value: String?): StartupDestination? =
            entries.firstOrNull { it.storageValue == value }
    }
}

object StartupDestinationPreferences {
    internal const val PREFS_NAME = "quick_add_prefs"
    internal const val KEY_STARTUP_DESTINATION = "startup_destination"
    internal const val KEY_LEGACY_QUICK_ADD = "quick_add_enabled"

    /**
     * Resolves the effective startup page. Legacy backups/installs with only
     * quick_add_enabled=true inherit direct record entry; the AI option requires the
     * AI entry master switch and otherwise resolves to the ledger without selecting it.
     */
    fun get(context: Context): StartupDestination {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return resolve(
            stored = prefs.all[KEY_STARTUP_DESTINATION] as? String,
            legacyQuickAdd = prefs.all[KEY_LEGACY_QUICK_ADD] as? Boolean ?: false,
            aiEnabled = AiAssistantSettingsHelper.getAiAssistantEnabled(context)
        )
    }

    /**
     * Reads the startup choice and persists the normalized value, including legacy
     * inheritance and the permanent fallback to the ledger when AI is hidden.
     */
    fun normalize(context: Context): StartupDestination {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = prefs.all[KEY_STARTUP_DESTINATION] as? String
        val legacy = prefs.all[KEY_LEGACY_QUICK_ADD] as? Boolean ?: false
        val resolved = resolve(
            stored = stored,
            legacyQuickAdd = legacy,
            aiEnabled = AiAssistantSettingsHelper.getAiAssistantEnabled(context)
        )
        val legacyMirror = resolved == StartupDestination.ADD_RECORD
        if (stored != resolved.storageValue ||
            !prefs.contains(KEY_LEGACY_QUICK_ADD) ||
            legacy != legacyMirror) {
            prefs.edit()
                .putString(KEY_STARTUP_DESTINATION, resolved.storageValue)
                .putBoolean(KEY_LEGACY_QUICK_ADD, legacyMirror)
                .apply()
        }
        return resolved
    }

    fun save(context: Context, destination: StartupDestination) {
        val safe = if (destination == StartupDestination.AGENT &&
            !AiAssistantSettingsHelper.getAiAssistantEnabled(context)) {
            StartupDestination.LEDGER
        } else {
            destination
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_STARTUP_DESTINATION, safe.storageValue)
            .putBoolean(KEY_LEGACY_QUICK_ADD, safe == StartupDestination.ADD_RECORD)
            .apply()
    }

    /** Closing the AI entry permanently falls back an AI startup choice to the ledger. */
    fun onAiAssistantDisabled(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if ((prefs.all[KEY_STARTUP_DESTINATION] as? String) == StartupDestination.AGENT.storageValue) {
            save(context, StartupDestination.LEDGER)
        }
    }

    internal fun resolve(
        stored: String?,
        legacyQuickAdd: Boolean,
        aiEnabled: Boolean
    ): StartupDestination {
        val chosen = if (stored == null) {
            if (legacyQuickAdd) StartupDestination.ADD_RECORD else StartupDestination.LEDGER
        } else {
            StartupDestination.fromStorage(stored) ?: StartupDestination.LEDGER
        }
        return if (chosen == StartupDestination.AGENT && !aiEnabled) {
            StartupDestination.LEDGER
        } else {
            chosen
        }
    }
}
