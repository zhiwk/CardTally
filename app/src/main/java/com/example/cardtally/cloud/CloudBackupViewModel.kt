package com.example.cardtally.cloud

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.example.cardtally.diagnostics.DiagnosticEvent
import com.example.cardtally.diagnostics.DiagnosticOutcome
import com.example.cardtally.util.BackupArchiveManager
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicInteger

internal class CloudBackupViewModel : ViewModel() {
    data class Ui(val busy: Boolean = false, val message: String = "idle", val bytes: Long = 0,
        val expected: Long = 0, val listing: CloudListing? = null, val preview: BackupArchiveManager.MergeResult? = null,
        val snapshot: CloudSnapshot? = null, val httpStatus: Int? = null, val httpMethod: String = "")
    val state = MutableLiveData(Ui())
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val generation = AtomicInteger()
    private var task: Future<*>? = null
    private var activeTrace: CloudDiagnosticTrace? = null
    private var prepared: java.io.File? = null
    private var preparedName: String? = null
    @Volatile private var manager: CloudBackupManager? = null
    fun start(context: Context, config: CloudConfig, action: String, snapshot: CloudSnapshot? = null,
              useBalances: Boolean = false, approval: BackupArchiveManager.PreviewApproval? = null) {
        if (state.value?.busy == true) return
        if (action == "restore") {
            val current = state.value
            if (approval == null || current?.message != "preview_ready" || current.snapshot != snapshot ||
                current.preview?.approval !== approval) {
                state.value = Ui(message = "preview_changed")
                return
            }
        }
        val event = when (action) {
            "test" -> DiagnosticEvent.CLOUD_TEST
            "backup" -> DiagnosticEvent.CLOUD_BACKUP
            "list" -> DiagnosticEvent.CLOUD_LIST
            "preview" -> DiagnosticEvent.CLOUD_PREVIEW
            "restore" -> DiagnosticEvent.CLOUD_RESTORE
            "delete" -> DiagnosticEvent.CLOUD_DELETE
            else -> return
        }
        val token = generation.incrementAndGet(); val app = context.applicationContext
        val trace = CloudDiagnosticTrace.start(event)
        activeTrace = trace
        state.value = Ui(true, action)
        task = executor.submit {
            try {
                if (action == "restore") {
                    trace?.step(DiagnosticEvent.CLOUD_STAGE_FILE)
                    val archive = prepared?.takeIf { it.isFile && preparedName == snapshot?.name }
                        ?: throw BackupArchiveManager.PreviewChangedException()
                    trace?.step(DiagnosticEvent.CLOUD_READ_LOCAL_ZIP)
                    val result = archive.inputStream().use {
                        BackupArchiveManager(app).importFrom(it, approval = requireNotNull(approval)) {
                            trace?.step(DiagnosticEvent.CLOUD_IMPORT_CONFIRM)
                        }
                    }
                    archive.delete(); prepared = null; preparedName = null
                    val partial = result.postCommitFailures.isNotEmpty()
                    trace?.finish(if (partial) DiagnosticOutcome.FAILED else DiagnosticOutcome.SUCCEEDED,
                        result.postCommitFailures.firstOrNull()?.cause)
                    emit(token, Ui(message = if (partial) "restore_partial" else "restored", preview = result))
                    return@submit
                }
                if (action != "preview") { prepared?.delete(); prepared = null; preparedName = null }
                trace?.step(DiagnosticEvent.CLOUD_STAGE_FILE)
                CloudBackupManager(app, config, progress = { message, bytes, expected ->
                    emit(token, Ui(true, message, bytes, expected))
                }, trace = trace).use { operation ->
                    manager = operation
                    when (action) {
                        "test" -> {
                            trace?.step(DiagnosticEvent.CLOUD_TEST)
                            operation.test()
                            emit(token, Ui(message = "tested"))
                        }
                        "backup" -> {
                            operation.backup(false)
                            CloudSettings.status(app, "success")
                            trace?.step(DiagnosticEvent.CLOUD_REMOTE_INDEX)
                            emit(token, Ui(message = if (operation.cleanupWarning) "success_cleanup" else "success", listing = operation.list()))
                        }
                        "list" -> {
                            trace?.step(DiagnosticEvent.CLOUD_REMOTE_INDEX)
                            emit(token, Ui(message = "listed", listing = operation.list()))
                        }
                        "preview" -> {
                            val target = requireNotNull(snapshot)
                            if (preparedName != target.name || prepared?.isFile != true) {
                                prepared?.delete()
                                prepared = operation.prepareRestore(target)
                                preparedName = target.name
                            }
                            trace?.step(DiagnosticEvent.CLOUD_READ_LOCAL_ZIP)
                            val result = requireNotNull(prepared).inputStream().use {
                                BackupArchiveManager(app).importFrom(it, dryRun = true, useBackupBalances = useBalances) {
                                    trace?.step(DiagnosticEvent.CLOUD_IMPORT_PREVIEW)
                                }
                            }
                            emit(token, Ui(message = "preview_ready", preview = result, snapshot = target))
                        }
                        "delete" -> {
                            trace?.step(DiagnosticEvent.CLOUD_DELETE)
                            operation.delete(requireNotNull(snapshot))
                            trace?.step(DiagnosticEvent.CLOUD_REMOTE_INDEX)
                            emit(token, Ui(message = "deleted", listing = operation.list()))
                        }
                    }
                }
                trace?.finish(DiagnosticOutcome.SUCCEEDED)
            } catch (error: Exception) {
                if (error is BackupArchiveManager.RecordBalanceConflictException ||
                    error is BackupArchiveManager.PreviewChangedException) {
                    prepared?.delete()
                    prepared = null
                    preparedName = null
                }
                val message = when (error) {
                    is BackupArchiveManager.AssetBalanceConflictException -> "balance_conflict"
                    is BackupArchiveManager.PreviewChangedException -> "preview_changed"
                    is BackupArchiveManager.RecordBalanceConflictException -> "record_balance_conflict"
                    is BackupArchiveManager.PendingPreferencesReplayException -> "preferences_pending"
                    is javax.crypto.AEADBadTagException, is BackupArchiveManager.BackupIntegrityException -> "integrity"
                    is CloudVaultPasswordException -> "vault_password"
                    is CloudCompatibilityException -> "create_protection"
                    is IllegalArgumentException, is org.json.JSONException -> "remote_format"
                    is CloudHttpException -> when (error.status) {
                        401, 403 -> "auth"
                        404 -> "not_found"
                        409 -> "path_conflict"
                        405, 501 -> "compatibility"
                        429 -> "rate_limited"
                        in 300..399 -> "redirect"
                        else -> "failed"
                    }
                    else -> "failed"
                }
                if (generation.get() == token) {
                    val outcome = when (error) {
                        is BackupArchiveManager.AssetBalanceConflictException,
                        is BackupArchiveManager.PreviewChangedException,
                        is BackupArchiveManager.RecordBalanceConflictException -> DiagnosticOutcome.REJECTED
                        else -> DiagnosticOutcome.FAILED
                    }
                    trace?.finish(outcome, error)
                }
                emit(token, Ui(message = message, snapshot = snapshot,
                    httpStatus = (error as? CloudHttpException)?.status,
                    httpMethod = (error as? CloudHttpException)?.method.orEmpty()))
            } finally { manager = null }
        }
    }
    private fun emit(token: Int, ui: Ui) { handler.post { if (generation.get() == token) state.value = ui } }
    fun cancel() {
        generation.incrementAndGet()
        manager?.cancel()
        task?.cancel(true)
        activeTrace?.finish(DiagnosticOutcome.CANCELLED)
        activeTrace = null
        state.value = Ui(message = "cancelled")
    }
    fun dismissPreview() { prepared?.delete(); prepared = null; preparedName = null; state.value = Ui(message = "idle") }
    override fun onCleared() { cancel(); executor.submit { prepared?.delete(); prepared = null }; executor.shutdown(); super.onCleared() }
}
