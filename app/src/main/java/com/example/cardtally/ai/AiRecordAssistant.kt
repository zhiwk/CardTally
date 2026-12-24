package com.example.cardtally.ai

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.cardtally.R
import com.example.cardtally.adapter.AiRecordPreviewRenderer
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.AiChatAnalysis
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiLocalNotice
import com.example.cardtally.model.AiToolCard
import com.example.cardtally.model.AiToolCardType
import com.example.cardtally.model.AiToolStatus
import com.example.cardtally.network.AiThinkingProfiles
import com.example.cardtally.network.MiniMaxChatResult
import com.example.cardtally.network.MiniMaxConfig
import com.example.cardtally.network.MiniMaxErrorType
import com.example.cardtally.network.MiniMaxRequestHandle
import com.example.cardtally.util.AiAssistantSettingsHelper
import com.example.cardtally.util.CategorySheetUi
import com.example.cardtally.util.LedgerSession
import com.example.cardtally.util.recordDeletionBlockedMessage
import com.google.android.material.bottomsheet.BottomSheetDialog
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
    private val onCardsChanged: (String, List<AiToolCard>) -> Unit,
    private val errorText: (MiniMaxChatResult.Failure) -> String,
    private val onComplete: (Completion) -> Unit,
    private val transport: RecordToolTransport = OkHttpRecordToolTransport(),
    private val clarificationFollowUp: Boolean = false
) {
    data class Completion(
        val content: String,
        val isError: Boolean,
        val analysis: AiChatAnalysis? = null,
        val toolCards: List<AiToolCard> = emptyList(),
        val transcriptPrefixLength: Int? = null,
        val localNotice: AiLocalNotice? = null,
        val clarification: com.example.cardtally.model.AiClarificationCard? = null,
        val collapseProcess: Boolean = false,
        val explicitReplyRequest: Boolean = false
    )

    private val db = DatabaseHelper(context, ledgerId)
    private val engine = AiRecordEngine(context, db)
    private val audit get() = AiRecordAuditStore(db.writableDatabase)
    private val main = Handler(Looper.getMainLooper())
    private val messages = JSONArray()
    private var active = true
    private var call: RecordToolCallHandle? = null
    private var pending: AiRecordEngine.Plan? = null
    private var pendingReasoningContent: String? = null
    private var operationId: String? = null
    private var dialog: BottomSheetDialog? = null
    private var steps = 0
    private var toolCalls = 0
    private var writeCount = 0
    private var adviceRequested = false
    private var explicitReplyRequest = false
    private var requestedPeriods: List<AiRecordCoverage.Period> = emptyList()
    private var clarificationIntent = false
    private var localPaymentHint: String? = null
    private var forceApproximateAmount = false
    private val allowedCategoryIds = mutableSetOf<Long>()
    private val allowedAssetIds = mutableSetOf<Long>()
    private val receipts = mutableListOf<AiRecordEngine.Receipt>()
    private val origin = config.requestUrl.toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}:${it.port}" }.orEmpty()

    fun start(content: String, history: List<AiChatMessage> = emptyList()): MiniMaxRequestHandle {
        audit.expireUnfinished()
        val handle = MiniMaxRequestHandle { cancel() }
        if (!validScope()) { cancel(); return handle }
        val today = db.getCurrentDate()
        adviceRequested = AiRecordAdvice.matches(content)
        explicitReplyRequest = adviceRequested || AiRecordAdvice.requestsExplicitReply(content)
        requestedPeriods = if (adviceRequested) AiRecordCoverage.requestedPeriods(content, today) else emptyList()
        val continuation = clarificationFollowUp && !adviceRequested
        clarificationIntent = !adviceRequested && (clarificationFollowUp ||
            RecordClarificationProtocol.isSingleCreateIntent(content))
        localPaymentHint = RecordClarificationProtocol.paymentChannelHint(content)
        forceApproximateAmount = RecordClarificationProtocol.hasApproximateWording(content)
        val approvedHistory = AiSessionContext.history(history, sessionId,
            (AiSessionContext.MAX_CHARACTERS - content.length).coerceAtLeast(0),
            AiSessionContext.MAX_MESSAGES - 1)
        val flattenHistory = approvedHistory.isNotEmpty() && AiThinkingProfiles.requiresDeepSeekToolThinking(
            config.model, config.requestUrl, config.thinkingEffort
        )
        messages.put(RecordToolProtocol.systemMessage(
            today,
            requestedRanges = requestedPeriods.map { "${it.start} through ${it.end}" },
            readOnlyHistoryContext = flattenHistory,
            clarificationContinuation = continuation
        ))
        RecordToolProtocol.appendToolUserContext(messages, approvedHistory, content, flattenHistory)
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
        if (++steps > 12) {
            finish(
                context.getString(R.string.ai_record_step_limit), isError = true,
                status = AiToolStatus.FAILED, followUpFailed = receipts.isNotEmpty()
            )
            return
        }
        try {
            call = transport.send(config, messages, allowWrites = writeCount == 0) { result -> main.post {
                if (!active) return@post
                call = null
                if (!validScope()) { cancel(); return@post }
                when (result) {
                    is RecordToolClient.Result.Failure -> finish(
                        toolFailure(result), isError = true,
                        status = AiToolStatus.FAILED, followUpFailed = receipts.isNotEmpty()
                    )
                    is RecordToolClient.Result.Success -> {
                        val tools = result.reply.calls
                        if (tools.isEmpty()) {
                            handlePlainReply(result.reply.text)
                        } else if (toolCalls + tools.size > 12) {
                            finish(
                                context.getString(R.string.ai_record_step_limit), isError = true,
                                status = AiToolStatus.FAILED, followUpFailed = receipts.isNotEmpty()
                            )
                        } else {
                            toolCalls += tools.size
                            if (tools.size == 1) propose(tools.single(), result.reply.reasoningContent)
                            else processBatch(tools, result.reply.reasoningContent)
                        }
                    }
                }
            } }
        } catch (_: IllegalArgumentException) {
            finish(
                errorText(MiniMaxChatResult.Failure(MiniMaxErrorType.INVALID_CONFIG)), isError = true,
                status = AiToolStatus.FAILED, followUpFailed = receipts.isNotEmpty()
            )
        }
    }

    private fun handlePlainReply(rawText: String) {
        // Only a new-record clarification/fallback turn folds intermediate reads here. Explicit
        // queries/get_record stay direct; advice keeps its analysis/answer path without nesting.
        val collapse = clarificationIntent && !adviceRequested && receipts.isNotEmpty()
        if (clarificationIntent) {
            val parsed = RecordClarificationProtocol.parse(rawText)
            val draft = parsed.draft
            when {
                parsed.hadMarker && writeCount > 0 -> finish(
                    context.getString(R.string.ai_record_write_finished), isError = true,
                    status = AiToolStatus.FAILED,
                    localNotice = AiLocalNotice.WRITE_ALREADY_COMPLETED,
                    collapseProcess = collapse
                )
                parsed.hadMarker && !parsed.malformed && draft != null -> {
                    val card = try {
                        AiRecordClarificationFactory.createCard(
                            db, ledgerId, sessionId, draft,
                            allowedCategoryIds = allowedCategoryIds,
                            allowedAssetIds = allowedAssetIds,
                            paymentChannelHint = localPaymentHint,
                            forceApproximateAmount = forceApproximateAmount
                        )
                    } catch (_: Exception) {
                        null
                    }
                    if (card != null) {
                        finish(parsed.visibleText, clarification = card, collapseProcess = collapse)
                    } else {
                        finish(
                            context.getString(R.string.ai_clarification_invalid),
                            isError = true, status = AiToolStatus.FAILED,
                            collapseProcess = collapse
                        )
                    }
                }
                parsed.hadMarker -> finish(
                    context.getString(R.string.ai_clarification_invalid),
                    isError = true, status = AiToolStatus.FAILED,
                    collapseProcess = collapse
                )
                else -> finish(rawText, collapseProcess = collapse)
            }
            return
        }
        // Non-intent turns never parse JSON or create a card; only the unique marker is stripped.
        // They also never collapse native query/get_record results into a process fold.
        val stripped = RecordClarificationProtocol.stripExplicitMarkerIfPresent(rawText)
        if (stripped != null) {
            if (stripped.isBlank()) {
                finish(
                    context.getString(R.string.ai_clarification_invalid),
                    isError = true, status = AiToolStatus.FAILED
                )
            } else {
                finish(stripped)
            }
        } else {
            finish(rawText)
        }
    }

    private fun recordToolResultIds(call: RecordToolProtocol.Call, result: JSONObject) {
        when (call.name) {
            "record_options" -> {
                result.optJSONArray("assets")?.let { array ->
                    for (index in 0 until array.length()) {
                        optPositiveLong(array.optJSONObject(index), "id")?.let(allowedAssetIds::add)
                    }
                }
                result.optJSONArray("categories")?.let { array ->
                    for (index in 0 until array.length()) {
                        optPositiveLong(array.optJSONObject(index), "id")?.let(allowedCategoryIds::add)
                    }
                }
            }
            "query_records" -> {
                result.optJSONArray("records")?.let { array ->
                    for (index in 0 until array.length()) {
                        collectRecordIds(array.optJSONObject(index))
                    }
                }
            }
            "get_record" -> collectRecordIds(result.optJSONObject("record"))
        }
    }

    private fun collectRecordIds(record: JSONObject?) {
        if (record == null) return
        optPositiveLong(record, "category_id")?.let(allowedCategoryIds::add)
        optPositiveLong(record, "asset_id")?.let(allowedAssetIds::add)
        optPositiveLong(record, "destination_asset_id")?.let(allowedAssetIds::add)
    }

    private fun optPositiveLong(obj: JSONObject?, key: String): Long? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        val value = obj.opt(key) as? Number ?: return null
        val double = value.toDouble()
        if (!double.isFinite() || double != double.toLong().toDouble()) return null
        return double.toLong().takeIf { it > 0L }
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
    private fun processBatch(tools: List<RecordToolProtocol.Call>, responseReasoning: String? = null) {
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
                val execution = engine.executeWithReceipt(plan, op)
                val result = execution.result
                recordToolResultIds(plan.call, result)
                results[plan.call.id] = result
                val receipt = engine.receipt(plan, result, execution.card)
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
            messages.put(RecordToolProtocol.assistantCalls(tools, replayReasoning(responseReasoning)))
            tools.forEach { messages.put(RecordToolProtocol.toolResult(it, results.getValue(it.id))) }
            request()
        } catch (_: Exception) {
            try { operationId?.let { audit.finish(it, "failed") } } catch (_: Exception) { }
            finish(context.getString(R.string.ai_record_invalid), isError = true, status = AiToolStatus.FAILED)
        }
    }

    private fun shouldConvertCreateToClarification(tool: RecordToolProtocol.Call): Boolean =
        tool.name == "create_record" &&
            clarificationIntent && !adviceRequested &&
            (forceApproximateAmount || localPaymentHint != null)

    private fun propose(tool: RecordToolProtocol.Call, responseReasoning: String? = null) {
        if (RecordToolProtocol.requiresConfirmation(tool.name) && writeCount > 0) {
            finish(
                context.getString(R.string.ai_record_write_finished), isError = true,
                status = AiToolStatus.FAILED, localNotice = AiLocalNotice.WRITE_ALREADY_COMPLETED
            )
            return
        }
        val op = UUID.randomUUID().toString()
        operationId = op
        try {
            if (shouldConvertCreateToClarification(tool)) {
                val args = JSONObject(tool.arguments)
                val draft = RecordClarificationProtocol.draftFromCreateArguments(args)
                if (draft != null) {
                    // An unexecuted write suggestion follows the deferred-write audit rule:
                    // failed terminal, no confirmation time, raw arguments or target snapshot.
                    audit.propose(op, sessionId, ledgerId, origin, config.model, tool.name, null, "")
                    audit.finish(op, "failed")
                    operationId = null
                    val card = try {
                        AiRecordClarificationFactory.createCard(
                            db, ledgerId, sessionId, draft,
                            allowedCategoryIds = allowedCategoryIds,
                            allowedAssetIds = allowedAssetIds,
                            paymentChannelHint = localPaymentHint,
                            forceApproximateAmount = forceApproximateAmount
                        )
                    } catch (_: Exception) {
                        null
                    }
                    if (card != null) {
                        finish("", clarification = card, collapseProcess = receipts.isNotEmpty())
                    } else {
                        finish(
                            context.getString(R.string.ai_clarification_invalid),
                            isError = true, status = AiToolStatus.FAILED,
                            collapseProcess = receipts.isNotEmpty()
                        )
                    }
                    return
                }
            }
            val plan = engine.prepare(tool)
            audit.propose(op, sessionId, ledgerId, origin, config.model, tool.name, plan.targetId, plan.fingerprint)
            if (RecordToolProtocol.requiresConfirmation(tool.name)) {
                pending = plan
                pendingReasoningContent = replayReasoning(responseReasoning)
                onPending(plan)
                review() // Open the final preview directly: only one confirmation button is needed.
            } else {
                val execution = engine.executeWithReceipt(plan, op)
                recordToolResultIds(plan.call, execution.result)
                continueAfterExecution(plan, execution.result, execution.card, responseReasoning)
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
            finish(message, isError = true, status = AiToolStatus.FAILED)
        }
    }

    fun review() {
        val plan = pending ?: return
        if (!validScope() || engine.isExpired(plan)) { expire(); return }
        if (dialog?.isShowing == true) return
        if (plan.preview == null) { expire(); return }
        val sheet = BottomSheetDialog(context)
        val sheetView = LayoutInflater.from(context)
            .inflate(R.layout.bottom_sheet_ai_record_preview, null, false)
        AiRecordPreviewRenderer.bind(sheetView, plan, origin, config.model)
        sheet.setContentView(sheetView)
        sheet.setOnCancelListener { if (dialog === sheet) reject() }
        sheet.setOnDismissListener {
            if (dialog === sheet && active && pending === plan) reject()
        }
        sheetView.findViewById<View>(R.id.button_ai_record_cancel).setOnClickListener {
            sheet.cancel()
        }
        sheetView.findViewById<View>(R.id.button_ai_record_confirm).setOnClickListener {
            confirm(plan)
        }
        dialog = sheet
        sheet.show()
        CategorySheetUi.configure(sheet, sheetView)
        val baseBottom = sheetView.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(sheetView) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.ime()
            )
            val bottom = baseBottom + bars.bottom
            if (view.paddingBottom != bottom) {
                view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, bottom)
            }
            insets
        }
        ViewCompat.requestApplyInsets(sheetView)
    }

    private fun confirm(plan: AiRecordEngine.Plan) {
        if (pending !== plan || !active) return
        if (!validScope() || engine.isExpired(plan)) { expire(); return }
        val op = operationId ?: return
        pending = null // Consume before any SQLite operation: double clicks cannot execute twice.
        val responseReasoning = pendingReasoningContent
        pendingReasoningContent = null
        dialog?.dismiss()
        dialog = null
        onPending(null)
        try {
            check(audit.recordConfirmation(op))
            val execution = engine.executeWithReceipt(plan, op)
            writeCount++
            continueAfterExecution(plan, execution.result, execution.card, responseReasoning)
        } catch (error: Exception) {
            audit.finish(op, "failed")
            val message = when (error) {
                is AiRecordEngine.ArchivedEditAssetException -> context.getString(R.string.record_edit_archived_asset)
                is AiRecordEngine.RecordDeleteBlockedException ->
                    context.recordDeletionBlockedMessage(error.reason)
                else -> context.getString(R.string.ai_record_changed_or_failed)
            }
            finish(message, isError = true, status = AiToolStatus.FAILED)
        }
    }

    private fun continueAfterExecution(
        plan: AiRecordEngine.Plan,
        result: JSONObject,
        card: AiToolCard?,
        responseReasoning: String? = null
    ) {
        val receipt = engine.receipt(plan, result, card)
        operationId = null
        recordReceipt(receipt)
        messages.put(RecordToolProtocol.assistantCall(plan.call, replayReasoning(responseReasoning)))
        messages.put(RecordToolProtocol.toolResult(plan.call, result))
        request()
    }

    /** Replay only the current tool-chain reasoning where the official protocol requires it. */
    private fun replayReasoning(reasoningContent: String?): String? {
        val value = reasoningContent?.takeIf { it.isNotBlank() } ?: return null
        return if (AiThinkingProfiles.requiresDeepSeekToolThinking(
                config.model, config.requestUrl, config.thinkingEffort
            )) value else null
    }

    private fun recordReceipt(receipt: AiRecordEngine.Receipt) {
        val adjusted = if (receipt.card?.type == AiToolCardType.QUERY && receipt.card.query != null) {
            receipt.copy(card = receipt.card.copy(
                query = receipt.card.query.copy(explicitDetails = !adviceRequested)
            ))
        } else receipt
        val firstBillRead = adjusted.billScope != null && receipts.none { it.billScope != null }
        receipts.add(adjusted)
        try {
            onCardsChanged(receipts.joinToString("\n\n") { it.text }, receipts.mapNotNull { it.card })
        } catch (_: Exception) {
            // UI persistence/rendering failure never changes an already committed operation.
        }
        if (adviceRequested && writeCount == 0 && firstBillRead) {
            try {
                onLocalResult(context.getString(R.string.ai_record_preparing_advice))
            } catch (_: Exception) { }
        }
    }

    fun reject() {
        if (!active) return
        operationId?.let { audit.finish(it, "rejected") }
        finish(context.getString(R.string.ai_record_rejected), isError = true, status = AiToolStatus.REJECTED)
    }

    private fun expire() {
        operationId?.let { audit.finish(it, "expired") }
        finish(context.getString(R.string.ai_record_expired), isError = true, status = AiToolStatus.EXPIRED)
    }

    fun cancel() {
        if (!active) return
        try {
            operationId?.let { audit.finish(it, "cancelled") }
        } finally {
            finish(context.getString(R.string.agent_error_cancelled), isError = true, status = AiToolStatus.CANCELLED)
        }
    }

    /** Save completed local work before invalidating callbacks, including when the ledger has just changed. */
    fun stoppedResult(): Completion? = if (receipts.isEmpty()) null else
        completion(context.getString(R.string.agent_error_cancelled), isError = true,
            terminalStatus = AiToolStatus.CANCELLED, followUpFailed = true)

    private fun finish(
        reply: String,
        isError: Boolean = false,
        status: AiToolStatus? = null,
        followUpFailed: Boolean = false,
        localNotice: AiLocalNotice? = null,
        clarification: com.example.cardtally.model.AiClarificationCard? = null,
        collapseProcess: Boolean = false
    ) {
        if (!active) return
        active = false
        call?.cancel()
        call = null
        pending = null
        pendingReasoningContent = null
        dialog?.dismiss()
        dialog = null
        onPending(null)
        db.close()
        onComplete(completion(
            reply, isError, status, followUpFailed, localNotice, clarification, collapseProcess
        ))
    }

    private fun completion(
        reply: String,
        isError: Boolean,
        terminalStatus: AiToolStatus? = null,
        followUpFailed: Boolean = false,
        localNotice: AiLocalNotice? = null,
        clarification: com.example.cardtally.model.AiClarificationCard? = null,
        collapseProcess: Boolean = false
    ): Completion {
        val receiptText = receipts.joinToString("\n\n") { it.text }
        val cards = receipts.mapNotNull { it.card }.toMutableList().apply {
            if (terminalStatus != null) add(AiToolCard(type = AiToolCardType.STATUS, status = terminalStatus))
        }
        val pages = receipts.mapNotNull { it.page }
        val analysis = if (adviceRequested && writeCount == 0 && pages.isNotEmpty()) {
            val coverage = AiRecordCoverage.assess(requestedPeriods, pages.map { it.coveragePage() })
            val scopes = receipts.mapNotNull { it.billScope }.joinToString("\n\n")
            val partialScope = if (coverage.partial) coverageScope(pages) else null
            AiChatAnalysis(receiptText.length, scopes, coverage.partial, partialScope)
        } else null
        val resolvedNotice = localNotice ?: when {
            followUpFailed && analysis != null -> AiLocalNotice.ANALYSIS_INCOMPLETE
            followUpFailed && receiptText.isNotEmpty() -> AiLocalNotice.FOLLOWUP_FAILED
            else -> null
        }
        val body = when {
            followUpFailed && analysis != null ->
                context.getString(R.string.ai_record_analysis_incomplete) + "\n\n" + reply
            followUpFailed && receiptText.isNotEmpty() ->
                context.getString(R.string.ai_record_followup_failed) + "\n\n" + reply
            !isError && !adviceRequested && writeCount == 0 ->
                context.getString(R.string.ai_record_no_writes) + "\n\n" + reply
            else -> reply
        }
        // Keep the existing local-notice transcript for history/context boundaries; display
        // renders those local notices as native status instead of model text.
        val content = if (receiptText.isEmpty()) body else "$receiptText\n\n$body"
        return Completion(
            content = content,
            isError = isError,
            analysis = analysis,
            toolCards = cards,
            transcriptPrefixLength = if (receiptText.isEmpty()) null else receiptText.length,
            localNotice = resolvedNotice,
            clarification = clarification,
            collapseProcess = collapseProcess,
            explicitReplyRequest = explicitReplyRequest
        )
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
