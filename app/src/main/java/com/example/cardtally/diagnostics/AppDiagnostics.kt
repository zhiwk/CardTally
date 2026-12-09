package com.example.cardtally.diagnostics

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.example.cardtally.BuildConfig
import java.io.File
import java.util.UUID

internal object AppDiagnostics {
    const val PREFERENCE_FILE = "diagnostic_log_prefs"
    private const val ENABLED = "enabled"
    private val lock = Any()
    private lateinit var preferences: SharedPreferences
    private lateinit var journal: DiagnosticJournal
    private val build by lazy {
        "${BuildConfig.VERSION_NAME}/${BuildConfig.VERSION_CODE}/${BuildConfig.BUILD_TYPE} sdk=${Build.VERSION.SDK_INT}"
    }

    @Volatile var enabled = false
        private set

    fun initialize(context: Context) {
        synchronized(lock) {
            if (::journal.isInitialized) return
            preferences = context.getSharedPreferences(PREFERENCE_FILE, Context.MODE_PRIVATE)
            journal = DiagnosticJournal(File(context.noBackupFilesDir, "diagnostics"))
            enabled = preferences.getBoolean(ENABLED, false)
        }
        // Preserve Android's normal crash reporting and process termination.
        Thread.getDefaultUncaughtExceptionHandler()?.let { previous ->
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                try { event(DiagnosticEvent.CRASH, DiagnosticOutcome.FAILED, error = error) }
                finally { previous.uncaughtException(thread, error) }
            }
        }
        event(DiagnosticEvent.PROCESS_START)
    }

    fun setEnabled(value: Boolean) = synchronized(lock) {
        if (enabled != value) {
            if (!preferences.edit().putBoolean(ENABLED, value).commit()) {
                // SharedPreferences updates its in-memory map even when persistence fails.
                preferences.edit().putBoolean(ENABLED, enabled).apply()
                error("Could not persist diagnostic recording preference")
            }
            enabled = value
            append(if (value) DiagnosticEvent.RECORDING_ENABLED else DiagnosticEvent.RECORDING_DISABLED)
        }
    }

    fun event(
        event: DiagnosticEvent, outcome: DiagnosticOutcome? = null, stage: DiagnosticEvent? = null,
        error: Throwable? = null, httpMethod: String? = null, httpStatus: Int? = null, screen: Class<*>? = null,
        reason: Enum<*>? = null, operationId: UUID? = null, elapsedMs: Long? = null
    ) {
        if (!enabled) return
        synchronized(lock) {
            if (enabled) append(event, outcome, stage, error, httpMethod, httpStatus, screen, reason, operationId, elapsedMs)
        }
    }

    /** Observe a guarded result without changing its return value or exception handling. */
    inline fun <T> operation(kind: DiagnosticEvent, succeeded: (T) -> Boolean, block: () -> T): T {
        if (!enabled) return block()
        return try {
            block().also { event(kind, if (succeeded(it)) DiagnosticOutcome.SUCCEEDED else DiagnosticOutcome.REJECTED) }
        } catch (error: Exception) {
            event(kind, DiagnosticOutcome.FAILED, error = error)
            throw error
        }
    }

    fun hasEntries(): Boolean = journal.hasEntries()
    fun snapshot(): ByteArray = journal.snapshot()
    fun clear() = synchronized(lock) { journal.clear() }

    private fun append(
        event: DiagnosticEvent, outcome: DiagnosticOutcome? = null, stage: DiagnosticEvent? = null,
        error: Throwable? = null, httpMethod: String? = null, httpStatus: Int? = null, screen: Class<*>? = null,
        reason: Enum<*>? = null, operationId: UUID? = null, elapsedMs: Long? = null
    ) {
        // Logging must never turn an otherwise successful operation into a failure.
        runCatching {
            journal.append(DiagnosticLine.format(
                System.currentTimeMillis(), build, event, outcome, stage, error, httpMethod, httpStatus, screen, reason,
                operationId, elapsedMs
            ))
        }
    }
}
