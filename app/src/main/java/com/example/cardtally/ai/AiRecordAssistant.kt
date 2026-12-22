package com.example.cardtally.ai

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import com.example.cardtally.R
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.AiChatAnalysis
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.network.MiniMaxChatResult
import com.example.cardtally.network.MiniMaxConfig
import com.example.cardtally.network.MiniMaxErrorType
import com.example.cardtally.network.MiniMaxRequestHandle
import com.example.cardtally.util.AiAssistantSettingsHelper
import com.example.cardtally.util.LedgerSession
import com.example.cardtally.util.recordDeletionBlockedMessage
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Enabling tools allows scoped reads/context reuse; each final write still needs native confirmation. */
internal class AiRecordAssistant(
    private val context: Context,
    private val config: MiniMaxConfig,
    private val ledgerId: Long,
    private val sessionId: Long,
    private val onPending: (AiRecordEngine.Plan?) -> Unit,
    private val onLocalResult: (String) -> Unit,
    private val errorText: (MiniMaxChatResult.Failure) -> String,
    private val onComplete: (Completion) -> Unit,
    private val transport: RecordToolTransport = OkHttpRecordToolTransport()
) {
    data class Completion(val content: String, val isError: Boolean, val analysis: AiChatAnalysis? = null)

    private val db = DatabaseHelper(context, ledgerId)
    private val engine = AiRecordEngine(context, db)
    private val audit get() = AiRecordAuditStore(db.writableDatabase)
    private val main = Handler(Looper.getMainLooper())
    private val messages = JSONArray()
    private var active = true
    private var call: RecordToolCallHandle? = null
    private var pending: AiRecordEngine.Plan? = null
    private var operationId: String? = null
    private var dialog: AlertDialog? = null
    private var steps = 0
    private var toolCalls = 0
    private var writeCount = 0
    private var adviceRequested = false
    private var requestedPeriods: List<AiRecordCoverage.Period> = emptyList()
    private val receipts = mutableListOf<AiRecordEngine.Receipt>()
    private val origin = config.requestUrl.toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}:${it.port}" }.orEmpty()

    fun start(content: String, history: List<AiChatMessage> = emptyList()): MiniMaxRequestHandle {
        audit.expireUnfinished()
        val handle = MiniMaxRequestHandle { cancel() }
        if (!validScope()) { cancel(); return handle }
        val today = db.getCurrentDate()
        adviceRequested = AiRecordAdvice.matches(content)
        requestedPeriods = if (adviceRequested) AiRecordCoverage.requestedPeriods(content, today) else emptyList()
        messages.put(RecordToolProtocol.systemMessage(
            today,
            requestedRanges = requestedPeriods.map { "${it.start} through ${it.end}" }
        ))
        AiSessionContext.history(history, sessionId,
            (AiSessionContext.MAX_CHARACTERS - content.length).coerceAtLeast(0),
            AiSessionContext.MAX_MESSAGES - 1).forEach {
            messages.put(JSONObject().put("role", it.role.apiValue).put("content", it.content))
        }
        messages.put(JSONObject().put("role", "user").put("content", content))
        if (adviceRequested) onLocalResult(context.getString(R.string.ai_record_analyzing))
        request()
        return handle
    }

    private fun validScope(): Boolean = active &&
        AiAssistantSettingsHelper.getRecordToolsEnabled(context) &&
        AiAssistantSettingsHelper.getMiniMaxConfig(context) == config &&
        LedgerSession.getCurrentId(context) == ledgerId &&
        AiAssistantSettingsHelper.getActiveSessionId(context) == sessionId &&
        db.getAiChatSessionById(sessionId)?.ledgerId == ledgerId

    private fun request() {
        if (!validScope()) { cancel(); return }
        if (++steps > 12) { finish(context.getString(R.string.ai_record_step_limit), isError = true); return }
        try {
            call = transport.send(config, messages, allowWrites = writeCount == 0) { result -> main.post {
                if (!active) return@post
                call = null
                if (!validScope()) { cancel(); return@post }
                when (result) {
                    is RecordToolClient.Result.Failure -> finish(toolFailure(result), isError = true)
                    is RecordToolClient.Result.Success -> {
                        val tools = result.reply.calls
                        if (tools.isEmpty()) {
                            finish(result.reply.text)
                        } else if (toolCalls + tools.size > 12) {
                            finish(context.getString(R.string.ai_record_step_limit), isError = true)
                        } else {
                            toolCalls += tools.size
                            if (tools.size == 1) propose(tools.single()) else processBatch(tools)
                        }
                    }
                }
            } }
        } catch (_: IllegalArgumentException) {
            finish(errorText(MiniMaxChatResult.Failure(MiniMaxErrorType.INVALID_CONFIG)), isError = true)
        }
    }

    private fun toolFailure(result: RecordToolClient.Result.Failure): String {
        val reasonText = result.protocolReason?.let { reason -> context.getString(when (reason) {
            RecordToolProtocol.FailureReason.EMPTY_MESSAGE -> R.string.ai_record_tool_empty
            RecordToolProtocol.FailureReason.INCOMPLETE_REPLY -> R.string.ai_record_tool_incomplete
            RecordToolProtocol.FailureReason.TOO_MANY_CALLS -> R.string.ai_record_tool_multiple
            RecordToolProtocol.FailureReason.UNREGISTERED_TOOL -> R.string.ai_record_tool_unregistered
            RecordToolProtocol.FailureReason.INVALID_ARGUMENTS -> R.string.ai_record_tool_arguments
            RecordToolProtocol.FailureReason.MALFORMED_RESPONSE -> R.string.ai_record_tool_failed
        }) }
        if (reasonText != null) return reasonText
        if (result.type == MiniMaxErrorType.INVALID_REQUEST && result.statusCode != null)
            return context.getString(R.string.ai_record_tool_request_rejected, result.statusCode)
        if (result.type == MiniMaxErrorType.PARSE)
            return context.getString(R.string.ai_record_tool_failed)
        return errorText(MiniMaxChatResult.Failure(result.type, statusCode = result.statusCode))
    }

    /** Serial reads; batched writes get a negative result and must be proposed separately. */
    private fun processBatch(tools: List<RecordToolProtocol.Call>) {
        try {
            // Validate every read before doing any of them. No batch can create a write preview.
            val plans = tools.filter { it.name in RecordToolProtocol.readNames }.map(engine::prepare)
            val results = linkedMapOf<String, JSONObject>()
            for (plan in plans) {
                if (!validScope()) { cancel(); return }
                val op = UUID.randomUUID().toString()
                operationId = op
                audit.propose(op, sessionId, ledgerId, origin, config.model,
                    plan.call.name, plan.targetId, plan.fingerprint)
                val result = engine.execute(plan, op)
                results[plan.call.id] = result
                val receipt = engine.receipt(plan, result)
                operationId = null
                recordReceipt(receipt)
                if (!active) return
            }
            for (tool in tools.filter { it.name in RecordToolProtocol.writeNames }) {
                if (!validScope()) { cancel(); return }
                val op = UUID.randomUUID().toString()
                operationId = op
                audit.propose(op, sessionId, ledgerId, origin, config.model, tool.name, null, "")
                audit.finish(op, "failed") // Not confirmed or executed; do not log raw arguments.
                results[tool.id] = RecordToolProtocol.deferredWriteResult(allowWrites = writeCount == 0)
                operationId = null
            }
            if (!validScope()) { cancel(); return }
            // Keep the original call batch together and match each result by ID. Only continue
            // once every call has a result, so later turns cannot inherit an unfinished exchange.
            messages.put(RecordToolProtocol.assistantCalls(tools))
            tools.forEach { messages.put(RecordToolProtocol.toolResult(it, results.getValue(it.id))) }
            request()
        } catch (_: Exception) {
            try { operationId?.let { audit.finish(it, "failed") } } catch (_: Exception) { }
            finish(context.getString(R.string.ai_record_invalid), isError = true)
        }
    }

    private fun propose(tool: RecordToolProtocol.Call) {
        if (RecordToolProtocol.requiresConfirmation(tool.name) && writeCount > 0) {
            finish(context.getString(R.string.ai_record_write_finished), isError = true)
            return
        }
        val op = UUID.randomUUID().toString()
        operationId = op
        try {
            val plan = engine.prepare(tool)
            audit.propose(op, sessionId, ledgerId, origin, config.model, tool.name, plan.targetId, plan.fingerprint)
            if (RecordToolProtocol.requiresConfirmation(tool.name)) {
                pending = plan
                onPending(plan)
                review() // Open the final preview directly: only one confirmation button is needed.
            } else {
                val result = engine.execute(plan, op)
                continueAfterExecution(plan, result)
            }
        } catch (error: Exception) {
            // A rejected suggestion never reaches a write or a provider continuation.
            try {
                if (audit.state(op) == null) audit.propose(op, sessionId, ledgerId, origin, config.model, tool.name, null, "")
                audit.finish(op, "failed")
            } catch (_: Exception) { /* Failure text contains no database/provider details. */ }
            val message = when (error) {
                is AiRecordEngine.ArchivedEditAssetException -> context.getString(R.string.record_edit_archived_asset)
                is AiRecordEngine.RecordDeleteBlockedException ->
                    context.recordDeletionBlockedMessage(error.reason)
                else -> context.getString(R.string.ai_record_invalid)
            }
            finish(message, isError = true)
        }
    }

    fun review() {
        val plan = pending ?: return
        if (!validScope() || engine.isExpired(plan)) { expire(); return }
        if (dialog?.isShowing == true) return
        val disclosure = context.getString(R.string.ai_record_disclosure, origin, config.model)
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(plan.title)
            .setMessage(plan.details + "\n\n" + disclosure)
            .setNegativeButton(R.string.ai_record_reject) { _, _ -> reject() }
            .setPositiveButton(R.string.ai_record_confirm) { _, _ -> confirm(plan) }
            .setOnCancelListener { reject() }
            .show()
    }

    private fun confirm(plan: AiRecordEngine.Plan) {
        if (pending !== plan || !active) return
        if (!validScope() || engine.isExpired(plan)) { expire(); return }
        val op = operationId ?: return
        pending = null // Consume before any SQLite operation: double clicks cannot execute twice.
        dialog?.dismiss()
        dialog = null
        onPending(null)
        try {
            check(audit.recordConfirmation(op))
            val result = engine.execute(plan, op)
            writeCount++
            continueAfterExecution(plan, result)
        } catch (error: Exception) {
            audit.finish(op, "failed")
            val message = when (error) {
                is AiRecordEngine.ArchivedEditAssetException -> context.getString(R.string.record_edit_archived_asset)
                is AiRecordEngine.RecordDeleteBlockedException ->
                    context.recordDeletionBlockedMessage(error.reason)
                else -> context.getString(R.string.ai_record_changed_or_failed)
            }
            finish(message, isError = true)
        }
    }

    private fun continueAfterExecution(plan: AiRecordEngine.Plan, result: JSONObject) {
        val receipt = engine.receipt(plan, result)
        operationId = null
        recordReceipt(receipt)
        messages.put(RecordToolProtocol.assistantCall(plan.call))
        messages.put(RecordToolProtocol.toolResult(plan.call, result))
        request()
    }

    private fun recordReceipt(receipt: AiRecordEngine.Receipt) {
        val firstBillRead = receipt.billScope != null && receipts.none { it.billScope != null }
        receipts.add(receipt)
        if (!adviceRequested || writeCount > 0) {
            onLocalResult(receipts.joinToString("\n\n") { it.text })
        } else if (firstBillRead) {
            onLocalResult(context.getString(R.string.ai_record_preparing_advice))
        }
    }

    fun reject() {
        if (!active) return
        operationId?.let { audit.finish(it, "rejected") }
        finish(context.getString(R.string.ai_record_rejected), isError = true)
    }

    private fun expire() {
        operationId?.let { audit.finish(it, "expired") }
        finish(context.getString(R.string.ai_record_expired), isError = true)
    }

    fun cancel() {
        if (!active) return
        try {
            operationId?.let { audit.finish(it, "cancelled") }
        } finally {
            finish(context.getString(R.string.agent_error_cancelled), isError = true)
        }
    }

    /** Save completed local work before invalidating callbacks, including when the ledger has just changed. */
    fun stoppedResult(): Completion? = if (receipts.isEmpty()) null else
        completion(context.getString(R.string.agent_error_cancelled), isError = true)

    private fun finish(reply: String, isError: Boolean = false) {
        if (!active) return
        active = false
        call?.cancel()
        call = null
        pending = null
        dialog?.dismiss()
        dialog = null
        onPending(null)
        db.close()
        onComplete(completion(reply, isError))
    }

    private fun completion(reply: String, isError: Boolean): Completion {
        val receiptText = receipts.joinToString("\n\n") { it.text }
        val pages = receipts.mapNotNull { it.page }
        val analysis = if (adviceRequested && writeCount == 0 && pages.isNotEmpty()) {
            val coverage = AiRecordCoverage.assess(requestedPeriods, pages.map { it.coveragePage() })
            val scopes = receipts.mapNotNull { it.billScope }.joinToString("\n\n")
            val partialScope = if (coverage.partial) coverageScope(pages) else null
            AiChatAnalysis(receiptText.length, scopes, coverage.partial, partialScope)
        } else null
        val body = when {
            isError && analysis != null -> context.getString(R.string.ai_record_analysis_incomplete) + "\n\n" + reply
            isError && receiptText.isNotEmpty() -> context.getString(R.string.ai_record_followup_failed) + "\n\n" + reply
            !isError && !adviceRequested && writeCount == 0 -> context.getString(R.string.ai_record_no_writes) + "\n\n" + reply
            else -> reply
        }
        val content = if (receiptText.isEmpty()) body else "$receiptText\n\n$body"
        return Completion(content, isError, analysis)
    }

    /** Concise actual effective date/filter scope; not a period total or any account data. */
    private fun coverageScope(pages: List<AiRecordEngine.QueryPage>): String {
        val noLimit = context.getString(R.string.ai_record_no_date_limit)
        return pages.map { it.key.copy(after = null) }.distinct().joinToString("\n") { key ->
            buildList {
                add(context.getString(R.string.ai_record_date_range, key.start ?: noLimit, key.end ?: noLimit))
                key.keyword?.let { add(context.getString(R.string.ai_record_keyword, it)) }
                key.categoryId?.let { add(context.getString(R.string.ai_record_category_id, it)) }
            }.joinToString(" · ")
        }
    }
}
