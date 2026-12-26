package com.example.cardtally.ai

import android.content.Context
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.cardtally.R
import com.example.cardtally.adapter.AiRecordPreviewRenderer
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.AiChatAnalysis
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiClarificationCard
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
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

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
    private val clarificationFollowUp: Boolean = false,
    private val priorClarificationCard: AiClarificationCard? = null,
    private val priorClarificationUserText: String? = null,
    private val onEditCreateProposal: (
        AiRecordEngine.Plan,
        View,
        () -> Boolean,
        (RecordToolProtocol.Call) -> Boolean,
        () -> Unit,
        () -> Unit
    ) -> Unit = { _, _, _, _, _, restorePreview -> restorePreview() }
) {
    private data class EffectiveAnalysisScope(
        val categoryIds: List<Long>,
        val categoryPaths: Map<Long, String>,
        val assetNames: Map<Long, String>
    )

    internal companion object {
        @Volatile var analysisWorkerTestHook: (() -> Unit)? = null
    }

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
    private val continuationPriorCard = if (clarificationFollowUp) priorClarificationCard else null
    private val continuationPriorUserText = if (clarificationFollowUp) priorClarificationUserText else null
    private val engine = AiRecordEngine(context, db)
    private val audit get() = AiRecordAuditStore(db.writableDatabase)
    private val main = Handler(Looper.getMainLooper())
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val messages = JSONArray()
    private var active = true
    private var call: RecordToolCallHandle? = null
    private var analysisFuture: Future<*>? = null
    private var analysisCancellationSignal: CancellationSignal? = null
    private var pending: AiRecordEngine.Plan? = null
    private var pendingWireCall: RecordToolProtocol.Call? = null
    private var pendingReasoningContent: String? = null
    private var pendingLocallyEdited = false
    private var operationId: String? = null
    private var dialog: BottomSheetDialog? = null
    private var steps = 0
    private var toolCalls = 0
    private var writeCount = 0
    private var adviceRequested = false
    private var explicitReplyRequest = false
    private var structuredQueryRequired = false
    private var structuredIntent: AiRecordAnalysis.UserIntent? = null
    private var mealCategoryScopeRequired = false
    private var aggregateQueryCount = 0
    private var aggregateQueryExecuted = false
    private var aggregateQueryComplete = true
    private var currentUserRequest = ""
    private var requestedPeriods: List<AiRecordCoverage.Period> = emptyList()
    private var clarificationIntent = false
    private var localPaymentHint: String? = null
    private var forceApproximateAmount = false
    private var localDirectory: AiRecordLocalDirectory? = null
    private var directoryPayload: String? = null
    private var directorySelectionNeedsClarification = false
    private val allowedCategoryIds = mutableSetOf<Long>()
    private val allowedAssetIds = mutableSetOf<Long>()
    private val allowedAssetNames = mutableMapOf<Long, String>()
    private val receipts = mutableListOf<AiRecordEngine.Receipt>()
    private val origin = config.requestUrl.toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}:${it.port}" }.orEmpty()

    fun start(content: String, history: List<AiChatMessage> = emptyList()): MiniMaxRequestHandle {
        audit.expireUnfinished()
        val handle = MiniMaxRequestHandle { cancel() }
        if (!validScope()) { cancel(); return handle }
        val today = db.getCurrentDate()
        adviceRequested = AiRecordAdvice.matches(content)
        currentUserRequest = content
        structuredQueryRequired = AiRecordAdvice.requiresStructuredQuery(content)
        structuredIntent = if (structuredQueryRequired) {
            AiRecordAnalysis.deriveUserIntent(content, today)
        } else null
        mealCategoryScopeRequired = AiRecordAnalysis.requiresMealScope(content)
        aggregateQueryCount = 0
        aggregateQueryExecuted = false
        aggregateQueryComplete = true
        explicitReplyRequest = adviceRequested || AiRecordAdvice.requestsExplicitReply(content)
        if (structuredQueryRequired && structuredIntent == null) {
            finish(
                context.getString(R.string.ai_aggregate_clarify_scope),
                status = AiToolStatus.INFO
            )
            return handle
        }
        requestedPeriods = if (adviceRequested) AiRecordCoverage.requestedPeriods(content, today) else emptyList()
        val continuation = clarificationFollowUp && !adviceRequested
        clarificationIntent = !adviceRequested && (clarificationFollowUp ||
            RecordClarificationProtocol.isSingleCreateIntent(content))
        localPaymentHint = RecordClarificationProtocol.paymentChannelHint(content)
        forceApproximateAmount = RecordClarificationProtocol.hasApproximateWording(content)
        localDirectory = null
        directoryPayload = null
        directorySelectionNeedsClarification = false
        val candidateDirectory = if (clarificationIntent) AiRecordLocalDirectory.current(db) else null
        if (candidateDirectory != null &&
            AiAssistantSettingsHelper.textDirectoryConsentDecision(
                context, config, ledgerId, candidateDirectory.scopeFingerprint()
            ) == true
        ) {
            val candidate = candidateDirectory
            val payload = candidate.payload()
            val contextBudget = minOf(4_000, AiAssistantSettingsHelper.getContextSettings(context).windowTokens / 4)
            if (AiContextPolicy.estimateTokens(payload) <= contextBudget) {
                localDirectory = candidate
                directoryPayload = payload
                allowedCategoryIds.addAll(candidate.categories().map { it.id })
                allowedAssetIds.addAll(candidate.accounts().map { it.id })
                candidate.accounts().forEach { allowedAssetNames[it.id] = it.name }
            } else {
                onLocalResult(context.getString(R.string.ai_record_directory_too_large))
            }
        }
        val persona = AiAssistantSettingsHelper.getEffectiveAssistantPrompt(context)
        val requestedRanges = requestedPeriods.map { "${it.start} through ${it.end}" }
        val fixedOverhead = AiContextPolicy.estimateTokens(
            RecordToolProtocol.systemMessage(
                today,
                requestedRanges = requestedRanges,
                readOnlyHistoryContext = true,
                clarificationContinuation = continuation,
                personaPrompt = persona,
                temporaryDirectoryIds = localDirectory != null
            ).getString("content")
        ) + AiContextPolicy.estimateTokens(RecordToolProtocol.tools().toString()) +
            AiContextPolicy.OVERHEAD_MARGIN_TOKENS
        val currentInputTokens = AiContextPolicy.estimateTokens(content) +
            (directoryPayload?.let { AiContextPolicy.estimateTokens(it) } ?: 0)
        val contextPlan = AiContextPolicy.resolve(
            AiAssistantSettingsHelper.getContextSettings(context),
            fixedOverhead,
            currentInputTokens
        )
        val approvedHistory = AiSessionContext.history(
            history,
            sessionId,
            Int.MAX_VALUE,
            Int.MAX_VALUE,
            AiHistoryCompression(contextPlan, currentInputTokens)
        )
        val flattenHistory = approvedHistory.isNotEmpty() && AiThinkingProfiles.requiresDeepSeekToolThinking(
            config.model, config.requestUrl, config.thinkingEffort
        )
        messages.put(RecordToolProtocol.systemMessage(
            today,
            requestedRanges = requestedRanges,
            readOnlyHistoryContext = flattenHistory,
            clarificationContinuation = continuation,
            personaPrompt = persona,
            temporaryDirectoryIds = localDirectory != null
        ))
        RecordToolProtocol.appendToolUserContext(
            messages, approvedHistory, content, flattenHistory, directoryPayload
        )
        if (adviceRequested) onLocalResult(context.getString(R.string.ai_record_analyzing))
        request()
        return handle
    }

    private fun validScope(): Boolean = active &&
        AiAssistantSettingsHelper.getRecordToolsEnabled(context) &&
        AiAssistantSettingsHelper.getMiniMaxConfig(context) == config &&
        LedgerSession.getCurrentId(context) == ledgerId &&
        (localDirectory == null ||
            (AiAssistantSettingsHelper.textDirectoryConsentDecision(
                context, config, ledgerId, localDirectory?.scopeFingerprint().orEmpty()
            ) == true &&
                localDirectory?.stillCurrent(db) == true)) &&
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
            call = transport.send(
                config,
                messages,
                allowWrites = writeCount == 0 && !structuredQueryRequired,
                allowRecordRows = !structuredQueryRequired,
                allowAggregate = structuredIntent != null && aggregateQueryCount == 0,
                allowRecordOptions = !structuredQueryRequired
            ) { result -> main.post {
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
        val collapse = (
            clarificationIntent ||
                structuredQueryRequired
            ) && receipts.isNotEmpty()
        if (structuredQueryRequired && aggregateQueryCount == 0) {
            if (isClarificationQuestion(rawText)) {
                finish(rawText, status = AiToolStatus.INFO, collapseProcess = receipts.isNotEmpty())
            } else {
                finish(
                    context.getString(R.string.ai_aggregate_unavailable),
                    isError = true, status = AiToolStatus.FAILED,
                    collapseProcess = receipts.isNotEmpty()
                )
            }
            return
        }
        if (structuredQueryRequired && aggregateQueryExecuted &&
            !aggregateQueryComplete
        ) {
            // Do not allow generated prose to overstate a capped scan or truncated ties.
            finish("", collapseProcess = collapse)
            return
        }
        if (structuredQueryRequired && aggregateQueryExecuted &&
            !adviceRequested &&
            !AiRecordAdvice.requestsExplanation(currentUserRequest)
        ) {
            // The native aggregate card is the authoritative answer; do not duplicate its
            // numbers or hit rows as a second model-authored transcript.
            finish("", collapseProcess = collapse)
            return
        }
        if (clarificationIntent) {
            val parsed = RecordClarificationProtocol.parse(rawText)
            val draft = parsed.draft?.let(::mapDirectoryDraft)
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
                            forceApproximateAmount = forceApproximateAmount,
                            rawUserText = currentUserRequest,
                            priorCard = continuationPriorCard,
                            priorUserText = continuationPriorUserText,
                            explicitDirectoryAssetIds = localDirectory?.accounts()
                                ?.mapTo(mutableSetOf()) { it.id }.orEmpty()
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
                        array.optJSONObject(index)?.let { asset ->
                            optPositiveLong(asset, "id")?.let { id ->
                                allowedAssetIds.add(id)
                                asset.optString("name").takeIf { it.isNotBlank() }
                                    ?.let { allowedAssetNames[id] = it }
                            }
                        }
                    }
                }
                result.optJSONArray("categories")?.let { array ->
                    for (index in 0 until array.length()) {
                        val category = array.optJSONObject(index)
                        optPositiveLong(category, "id")?.let(allowedCategoryIds::add)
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

    private fun isClarificationQuestion(text: String): Boolean =
        text.contains('?') || text.contains('？') ||
            Regex("""请问|请提供|请选择|请说明|需要你确认|please (?:provide|choose|clarify)""",
                RegexOption.IGNORE_CASE).containsMatchIn(text)

    private fun validateStructuredToolSource(call: RecordToolProtocol.Call) {
        if (structuredQueryRequired && call.name == "record_options") {
            throw IllegalArgumentException("record_options is not allowed in structured analytics")
        }
        if (structuredQueryRequired && call.name in RecordToolProtocol.writeNames) {
            throw IllegalArgumentException("structured analytics are read-only")
        }
        if (mealCategoryScopeRequired && call.name == "record_options" &&
            !Regex(
                """分类(?:列表|选项)|账户(?:列表|选项)|资产(?:列表|选项)|可用分类|可用账户|可用资产|list (?:categories|accounts|assets)|(?:category|account|asset) options""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(currentUserRequest)
        ) {
            throw IllegalArgumentException("do not disclose unrelated record options for a local meal scope")
        }
        if (call.name == "analyze_records") {
            require(structuredQueryRequired)
        } else if (!structuredQueryRequired) {
            return
        }
        if (call.name in setOf("query_records", "get_record")) {
            throw IllegalArgumentException("record rows are not requested for this structured query")
        }
        if (call.name != "analyze_records") return
        if (aggregateQueryCount > 0) throw IllegalArgumentException("one aggregate query per turn")
        val request = AiRecordAnalysis.parse(JSONObject(call.arguments))
        val intent = requireNotNull(structuredIntent)
        require(request.operation == intent.operation)
        require(request.measure == intent.measure && request.recordType == intent.recordType)
        require(request.startDate == intent.startDate && request.endDate == intent.endDate)
        require(request.compareStartDate == intent.compareStartDate)
        require(request.compareEndDate == intent.compareEndDate)
        require(request.limit == intent.limit)
        if (request.operation in setOf("top_n", "category_ranking")) {
            require(request.direction == intent.direction)
        }
        val effectiveScope = resolveEffectiveAnalysisScope(request)
        require(request.categoryIds == effectiveScope.categoryIds)
        require(request.assetIds == effectiveScope.assetNames.keys.sorted())
        if (mealCategoryScopeRequired) require(request.measure == "amount" && request.recordType == 0)
        require(request.keyword == null || (
                currentUserRequest.containsExactPhrase(request.keyword) &&
                Regex(
                    """关键词|备注|商户|搜索|只搜|筛选|keyword|note|merchant|search|filter|containing""",
                    RegexOption.IGNORE_CASE
                ).containsMatchIn(currentUserRequest)
            ))
        val keywordCue = Regex(
            """关键词|备注|商户|搜索|只搜|keyword|note|merchant|search|filter""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(currentUserRequest)
        require(!keywordCue || request.keyword != null)
        require(amountBoundsWereRequested(request))
    }

    private fun resolveEffectiveAnalysisScope(
        request: AiRecordAnalysis.Request
    ): EffectiveAnalysisScope {
        val genericCategoryFilterCue = request.operation != "category_ranking" && Regex(
            """(?:只看|仅看|限定|按|在)?\s*(?:分类|category)\s*(?:为|是|下|only|named)?""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(currentUserRequest)
        val rankedCategorySubsetCue = request.operation == "category_ranking" && Regex(
            """(?:categories?\s+(?:in|for|under|within)|(?:in|for|under|within)\s+[^，,。.!?？\n]{1,24}\s+categories?)""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(currentUserRequest)
        val categoryFilterCue = genericCategoryFilterCue || rankedCategorySubsetCue
        val categoryScope = if (mealCategoryScopeRequired) {
            AiRecordAnalysis.resolveMealCategoryScope(db, currentUserRequest)
        } else if (categoryFilterCue) {
            AiRecordAnalysis.resolveNamedCategoryScope(db, currentUserRequest)
        } else null
        require(!categoryFilterCue || categoryScope != null)

        val accountFilterCue = Regex(
            """(?:只看|仅看|限定|来自|从|在)?\s*(?:账户|资产|银行卡|account|asset|card)\s*(?:为|是|下|only|named)?|(?:from|using|via)\s+(?:my\s+)?(?!last\b|this\b|previous\b|current\b|past\b|the\b)[A-Za-z][A-Za-z0-9_-]{1,30}""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(currentUserRequest)
        val optionMatches = allowedAssetNames.filterValues {
            currentUserRequest.containsExactPhrase(it)
        }
        val localAssetMatches = if (accountFilterCue) {
            db.getLedgerAvailableAssets().filter { currentUserRequest.containsExactPhrase(it.name) }
                .associate { it.id to it.name }
        } else emptyMap()
        val accountMatches = optionMatches + localAssetMatches
        require(!accountFilterCue || accountMatches.isNotEmpty())

        return EffectiveAnalysisScope(
            categoryIds = categoryScope?.ids.orEmpty(),
            categoryPaths = categoryScope?.pathsById.orEmpty(),
            assetNames = accountMatches
        )
    }

    /** Store only the fixed tool name/state; never persist rejected arguments or provider text. */
    private fun auditRejectedTool(name: String) {
        val id = UUID.randomUUID().toString()
        audit.propose(id, sessionId, ledgerId, origin, config.model, name, null, "")
        audit.finish(id, "failed")
    }

    private fun String.containsExactPhrase(value: String): Boolean =
        value.isNotBlank() && lowercase(Locale.ROOT).contains(value.lowercase(Locale.ROOT))

    private fun amountBoundsWereRequested(request: AiRecordAnalysis.Request): Boolean {
        val text = currentUserRequest
        val amounts = Regex(
            """(?:¥|￥|RMB\s*)\s*(\d+(?:\.\d{1,2})?)|(\d+(?:\.\d{1,2})?)\s*(?:元|块|yuan|rmb)""",
            RegexOption.IGNORE_CASE
        ).findAll(text).mapNotNull { match ->
            val token = match.groupValues.drop(1).firstOrNull { it.isNotBlank() } ?: return@mapNotNull null
            com.example.cardtally.util.Money.parseYuan(token)
        }.toList()
        val lowerBound = Regex(
            """至少|不低于|at least""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        val upperBound = Regex(
            """最多|不超过|at most""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        val between = Regex(
            """介于|between|from\s+¥?\s*\d""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        if (request.minAmountMinor == null && request.maxAmountMinor == null) {
            return !(lowerBound || upperBound || between)
        }
        if (amounts.isEmpty()) return false
        val expectedMin: Long?
        val expectedMax: Long?
        when {
            (between || lowerBound && upperBound) && amounts.size >= 2 -> {
                expectedMin = amounts[0]
                expectedMax = amounts[1]
            }
            lowerBound && !upperBound && amounts.size == 1 -> {
                expectedMin = amounts.single()
                expectedMax = null
            }
            upperBound && !lowerBound && amounts.size == 1 -> {
                expectedMin = null
                expectedMax = amounts.single()
            }
            else -> return false
        }
        return request.minAmountMinor == expectedMin && request.maxAmountMinor == expectedMax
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
            if (structuredQueryRequired &&
                tools.any { it.name in setOf("record_options", "query_records", "get_record") ||
                    it.name in RecordToolProtocol.writeNames }
            ) {
                tools.filter {
                    it.name in setOf("record_options", "query_records", "get_record") ||
                        it.name in RecordToolProtocol.writeNames
                }.forEach { auditRejectedTool(it.name) }
                finish(
                    context.getString(R.string.ai_aggregate_use_structured),
                    isError = true, status = AiToolStatus.FAILED,
                    collapseProcess = receipts.isNotEmpty()
                )
                return
            }
            require(tools.count { it.name == "analyze_records" } + aggregateQueryCount <= 1)
            tools.forEach { call ->
                if (!structuredQueryRequired && call.name == "analyze_records") {
                    throw IllegalArgumentException("aggregate tool is not enabled for this request")
                }
                if (structuredQueryRequired &&
                    call.name in setOf("record_options", "query_records", "get_record")
                ) {
                    throw IllegalArgumentException("record options/rows are not requested")
                }
            }
            // Validate every read before doing any of them. No batch can create a write preview.
            val deferAggregateUntilSeparateCall =
                tools.size > 1 && tools.any { it.name == "analyze_records" }
            val plans = tools.filter { it.name in RecordToolProtocol.readNames }
                .filterNot {
                    deferAggregateUntilSeparateCall && it.name == "analyze_records"
                }
                .map { engine.prepare(mapDirectoryCall(it)) }
                .sortedBy { if (it.call.name == "record_options") 0 else 1 }
            val results = linkedMapOf<String, JSONObject>()
            if (deferAggregateUntilSeparateCall) {
                tools.filter { it.name == "analyze_records" }.forEach { call ->
                    val op = UUID.randomUUID().toString()
                    operationId = op
                    audit.propose(op, sessionId, ledgerId, origin, config.model, call.name, null, "")
                    audit.finish(op, "failed")
                    operationId = null
                    results[call.id] = JSONObject()
                        .put("success", false)
                        .put("error", "run_aggregate_separately")
                        .put("message", "This bounded local aggregate was not run in a mixed tool batch. Complete any option lookup first, then retry analyze_records alone.")
                }
            }
            for (plan in plans) {
                if (!validScope()) { cancel(); return }
                validateStructuredToolSource(plan.call)
                if (plan.call.name == "analyze_records") aggregateQueryCount++
                val op = UUID.randomUUID().toString()
                operationId = op
                audit.propose(op, sessionId, ledgerId, origin, config.model,
                    plan.call.name, plan.targetId, plan.fingerprint)
                val execution = engine.executeWithReceipt(plan, op)
                val localResult = execution.result
                recordToolResultIds(plan.call, localResult)
                val result = if (plan.call.name == "record_options" && localDirectory != null) {
                    if (localResult.optBoolean("has_more")) {
                        throw IllegalArgumentException("option catalog exceeded safe complete page")
                    }
                    localDirectory!!.replaceOptionsWithTokens(localResult)
                } else localResult
                if (plan.call.name == "analyze_records" && result.optBoolean("success")) {
                    aggregateQueryExecuted = true
                    aggregateQueryComplete = result.optJSONObject("analysis")?.optBoolean("complete") == true
                }
                results[plan.call.id] = result
                val receipt = engine.receipt(plan, localResult, execution.card)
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

    private fun shouldConvertCreateToClarification(tool: RecordToolProtocol.Call): Boolean {
        if (tool.name != "create_record" || !clarificationIntent || adviceRequested) return false
        if (directorySelectionNeedsClarification) return true
        if (continuationPriorCard != null) return true
        if (forceApproximateAmount || localPaymentHint != null) return true
        return transferCreateConflictsWithLocalText(tool)
    }

    private fun mapDirectoryCall(call: RecordToolProtocol.Call): RecordToolProtocol.Call {
        val directory = localDirectory ?: return call
        if (call.name !in RecordToolProtocol.writeNames) return call
        val args = JSONObject(call.arguments)
        val type = args.optInt("type", -1)
        var invalidSelection = false
        if (args.has("category_id") && !args.isNull("category_id")) {
            val category = exactDirectoryToken(args.opt("category_id"))
                ?.let { directory.categoryForToken(it, type.takeIf { value -> value in 0..1 }) }
            if (category == null) {
                args.remove("category_id")
                invalidSelection = true
            } else {
                args.put("category_id", category.id)
            }
        }
        fun mappedAsset(key: String): com.example.cardtally.model.Asset? {
            if (!args.has(key) || args.isNull(key)) return null
            val asset = exactDirectoryToken(args.opt(key))?.let(directory::assetForToken)
            if (asset == null) {
                args.remove(key)
                invalidSelection = true
                return null
            }
            args.put(key, asset.id)
            return asset
        }
        val source = mappedAsset("asset_id")
        val destination = mappedAsset("destination_asset_id")
        val accountEvidenceText = listOfNotNull(continuationPriorUserText, currentUserRequest)
            .joinToString("\n")
        if (type == 2) {
            if (source == null || destination == null ||
                !directory.validTransferEvidence(
                    currentUserRequest, source, destination, continuationPriorUserText
                )
            ) {
                args.remove("asset_id")
                args.remove("destination_asset_id")
                invalidSelection = true
            }
        } else if (type in 0..1 && source != null &&
            !directory.validExpenseOrIncomeAccountEvidence(accountEvidenceText, source, type)
        ) {
            args.put("asset_id", JSONObject.NULL)
            invalidSelection = true
        }
        if (invalidSelection) directorySelectionNeedsClarification = true
        return call.copy(arguments = args.toString())
    }

    private fun exactDirectoryToken(value: Any?): Long? {
        val number = value as? Number ?: return null
        return number.toString().toLongOrNull()?.takeIf { it > 0L }
    }

    private fun mapDirectoryDraft(draft: RecordClarificationProtocol.Draft):
        RecordClarificationProtocol.Draft {
        val directory = localDirectory ?: return draft
        val type = draft.type
        val category = draft.categoryId?.let { directory.categoryForToken(it, type) }
        val source = draft.assetId?.let(directory::assetForToken)
        val destination = draft.destinationAssetId?.let(directory::assetForToken)
        val accountEvidenceText = listOfNotNull(continuationPriorUserText, currentUserRequest)
            .joinToString("\n")
        val validTransfer = when (type) {
            2 -> directory.validTransferEvidence(
                currentUserRequest, source, destination, continuationPriorUserText
            )
            null -> source == null && destination == null
            else -> true
        }
        val validExpenseAsset = when (type) {
            0, 1 -> source == null ||
                directory.validExpenseOrIncomeAccountEvidence(accountEvidenceText, source, type)
            null -> source == null
            else -> true
        }
        return draft.copy(
            categoryId = category?.id,
            assetId = source?.id.takeIf { validTransfer && validExpenseAsset },
            destinationAssetId = destination?.id.takeIf { validTransfer }
        )
    }

    private fun transferCreateConflictsWithLocalText(tool: RecordToolProtocol.Call): Boolean {
        val args = runCatching { JSONObject(tool.arguments) }.getOrNull() ?: return false
        if (args.optInt("type", -1) != 2) return false
        val source = args.optLong("asset_id", 0L).takeIf { it > 0L }
        val destination = args.optLong("destination_asset_id", 0L).takeIf { it > 0L }
        val accounts = db.getLedgerAvailableAssets().map {
            AiRecordLocalTransferAccounts.Account(it.id, it.name)
        }
        val matched = AiRecordLocalTransferAccounts.resolve(
            currentText = currentUserRequest,
            priorText = null,
            accounts = accounts,
            draftSourceId = source,
            draftDestinationId = destination
        )
        return matched.sourceId != source || matched.destinationId != destination
    }

    private fun propose(tool: RecordToolProtocol.Call, responseReasoning: String? = null) {
        if (structuredQueryRequired &&
            (tool.name in setOf("record_options", "query_records", "get_record") ||
                tool.name in RecordToolProtocol.writeNames)
        ) {
            auditRejectedTool(tool.name)
            finish(
                context.getString(R.string.ai_aggregate_use_structured),
                isError = true, status = AiToolStatus.FAILED,
                collapseProcess = receipts.isNotEmpty()
            )
            return
        }
        var analysisCategoryPaths = emptyMap<Long, String>()
        var analysisAccountNames = allowedAssetNames.toMap()
        val effectiveTool = try {
            val scoped = if (tool.name == "analyze_records") {
                val args = JSONObject(tool.arguments)
                // Both category and account filters are derived from exact user wording; model
                // IDs cannot narrow a statistic to a partial option page or arbitrary subset.
                args.remove("category_ids")
                args.remove("asset_ids")
                val baseRequest = AiRecordAnalysis.parse(args)
                val completeScope = resolveEffectiveAnalysisScope(baseRequest)
                analysisCategoryPaths = completeScope.categoryPaths
                analysisAccountNames = completeScope.assetNames
                if (completeScope.categoryIds.isNotEmpty()) {
                    args.put("category_ids", JSONArray(completeScope.categoryIds.sorted()))
                }
                if (completeScope.assetNames.isNotEmpty()) {
                    args.put("asset_ids", JSONArray(completeScope.assetNames.keys.sorted()))
                }
                tool.copy(arguments = args.toString())
            } else mapDirectoryCall(tool)
            validateStructuredToolSource(scoped)
            scoped
        } catch (_: Exception) {
            if (tool.name in RecordToolProtocol.readNames || tool.name in RecordToolProtocol.writeNames) {
                auditRejectedTool(tool.name)
            }
            val safeMessage = when {
                !structuredQueryRequired -> context.getString(R.string.ai_aggregate_use_structured)
                mealCategoryScopeRequired -> context.getString(R.string.ai_aggregate_category_required)
                else -> context.getString(R.string.ai_aggregate_scope_mismatch)
            }
            finish(
                safeMessage,
                isError = true, status = AiToolStatus.FAILED,
                collapseProcess = receipts.isNotEmpty()
            )
            return
        }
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
            if (shouldConvertCreateToClarification(effectiveTool)) {
                val args = JSONObject(effectiveTool.arguments)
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
                            forceApproximateAmount = forceApproximateAmount,
                            rawUserText = currentUserRequest,
                            priorCard = continuationPriorCard,
                            priorUserText = continuationPriorUserText,
                            explicitDirectoryAssetIds = localDirectory?.accounts()
                                ?.mapTo(mutableSetOf()) { it.id }.orEmpty()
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
            val plan = engine.prepare(effectiveTool)
            audit.propose(op, sessionId, ledgerId, origin, config.model, tool.name, plan.targetId, plan.fingerprint)
            if (RecordToolProtocol.requiresConfirmation(tool.name)) {
                pending = plan
                pendingWireCall = tool
                pendingReasoningContent = replayReasoning(responseReasoning)
                pendingLocallyEdited = false
                onPending(plan)
                review() // Open the final preview directly: only one confirmation button is needed.
            } else if (tool.name == "analyze_records") {
                check(audit.transition(op, "proposed", "reading"))
                aggregateQueryCount++
                executeAnalysisOffMain(
                    plan, op, responseReasoning,
                    analysisCategoryPaths, analysisAccountNames
                )
            } else {
                val execution = engine.executeWithReceipt(plan, op)
                recordToolResultIds(plan.call, execution.result)
                val result = if (plan.call.name == "record_options" && localDirectory != null) {
                    if (execution.result.optBoolean("has_more")) {
                        throw IllegalArgumentException("option catalog exceeded safe complete page")
                    }
                    localDirectory!!.replaceOptionsWithTokens(execution.result)
                } else execution.result
                continueAfterExecution(plan, result, execution.card, responseReasoning)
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

    private fun executeAnalysisOffMain(
        plan: AiRecordEngine.Plan,
        op: String,
        responseReasoning: String?,
        categoryPathsById: Map<Long, String>,
        accountNamesById: Map<Long, String>
    ) {
        val signal = CancellationSignal()
        analysisCancellationSignal = signal
        analysisFuture = analysisExecutor.submit {
            var execution: AiRecordEngine.Execution? = null
            var failure: Exception? = null
            var workerDb: DatabaseHelper? = null
            try {
                analysisWorkerTestHook?.invoke()
                val helper = DatabaseHelper(context.applicationContext, ledgerId)
                workerDb = helper
                execution = AiRecordEngine(context.applicationContext, helper)
                    .executeAnalysisReadOnly(plan, signal, categoryPathsById, accountNamesById)
            } catch (error: Exception) {
                failure = error
            } finally {
                try {
                    workerDb?.close()
                } catch (_: Exception) { }
            }
            val completed = execution
            val error = failure
            main.post {
                analysisFuture = null
                analysisCancellationSignal = null
                if (!active) return@post
                if (!validScope()) {
                    cancel()
                    return@post
                }
                if (engine.isExpired(plan)) {
                    audit.finish(op, "expired")
                    if (operationId == op) operationId = null
                    finish(
                        context.getString(R.string.ai_record_expired),
                        isError = true,
                        status = AiToolStatus.EXPIRED,
                        collapseProcess = receipts.isNotEmpty()
                    )
                    return@post
                }
                if (error != null || completed == null) {
                    audit.finish(op, "failed")
                    if (operationId == op) operationId = null
                    finish(
                        context.getString(R.string.ai_aggregate_unavailable),
                        isError = true,
                        status = AiToolStatus.FAILED,
                        followUpFailed = receipts.isNotEmpty(),
                        collapseProcess = receipts.isNotEmpty()
                    )
                    return@post
                }
                if (!audit.finish(op, "success")) {
                    if (operationId == op) operationId = null
                    finish(
                        context.getString(R.string.ai_aggregate_unavailable),
                        isError = true,
                        status = AiToolStatus.FAILED,
                        followUpFailed = receipts.isNotEmpty(),
                        collapseProcess = receipts.isNotEmpty()
                    )
                    return@post
                }
                if (operationId == op) operationId = null
                aggregateQueryExecuted = true
                aggregateQueryComplete =
                    completed.result.optJSONObject("analysis")?.optBoolean("complete") == true
                val receipt = engine.receipt(plan, completed.result, completed.card)
                recordReceipt(receipt)
                if (!active) return@post
                messages.put(RecordToolProtocol.assistantCall(plan.call, replayReasoning(responseReasoning)))
                messages.put(RecordToolProtocol.toolResult(plan.call, completed.result))
                request()
            }
        }
    }

    fun review() {
        val plan = pending ?: return
        if (!validScope()) { cancel(); return }
        if (engine.isExpired(plan)) { expire(); return }
        if (dialog?.isShowing == true) return
        if (plan.preview == null) { expire(); return }
        val sheet = BottomSheetDialog(context)
        val sheetView = LayoutInflater.from(context)
            .inflate(R.layout.bottom_sheet_ai_record_preview, null, false)
        sheet.setContentView(sheetView)
        sheet.setOnCancelListener { if (dialog === sheet) reject() }
        sheet.setOnDismissListener {
            if (dialog === sheet && active && pending != null) reject()
        }
        dialog = sheet
        bindPendingPreview(sheetView, plan)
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

    private fun bindPendingPreview(sheetView: View, plan: AiRecordEngine.Plan) {
        AiRecordPreviewRenderer.bind(
            sheetView, plan, origin, config.model,
            sendResultToModel = !pendingLocallyEdited,
            locallyEditedProposal = pendingLocallyEdited
        )
        sheetView.findViewById<View>(R.id.button_ai_record_edit).apply {
            visibility = if (plan.call.name == "create_record") View.VISIBLE else View.GONE
            setOnClickListener {
                if (pending === plan && active && !validScope()) {
                    cancel()
                } else if (pending === plan && active && engine.isExpired(plan)) {
                    expire()
                } else if (pending === plan && active) {
                    onEditCreateProposal(
                        plan, sheetView,
                        { pending === plan && active && validScope() && !engine.isExpired(plan) },
                        { edited -> acceptEditedCreateProposal(plan, edited, sheetView) },
                        {
                            if (pending === plan && active) {
                                if (engine.isExpired(plan)) expire() else cancel()
                            }
                        },
                        { if (pending === plan && active) bindPendingPreview(sheetView, plan) }
                    )
                }
            }
        }
        sheetView.findViewById<View>(R.id.button_ai_record_cancel).setOnClickListener {
            dialog?.cancel()
        }
        sheetView.findViewById<View>(R.id.button_ai_record_confirm).setOnClickListener {
            confirm(plan)
        }
        setPreviewMode(sheetView, editing = false)
    }

    private fun acceptEditedCreateProposal(
        original: AiRecordEngine.Plan,
        editedCall: RecordToolProtocol.Call,
        sheetView: View
    ): Boolean {
        if (!active || pending !== original || editedCall.name != "create_record") return false
        if (!validScope()) {
            cancel()
            return false
        }
        if (engine.isExpired(original)) {
            expire()
            return false
        }
        val call = editedCall.copy(id = original.call.id, name = "create_record")
        val fresh = try {
            engine.prepare(call)
        } catch (_: Exception) {
            return false
        }
        if (fresh.preview?.action != AiToolCardType.RECORD_CREATE) return false

        val previousOperationId = operationId ?: return false
        val nextOperationId = UUID.randomUUID().toString()
        val sql = db.writableDatabase
        val auditStore = AiRecordAuditStore(sql)
        try {
            sql.beginTransaction()
        } catch (_: Exception) {
            return false
        }
        try {
            auditStore.propose(
                nextOperationId, sessionId, ledgerId, origin, config.model,
                call.name, fresh.targetId, fresh.fingerprint
            )
            check(auditStore.finish(previousOperationId, "rejected"))
            sql.setTransactionSuccessful()
        } catch (_: Exception) {
            runCatching { auditStore.finish(nextOperationId, "rejected") }
            return false
        } finally {
            runCatching { sql.endTransaction() }
        }
        pending = fresh
        operationId = nextOperationId
        pendingReasoningContent = null
        pendingLocallyEdited = true
        bindPendingPreview(sheetView, fresh)
        onPending(fresh)
        return true
    }

    internal fun setPreviewMode(root: View, editing: Boolean) {
        root.findViewById<View>(R.id.scroll_ai_record_preview).visibility =
            if (editing) View.GONE else View.VISIBLE
        root.findViewById<View>(R.id.scroll_ai_record_edit).visibility =
            if (editing) View.VISIBLE else View.GONE
        root.findViewById<View>(R.id.button_ai_record_edit).visibility =
            if (editing) View.GONE else View.VISIBLE
        if (editing) {
            root.findViewById<TextView>(R.id.button_ai_record_cancel)
                .setText(R.string.ai_preview_edit_abandon)
            root.findViewById<TextView>(R.id.button_ai_record_confirm)
                .setText(R.string.ai_preview_edit_complete)
        } else {
            root.findViewById<TextView>(R.id.button_ai_record_cancel)
                .setText(R.string.dialog_cancel)
        }
    }

    private fun confirm(plan: AiRecordEngine.Plan) {
        if (pending !== plan || !active) return
        if (!validScope()) { cancel(); return }
        if (engine.isExpired(plan)) { expire(); return }
        val op = operationId ?: return
        pending = null // Consume before any SQLite operation: double clicks cannot execute twice.
        val wireCall = pendingWireCall
        pendingWireCall = null
        val responseReasoning = pendingReasoningContent
        pendingReasoningContent = null
        dialog?.dismiss()
        dialog = null
        onPending(null)
        try {
            check(audit.recordConfirmation(op))
            val execution = engine.executeWithReceipt(plan, op)
            writeCount++
            if (pendingLocallyEdited) {
                operationId = null
                recordReceipt(engine.receipt(plan, execution.result, execution.card))
                // Local edits are never appended to a provider tool round or sent back as a result.
                finish("")
            } else {
                continueAfterExecution(
                    plan, execution.result, execution.card, responseReasoning, wireCall
                )
            }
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
        responseReasoning: String? = null,
        wireCall: RecordToolProtocol.Call? = null
    ) {
        val receipt = engine.receipt(plan, result, card)
        operationId = null
        recordReceipt(receipt)
        val callForModel = wireCall ?: plan.call
        val resultForModel = if (localDirectory != null &&
            plan.call.name in RecordToolProtocol.writeNames && result.optBoolean("success")
        ) JSONObject().put("success", true) else result
        messages.put(RecordToolProtocol.assistantCall(callForModel, replayReasoning(responseReasoning)))
        messages.put(RecordToolProtocol.toolResult(callForModel, resultForModel))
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
        analysisCancellationSignal?.cancel()
        analysisCancellationSignal = null
        analysisFuture?.cancel(true)
        analysisFuture = null
        analysisExecutor.shutdownNow()
        pending = null
        pendingWireCall = null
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
            aggregateQueryExecuted && !adviceRequested && writeCount == 0 -> reply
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
