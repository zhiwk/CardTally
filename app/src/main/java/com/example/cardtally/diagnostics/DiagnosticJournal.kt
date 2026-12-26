package com.example.cardtally.diagnostics

import java.io.File
import java.io.OutputStream
import java.util.UUID

internal enum class DiagnosticEvent {
    RECORDING_ENABLED, RECORDING_DISABLED, PROCESS_START, FOREGROUND, BACKGROUND, SCREEN, CRASH,
    DATABASE_CREATE, DATABASE_UPGRADE, DATABASE_OPEN,
    RECORD_ADD, RECORD_EDIT, RECORD_DELETE, RECORD_UNDO,
    ASSET_ADD, ASSET_EDIT, ASSET_ARCHIVE, ASSET_UNARCHIVE, ASSET_DELETE,
    LEDGER_ADD, LEDGER_EDIT, LEDGER_DELETE, LEDGER_MERGE, LEDGER_ARCHIVE, LEDGER_RESTORE,
    CATEGORY_ADD, CATEGORY_EDIT, CATEGORY_DELETE, CATEGORY_MERGE,
    LOCAL_EXPORT, LOCAL_PREVIEW, LOCAL_RESTORE,
    CLOUD_TEST, CLOUD_LIST, CLOUD_BACKUP, CLOUD_PREVIEW, CLOUD_RESTORE, CLOUD_DELETE, CLOUD_AUTOMATIC,
    CLOUD_VAULT, CLOUD_MANIFEST, CLOUD_DOWNLOAD, CLOUD_VERIFY, CLOUD_REBUILD_ZIP, CLOUD_STAGE_FILE,
    CLOUD_IMPORT_PREVIEW, CLOUD_IMPORT_CONFIRM,
    CLOUD_EXPORT_ZIP, CLOUD_COMPRESS, CLOUD_REMOTE_INDEX, CLOUD_ENCRYPT, CLOUD_UPLOAD, CLOUD_READ_BACK,
    CLOUD_PUBLISH, CLOUD_VERIFY_SNAPSHOT, CLOUD_RETENTION, CLOUD_DECRYPT, CLOUD_DECOMPRESS, CLOUD_READ_LOCAL_ZIP,
    AI_CHAT, AI_TOOLS, AI_MODELS, UPDATE_CHECK, UPDATE_DOWNLOAD, UPDATE_VERIFY, UPDATE_INSTALL,
    RECURRING_RUN, LAUNCHER_ICON
}

internal enum class DiagnosticOutcome { STARTED, SUCCEEDED, FAILED, CANCELLED, REJECTED }

internal object DiagnosticLine {
    private const val APP_PREFIX = "com.example.cardtally."
    private val symbol = Regex("[A-Za-z0-9_.$<>-]{1,200}")
    private val httpMethods = setOf("GET", "HEAD", "PROPFIND", "MKCOL", "PUT", "MOVE", "DELETE", "POST")

    fun format(
        time: Long, build: String, event: DiagnosticEvent, outcome: DiagnosticOutcome?,
        stage: DiagnosticEvent?, error: Throwable?, httpMethod: String?, httpStatus: Int?, screen: Class<*>?,
        reason: Enum<*>?, operationId: UUID? = null, elapsedMs: Long? = null
    ): String = buildString {
        append(time).append(" app=").append(build).append(" event=").append(event.name)
        operationId?.let { append(" op=").append(it) }
        elapsedMs?.takeIf { it >= 0 }?.let { append(" elapsed_ms=").append(it) }
        outcome?.let { append(" outcome=").append(it.name) }
        stage?.let { append(" stage=").append(it.name) }
        reason?.name?.takeIf(symbol::matches)?.let { append(" reason=").append(it) }
        screen?.name?.takeIf { it.startsWith(APP_PREFIX) && symbol.matches(it) }
            ?.let { append(" screen=").append(it.removePrefix(APP_PREFIX)) }
        httpMethod?.takeIf { it in httpMethods }?.let { append(" http_method=").append(it) }
        httpStatus?.takeIf { it in 100..599 }?.let { append(" http_status=").append(it) }
        // Throwable messages, file names and toString() may contain a URL, SQL or user data.
        var cause = error
        repeat(3) {
            val current = cause ?: return@repeat
            current.javaClass.name.takeIf(symbol::matches)?.let { append(" exception=").append(it) }
            current.stackTrace.asSequence()
                .filter { it.className.startsWith(APP_PREFIX) && symbol.matches(it.className) && symbol.matches(it.methodName) }
                .take(4).forEach {
                    append(" at=").append(it.className.removePrefix(APP_PREFIX))
                        .append('.').append(it.methodName).append(':').append(it.lineNumber)
                }
            cause = current.cause?.takeUnless { it === current }
        }
        append('\n')
    }
}

/** Only this process writes the two files. A failed rotation never grows the log past its limit. */
internal class DiagnosticJournal(private val directory: File, private val fileLimit: Int = 128 * 1024) {
    private val current = File(directory, "current.txt")
    private val previous = File(directory, "previous.txt")

    @Synchronized fun append(line: String) {
        val bytes = line.toByteArray(Charsets.UTF_8)
        if (bytes.size > fileLimit) return
        check(directory.isDirectory || directory.mkdirs())
        if (current.length() + bytes.size > fileLimit) {
            if (previous.exists()) check(previous.delete())
            check(current.renameTo(previous))
        }
        current.appendBytes(bytes)
    }

    @Synchronized fun hasEntries(): Boolean = current.length() > 0 || previous.length() > 0

    @Synchronized fun snapshot(): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        copy(previous, output)
        copy(current, output)
        return output.toByteArray()
    }

    @Synchronized fun clear() {
        val previousCleared = !previous.exists() || previous.delete()
        val currentCleared = !current.exists() || current.delete()
        check(previousCleared && currentCleared)
    }

    private fun copy(file: File, output: OutputStream) {
        if (!file.isFile) return
        check(file.length() <= fileLimit)
        file.inputStream().use { it.copyTo(output) }
    }
}
