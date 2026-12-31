package com.example.cardtally.ai

import android.content.Context
import android.os.SystemClock
import com.example.cardtally.R
import com.example.cardtally.database.AssetAvailability
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.database.RecordDeletionRules
import com.example.cardtally.model.AiAggregateCard
import com.example.cardtally.model.AiAggregateCategory
import com.example.cardtally.model.AiAggregatePeriod
import com.example.cardtally.model.AiAggregateRecord
import com.example.cardtally.model.AiOptionsCard
import com.example.cardtally.model.AiQueryCard
import com.example.cardtally.model.AiRecordChangeFields
import com.example.cardtally.model.AiRecordSnapshot
import com.example.cardtally.model.AiToolCard
import com.example.cardtally.model.AiToolCardType
import com.example.cardtally.model.AiToolStatus
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Category
import com.example.cardtally.model.Ledger
import com.example.cardtally.model.Record
import com.example.cardtally.util.AiRecordAnchor
import com.example.cardtally.util.Money
import com.example.cardtally.util.RecordCategoryDisplay
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale

/** One immutable proposal, scoped to one ledger. Preview and execution share the same validation. */
class AiRecordEngine(
    private val context: Context,
    private val db: DatabaseHelper,
    private val clock: () -> Long = SystemClock::elapsedRealtime
) {
    data class Plan(
        val call: RecordToolProtocol.Call,
        val title: String,
        val details: String,
        val fingerprint: String,
        val createdAt: Long,
        val targetId: Long?,
        val preview: Preview? = null
    )
    data class Preview(
        val ledgerId: Long,
        val ledgerName: String,
        val action: AiToolCardType,
        val recordId: Long?,
        val before: AiRecordSnapshot?,
        val after: AiRecordSnapshot?,
        val changedFields: List<String>,
        val balanceChanges: List<BalanceChange>,
        val sharedLedgerNames: List<String>,
        val attachmentCount: Int
    )
    data class BalanceChange(
        val assetId: Long,
        val assetName: String,
        val beforeYuan: String,
        val afterYuan: String
    )
    data class QueryKey(
        val start: String?, val end: String?, val keyword: String?, val categoryId: Long?,
        val after: DatabaseHelper.RecordListCursor?
    )
    data class QueryPage(val key: QueryKey, val next: QueryKey?)
    data class Receipt(
        val text: String,
        val billScope: String? = null,
        val page: QueryPage? = null,
        val card: AiToolCard? = null
    )
    data class Execution(val result: JSONObject, val card: AiToolCard? = null)
    internal class ArchivedEditAssetException : IllegalArgumentException()
    internal class RecordDeleteBlockedException(
        val reason: DatabaseHelper.RecordDeletionBlockReason
    ) : IllegalArgumentException()

    private data class SnapshotContext(
        val ledger: Ledger,
        val assets: Map<Long, Asset>,
        val categories: Map<Long, Category>,
        val categoryPaths: Map<Long, String>
    )

    private val writeFields = setOf("date", "amount", "type", "category_id", "asset_id", "destination_asset_id", "fee", "description")
    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun snapshotContext(ledger: Ledger, includeAssets: Boolean = true): SnapshotContext {
        // Use read-only category queries that never close the shared SQLiteDatabase;
        // this can run inside executeWithReceipt's open transaction on the same helper.
        val categories = db.getCategoriesByType(0) + db.getCategoriesByType(1)
        val assets = if (includeAssets) {
            (db.getLedgerAvailableAssets(ledger.id) + db.getArchivedAssets().filter {
                db.isAssetAvailable(ledger.id, it.id)
            }).associateBy { it.id }
        } else emptyMap()
        return SnapshotContext(
            ledger = ledger,
            assets = assets,
            categories = categories.associateBy { it.id },
            categoryPaths = RecordCategoryDisplay.paths(categories)
        )
    }

    private fun snapshot(record: Record, context: SnapshotContext): AiRecordSnapshot {
        val categoryPath = if (record.type == 2) "" else
            record.categoryId?.let(context.categoryPaths::get)?.takeIf { it.isNotBlank() }
                ?: record.categoryPathSnapshot?.takeIf { it.isNotBlank() }
                ?: record.categoryNameSnapshot?.takeIf { it.isNotBlank() }
                ?: record.category
        val categoryName = if (record.type == 2) "" else
            record.categoryNameSnapshot?.takeIf { it.isNotBlank() }
                ?: record.category.takeIf { it.isNotBlank() }
                ?: record.categoryId?.let(context.categories::get)?.name.orEmpty()
        val categoryIcon = if (record.type == 2) null else
            record.categoryId?.let(context.categories::get)?.icon?.takeIf { it.isNotBlank() }
        val assetName = record.assetId?.let(context.assets::get)?.name?.takeIf { it.isNotBlank() }
            ?: record.assetSource?.takeIf { it.isNotBlank() }
        val destinationName = record.destinationAssetId?.let(context.assets::get)?.name?.takeIf { it.isNotBlank() }
            ?: record.destinationAssetSource?.takeIf { it.isNotBlank() }
        return AiRecordSnapshot(
            recordId = record.id,
            ledgerId = context.ledger.id,
            ledgerName = context.ledger.name,
            type = record.type,
            amount = Money.formatYuan(record.amount),
            fee = Money.formatYuan(record.fee),
            date = record.date,
            categoryId = record.categoryId,
            categoryPath = categoryPath,
            categoryName = categoryName,
            categoryIcon = categoryIcon,
            assetId = record.assetId,
            assetName = assetName,
            destinationAssetId = record.destinationAssetId,
            destinationAssetName = destinationName,
            description = record.description?.takeIf { it.isNotBlank() },
            anchor = AiRecordAnchor.of(record)
        )
    }

    private fun changedFields(old: Record, next: Record): List<String> = buildList {
        if (old.date != next.date) add(AiRecordChangeFields.DATE)
        if (minor(old.amount) != minor(next.amount)) add(AiRecordChangeFields.AMOUNT)
        if (old.type != next.type) add(AiRecordChangeFields.TYPE)
        if (!sameCategory(old, next)) add(AiRecordChangeFields.CATEGORY)
        if (!sameAsset(old.assetId, old.assetSource, next.assetId, next.assetSource)) add(AiRecordChangeFields.ASSET)
        if (!sameAsset(old.destinationAssetId, old.destinationAssetSource,
                next.destinationAssetId, next.destinationAssetSource)) add(AiRecordChangeFields.DESTINATION_ASSET)
        if (minor(old.fee) != minor(next.fee)) add(AiRecordChangeFields.FEE)
        val oldNote = old.description?.takeIf { it.isNotBlank() }
        val newNote = next.description?.takeIf { it.isNotBlank() }
        if (oldNote != newNote) add(AiRecordChangeFields.DESCRIPTION)
    }

    private fun sameCategory(first: Record, second: Record): Boolean =
        if (first.categoryId != null || second.categoryId != null) {
            first.categoryId == second.categoryId
        } else {
            canonicalCategory(first) == canonicalCategory(second)
        }

    private fun canonicalCategory(record: Record): String =
        record.categoryPathSnapshot?.takeIf { it.isNotBlank() }
            ?: record.categoryNameSnapshot?.takeIf { it.isNotBlank() }
            ?: record.category

    private fun sameAsset(
        firstId: Long?, firstName: String?,
        secondId: Long?, secondName: String?
    ): Boolean = if (firstId != null || secondId != null) {
        firstId == secondId
    } else {
        firstName.orEmpty() == secondName.orEmpty()
    }

    private fun minor(amount: Double): String = Money.toMinor(amount)?.toString() ?: "raw:$amount"

    fun prepare(call: RecordToolProtocol.Call): Plan {
        require(call.name in RecordToolProtocol.names)
        val args = JSONObject(call.arguments)
        val ledger = requireNotNull(db.getCurrentLedger())
        val target = if (call.name in setOf("get_record", "update_record", "delete_record")) id(args, "record_id") else null
        val allowed = when (call.name) {
            "record_options" -> setOf("keyword")
            "query_records" -> setOf("start_date", "end_date", "keyword", "category_id", "after")
            "analyze_records" -> AiRecordAnalysis.allowedFields
            "get_record", "delete_record" -> setOf("record_id")
            "update_record" -> writeFields + "record_id"
            else -> writeFields
        }
        require(args.keys().asSequence().all { it in allowed })
        val old = if (call.name in setOf("update_record", "delete_record")) {
            requireNotNull(db.getRecordById(requireNotNull(target)))
        } else null
        val title = text(when (call.name) {
            "create_record" -> R.string.ai_record_create
            "update_record" -> R.string.ai_record_update
            "delete_record" -> R.string.ai_record_delete
            "record_options" -> R.string.ai_record_options
            "analyze_records" -> R.string.ai_aggregate_title
            else -> R.string.ai_record_query
        })
        val scope = text(R.string.ai_record_scope, ledger.name, ledger.id)
        if (call.name in RecordToolProtocol.readNames) {
            val aggregateRequest = if (call.name == "analyze_records") {
                AiRecordAnalysis.parse(args)
            } else {
                validateQuery(call.name, args)
                null
            }
            val query = if (call.name == "query_records") queryKey(args) else null
            val filters = buildList {
                add(scope)
                target?.let { add(text(R.string.ai_record_id, it)) }
                if (query != null) {
                    val unbounded = text(R.string.ai_record_no_date_limit)
                    add(text(R.string.ai_record_date_range, query.start ?: unbounded, query.end ?: unbounded))
                    query.keyword?.let { add(text(R.string.ai_record_keyword, it)) }
                    query.categoryId?.let { add(text(R.string.ai_record_category_id, it)) }
                    query.after?.let {
                        add(text(R.string.ai_record_page_after, it.date, it.sortOrder, it.recordId))
                    }
                }
                aggregateRequest?.let {
                    add(text(R.string.ai_aggregate_scope, it.startDate, it.endDate))
                    if (it.categoryIds.isNotEmpty()) {
                        add(text(R.string.ai_record_category_id, it.categoryIds.joinToString()))
                    }
                    it.keyword?.let { keyword -> add(text(R.string.ai_record_keyword, keyword)) }
                    it.recordType?.let { recordType ->
                        val type = when (recordType) {
                            0 -> R.string.record_type_expense
                            1 -> R.string.record_type_income
                            else -> R.string.record_type_transfer
                        }
                        add(text(R.string.record_detail_type) + ": " + text(type))
                    }
                }
            }.joinToString("\n")
            return Plan(call, title, filters, "", clock(), target)
        }
        // AI is narrower than the native transfer UI: even transfer proposals may use only the
        // current ledger directory and its active available accounts.
        val availableAssets = db.getLedgerAvailableAssets(ledger.id)
        val preservedIds = listOfNotNull(old?.assetId, old?.destinationAssetId).toSet()
        val assets = (availableAssets + db.getArchivedAssets().filter {
            db.isAssetAvailable(ledger.id, it.id) || it.id in preservedIds
        } + db.getAllAssets().filter { it.id in preservedIds }).associateBy { it.id }
        // Replacing or clearing an account still requires reversing the original balance effect.
        if (call.name == "update_record" &&
            listOfNotNull(old?.assetId, old?.destinationAssetId).any { assets[it]?.isArchived == true }
        ) {
            throw ArchivedEditAssetException()
        }
        if (call.name == "delete_record" && old != null) {
            RecordDeletionRules.blockReason(old) { assetId ->
                when (val asset = assets[assetId]) {
                    null -> AssetAvailability.UNAVAILABLE
                    else -> if (asset.isArchived) AssetAvailability.ARCHIVED else AssetAvailability.ACTIVE
                }
            }?.let { throw RecordDeleteBlockedException(it) }
        }
        val next = if (call.name == "delete_record") null else proposedRecord(args, old, assets)
        val effects = balanceEffects(old, next)
        val balanceChanges = effects.filterValues { it != 0L }.entries.sortedBy { it.key }.map { (assetId, delta) ->
            val asset = requireNotNull(assets[assetId])
            val balance = requireNotNull(Money.toMinor(asset.amount))
            val after = Math.addExact(balance, delta)
            BalanceChange(assetId, asset.name, Money.formatYuan(balance), Money.formatYuan(after))
        }
        val impact = balanceChanges.joinToString("\n") {
            text(R.string.ai_record_balance_change, it.assetName, it.assetId, it.beforeYuan, it.afterYuan)
        }
        val memberLedgers = db.getLedgers().filter { other ->
            other.id != ledger.id && balanceChanges.any { db.isAssetAvailable(other.id, it.assetId) }
        }
        // Shared-balance impact exists only when this operation actually moves an asset balance.
        val sharedLedgerNames = if (balanceChanges.isNotEmpty()) {
            memberLedgers.filter { it.id != ledger.id }.map { it.name }
        } else emptyList()
        val affected = memberLedgers.joinToString { "${it.name} (#${it.id})" }
        val attachmentCount = if (old != null && call.name == "delete_record") {
            (old.photoUris + listOfNotNull(old.photoUri)).distinct().size
        } else 0
        val detail = buildList {
            add(scope)
            target?.let { add(text(R.string.ai_record_id, it)) }
            old?.let { add(text(R.string.ai_record_before) + "\n" + describe(it)) }
            next?.let { add(text(R.string.ai_record_after) + "\n" + describe(it)) }
            if (balanceChanges.isNotEmpty()) {
                add(text(R.string.ai_record_balances) + "\n" + impact)
                if (sharedLedgerNames.isNotEmpty()) {
                    add(text(R.string.ai_record_shared_effect, sharedLedgerNames.joinToString()))
                }
            } else {
                add(text(R.string.ai_record_no_asset_effect))
            }
            if (old != null && call.name == "delete_record") {
                add(text(R.string.ai_record_delete_effect, attachmentCount))
            }
            add(text(R.string.ai_record_expiry))
        }.joinToString("\n\n")
        val relevant = effects.keys.sorted().joinToString { assets[it].toString() }
        val fingerprint = sha256(listOf(call.arguments, ledger.toString(), old.toString(), next.toString(), relevant, affected).joinToString("|"))
        val snapshotData = snapshotContext(ledger)
        val action = when (call.name) {
            "create_record" -> AiToolCardType.RECORD_CREATE
            "update_record" -> AiToolCardType.RECORD_UPDATE
            else -> AiToolCardType.RECORD_DELETE
        }
        val preview = Preview(
            ledgerId = ledger.id,
            ledgerName = ledger.name,
            action = action,
            recordId = if (call.name == "create_record") null else old?.id,
            before = old?.let { snapshot(it, snapshotData) },
            after = next?.let { snapshot(it, snapshotData) },
            changedFields = if (old != null && next != null) changedFields(old, next) else emptyList(),
            balanceChanges = balanceChanges,
            sharedLedgerNames = sharedLedgerNames,
            attachmentCount = attachmentCount
        )
        return Plan(call, title, detail, fingerprint, clock(), target, preview)
    }

    fun isExpired(plan: Plan): Boolean = clock() - plan.createdAt !in 0..300_000L

    /** Guard + balance changes + audit terminal state share a single SQLite transaction. */
    fun execute(plan: Plan, operationId: String): JSONObject = executeWithReceipt(plan, operationId).result

    /**
     * Runs one confirmed write and its audit in a single SQLite transaction. An optional
     * [onExecuted] callback runs on the same connection before commit (for atomic local
     * receipt persistence); throwing from it rolls the entire write back.
     */
    fun executeWithReceipt(
        plan: Plan,
        operationId: String,
        onExecuted: ((Execution) -> Unit)? = null
    ): Execution {
        require(plan.call.name != "analyze_records") {
            "analyze_records must use executeAnalysisReadOnly off the main thread"
        }
        val sql = db.writableDatabase
        val audit = AiRecordAuditStore(sql)
        var cleanupExpiredAttachmentsAfterCommit = false
        sql.beginTransaction()
        return try {
            require(!isExpired(plan))
            check(audit.transition(operationId, "proposed",
                if (RecordToolProtocol.requiresConfirmation(plan.call.name)) "confirmed" else "reading"))
            val fresh = prepare(plan.call)
            require(fresh.fingerprint == plan.fingerprint)
            val args = JSONObject(plan.call.arguments)
            val ledger = requireNotNull(db.getCurrentLedger())
            // Build snapshot display data only for branches that need it; record_options has no records.
            val snapshotData by lazy { snapshotContext(ledger) }
            val activeAssets = db.getLedgerAvailableAssets(ledger.id).associateBy { it.id }
            var card: AiToolCard? = null
            val result = when (plan.call.name) {
                "record_options" -> {
                    val value = options(args, ledger.id)
                    card = AiToolCard(
                        type = AiToolCardType.OPTIONS,
                        status = AiToolStatus.SUCCESS,
                        options = AiOptionsCard(
                            ledgerName = ledger.name,
                            assetCount = value.getJSONArray("assets").length(),
                            categoryCount = value.getJSONArray("categories").length()
                        )
                    )
                    value
                }
                "query_records" -> {
                    val key = queryKey(args)
                    val page = db.getRecordsPage(key.start, key.end, key.keyword, key.categoryId, key.after, limit = 20)
                    card = AiToolCard(
                        type = AiToolCardType.QUERY,
                        status = if (page.records.isEmpty()) AiToolStatus.EMPTY else AiToolStatus.SUCCESS,
                        query = AiQueryCard(
                            ledgerName = ledger.name,
                            startDate = key.start,
                            endDate = key.end,
                            keyword = key.keyword,
                            categoryId = key.categoryId,
                            categoryPath = key.categoryId?.let(snapshotData.categoryPaths::get),
                            returnedCount = page.records.size,
                            hasMore = page.nextCursor != null,
                            explicitDetails = true,
                            rows = page.records.map { snapshot(it, snapshotData) }
                        )
                    )
                    queryResult(key, page, activeAssets.keys)
                }
                "get_record" -> {
                    val record = requireNotNull(db.getRecordById(id(args, "record_id")))
                    card = AiToolCard(
                        type = AiToolCardType.RECORD_READ,
                        status = AiToolStatus.SUCCESS,
                        after = snapshot(record, snapshotData)
                    )
                    JSONObject().put("record", recordJson(record, activeAssets.keys))
                }
                "create_record" -> {
                    val newId = db.addRecord(proposedRecord(args, null, activeAssets))
                    check(newId > 0)
                    val created = requireNotNull(db.getRecordById(newId))
                    card = AiToolCard(
                        type = AiToolCardType.RECORD_CREATE,
                        status = AiToolStatus.SUCCESS,
                        after = snapshot(created, snapshotData)
                    )
                    JSONObject().put("record_id", newId)
                }
                "update_record" -> {
                    val old = requireNotNull(db.getRecordById(id(args, "record_id")))
                    check(db.updateRecord(proposedRecord(args, old, activeAssets)) == 1)
                    val current = requireNotNull(db.getRecordById(old.id))
                    card = AiToolCard(
                        type = AiToolCardType.RECORD_UPDATE,
                        status = AiToolStatus.SUCCESS,
                        before = snapshot(old, snapshotData),
                        after = snapshot(current, snapshotData),
                        changedFields = changedFields(old, current)
                    )
                    JSONObject().put("record_id", old.id)
                }
                "delete_record" -> {
                    val recordId = id(args, "record_id")
                    val old = requireNotNull(db.getRecordById(recordId))
                    val expectedLedgerId = requireNotNull(old.ledgerId)
                    when (val deleted = db.deleteRecord(recordId, expectedLedgerId = expectedLedgerId)) {
                        is DatabaseHelper.RecordDeletionResult.Undoable,
                        is DatabaseHelper.RecordDeletionResult.Deleted -> Unit
                        is DatabaseHelper.RecordDeletionResult.Blocked ->
                            throw RecordDeleteBlockedException(deleted.reason)
                        else -> error("Delete failed")
                    }
                    check(db.getRecordById(recordId) == null)
                    card = AiToolCard(
                        type = AiToolCardType.RECORD_DELETE,
                        status = AiToolStatus.SUCCESS,
                        before = snapshot(old, snapshotData)
                    )
                    JSONObject().put("record_id", recordId)
                }
                else -> error("Unregistered tool")
            }.put("success", true)
            // Read result bodies are deliberately not written to the audit log.
            audit.finish(operationId, "success", if (plan.call.name in setOf("create_record", "update_record", "delete_record")) result.toString() else null)
            val execution = Execution(result, card)
            onExecuted?.invoke(execution)
            sql.setTransactionSuccessful()
            cleanupExpiredAttachmentsAfterCommit = plan.call.name == "delete_record"
            execution
        } finally {
            sql.endTransaction()
            if (cleanupExpiredAttachmentsAfterCommit && !sql.inTransaction()) {
                runCatching { db.cleanupExpiredRecordAttachments() }
            }
        }
    }

    /** Bounded aggregate read only; caller runs this on a cancellable background worker. */
    internal fun executeAnalysisReadOnly(
        plan: Plan,
        cancellationSignal: android.os.CancellationSignal,
        categoryPathsById: Map<Long, String> = emptyMap(),
        accountNamesById: Map<Long, String> = emptyMap()
    ): Execution {
        require(plan.call.name == "analyze_records")
        require(!isExpired(plan))
        val fresh = prepare(plan.call)
        require(fresh.fingerprint == plan.fingerprint)
        val ledger = requireNotNull(db.getCurrentLedger())
        val analysis = AiRecordAnalysis.run(db, AiRecordAnalysis.parse(JSONObject(plan.call.arguments)), cancellationSignal)
        val localSnapshot = snapshotContext(ledger, includeAssets = false)
        val snapshotData = localSnapshot.copy(
            categoryPaths = localSnapshot.categoryPaths + categoryPathsById
        )
        val card = AiToolCard(
            type = AiToolCardType.AGGREGATE,
            status = when {
                !analysis.complete -> AiToolStatus.INFO
                analysis.matchedCount == 0 -> AiToolStatus.EMPTY
                else -> AiToolStatus.SUCCESS
            },
            aggregate = aggregateCard(analysis, snapshotData, accountNamesById)
        )
        return Execution(aggregateResult(analysis, snapshotData), card)
    }

    private fun validateQuery(name: String, args: JSONObject) {
        if (args.has("keyword")) require(args.get("keyword") is String && args.getString("keyword").length <= 256)
        val start = args.opt("start_date") as? String
        val end = args.opt("end_date") as? String
        if (args.has("start_date")) require(start != null && validDate(start))
        if (args.has("end_date")) require(end != null && validDate(end))
        if (start != null && end != null) require(start <= end)
        if (args.has("category_id")) id(args, "category_id")
        if (args.has("after")) {
            val after = args.getJSONObject("after")
            require(after.keys().asSequence().toSet() == setOf("date", "sort_order", "record_id"))
            require(validDate(after.getString("date")))
            require(integer(after, "sort_order") in 0..Int.MAX_VALUE.toLong())
            id(after, "record_id")
        }
        if (name == "get_record") id(args, "record_id")
    }

    private fun options(args: JSONObject, ledgerId: Long): JSONObject {
        val keyword = args.optString("keyword").trim()
        val assets = db.getLedgerAvailableAssets(ledgerId).filter { it.name.contains(keyword, true) }
        // Resolve all category paths from one read instead of querying each parent chain separately.
        val allCategories = db.getCategoriesByType(0) + db.getCategoriesByType(1)
        val categoryPaths = RecordCategoryDisplay.paths(allCategories)
        val categories = (db.getLeafCategoriesByType(0) + db.getLeafCategoriesByType(1)).map {
            JSONObject().put("id", it.id).put("type", it.type).put("name", it.name)
                .put("path", categoryPaths[it.id].orEmpty())
        }.filter { it.getString("path").contains(keyword, true) }
        return JSONObject().put("assets", JSONArray(assets.take(100).map { JSONObject().put("id", it.id).put("name", it.name) }))
            .put("categories", JSONArray(categories.take(100)))
            .put("has_more", assets.size > 100 || categories.size > 100)
    }

    private fun queryResult(
        key: QueryKey,
        page: DatabaseHelper.RecordListPage,
        availableAssetIds: Set<Long>
    ): JSONObject {
        val next = page.nextCursor?.let {
            JSONObject().put("date", it.date).put("sort_order", it.sortOrder).put("record_id", it.recordId)
        }
        val effective = JSONObject()
            .put("start_date", key.start ?: JSONObject.NULL)
            .put("end_date", key.end ?: JSONObject.NULL)
            .put("keyword", key.keyword ?: JSONObject.NULL)
            .put("category_id", key.categoryId ?: JSONObject.NULL)
            .put("after", key.after?.let {
                JSONObject().put("date", it.date).put("sort_order", it.sortOrder).put("record_id", it.recordId)
            } ?: JSONObject.NULL)
        return JSONObject().put(
            "records",
            JSONArray(page.records.map { recordJson(it, availableAssetIds) })
        )
            .put("next_cursor", next ?: JSONObject.NULL)
            .put("returned_count", page.records.size)
            .put("page_complete", page.nextCursor == null)
            .put("effective_query", effective)
    }

    private fun aggregateCard(
        result: AiRecordAnalysis.Result,
        snapshotData: SnapshotContext,
        accountNamesById: Map<Long, String> = emptyMap()
    ): AiAggregateCard {
        val request = result.request
        return AiAggregateCard(
            operation = request.operation,
            measure = request.measure,
            ledgerName = snapshotData.ledger.name,
            startDate = request.startDate,
            endDate = request.endDate,
            requestedLimit = request.limit,
            compareStartDate = request.compareStartDate,
            compareEndDate = request.compareEndDate,
            categoryPaths = request.categoryIds.mapNotNull { id ->
                snapshotData.categoryPaths[id]
                    ?: snapshotData.categories[id]?.name
            }.distinct(),
            accountNames = request.assetIds.mapNotNull { id ->
                accountNamesById[id] ?: snapshotData.assets[id]?.name
            }.distinct(),
            keyword = request.keyword,
            minAmount = request.minAmountMinor?.let { Money.formatYuan(it) },
            maxAmount = request.maxAmountMinor?.let { Money.formatYuan(it) },
            matchedCount = result.matchedCount,
            scannedCount = result.scannedCount,
            complete = result.complete,
            totalYuan = result.totalMinor?.let { Money.formatYuan(it) },
            averageYuan = result.averageMinor?.let { Money.formatYuan(it) },
            denominatorCount = result.denominatorCount,
            calendarDayCount = result.calendarDayCount,
            differenceYuan = result.differenceMinor?.let { Money.formatYuan(it) },
            percentChange = result.percentChange,
            baseWasZero = result.baseWasZero,
            rankedRecords = result.rankedRecords.map { row ->
                AiAggregateRecord(snapshot(row.record, snapshotData), Money.formatYuan(row.valueMinor))
            },
            rankedCategories = result.rankedCategories.map { row ->
                AiAggregateCategory(
                    categoryId = row.categoryId,
                    categoryPath = snapshotData.categoryPaths[row.categoryId]
                        ?: snapshotData.categories[row.categoryId]?.name.orEmpty(),
                    recordCount = row.count,
                    totalYuan = Money.formatYuan(row.totalMinor)
                )
            },
            comparedPeriods = result.periods.map { period ->
                AiAggregatePeriod(
                    period.startDate, period.endDate, period.count, Money.formatYuan(period.totalMinor)
                )
            },
            tiesTruncated = result.tiesTruncated
        )
    }

    /** Minimal provider result: metrics, scope and capped hit fields only; never the candidate rows. */
    private fun aggregateResult(result: AiRecordAnalysis.Result, snapshotData: SnapshotContext): JSONObject {
        val request = result.request
        val scope = JSONObject()
            .put("start_date", request.startDate)
            .put("end_date", request.endDate)
            .put("compare_start_date", request.compareStartDate ?: JSONObject.NULL)
            .put("compare_end_date", request.compareEndDate ?: JSONObject.NULL)
            .put("measure", request.measure)
            .put("record_type", request.recordType ?: JSONObject.NULL)
            .put("category_paths", JSONArray(request.categoryIds.mapNotNull { snapshotData.categoryPaths[it] }))
            .put("asset_ids", JSONArray(request.assetIds))
            .put("keyword", request.keyword ?: JSONObject.NULL)
            .put("amount_min", request.minAmountMinor?.let { Money.formatYuan(it) } ?: JSONObject.NULL)
            .put("amount_max", request.maxAmountMinor?.let { Money.formatYuan(it) } ?: JSONObject.NULL)
        val resultJson = JSONObject()
        when (request.operation) {
            "highest", "lowest", "top_n" -> {
                resultJson.put("hits", JSONArray().apply {
                    result.rankedRecords.forEach { row ->
                        put(
                            JSONObject()
                                .put("date", row.record.date)
                                .put("value_yuan", Money.formatYuan(row.valueMinor))
                                .put("type", row.record.type)
                                .put("category", row.record.categoryPathSnapshot ?: row.record.category)
                        )
                    }
                })
                resultJson.put("result_count", result.rankedRecords.size)
                resultJson.put("ties_truncated", result.tiesTruncated)
            }
            "sum", "average_per_record", "average_per_calendar_day", "count" -> {
                if (request.operation == "count") resultJson.put("count", result.matchedCount)
                result.totalMinor?.let { resultJson.put("total_yuan", Money.formatYuan(it)) }
                result.averageMinor?.let { resultJson.put("average_yuan", Money.formatYuan(it)) }
                result.denominatorCount?.let { resultJson.put("denominator_count", it) }
                result.calendarDayCount?.let { resultJson.put("calendar_day_count", it) }
            }
            "category_ranking" -> resultJson.put("categories", JSONArray().apply {
                result.rankedCategories.forEach { row ->
                    put(
                        JSONObject().put("category", snapshotData.categoryPaths[row.categoryId]
                            ?: snapshotData.categories[row.categoryId]?.name.orEmpty())
                            .put("record_count", row.count)
                            .put("total_yuan", Money.formatYuan(row.totalMinor))
                    )
                }
            })
            "compare_periods" -> {
                resultJson.put("periods", JSONArray().apply {
                    result.periods.forEach { period ->
                        put(
                            JSONObject().put("start_date", period.startDate)
                                .put("end_date", period.endDate)
                                .put("record_count", period.count)
                                .put("total_yuan", Money.formatYuan(period.totalMinor))
                        )
                    }
                })
                result.differenceMinor?.let { resultJson.put("difference_yuan", Money.formatYuan(it)) }
                result.percentChange?.let { resultJson.put("percent_change", it) }
                resultJson.put("base_was_zero", result.baseWasZero)
            }
        }
        return JSONObject()
            .put("analysis", JSONObject()
                .put("operation", request.operation)
                .put("complete", result.complete)
                .put("matched_count", result.matchedCount)
                .put("effective_query", scope)
                .put("result", resultJson))
            .put("success", true)
    }

    private fun queryKey(args: JSONObject): QueryKey {
        val category = if (args.has("category_id")) id(args, "category_id") else null
        // Category, keyword and date conditions are applied as an intersection, including on later pages.
        return QueryKey(
            args.opt("start_date") as? String, args.opt("end_date") as? String,
            (args.opt("keyword") as? String)?.takeUnless(String::isBlank),
            category, queryCursor(args.optJSONObject("after"))
        )
    }

    private fun queryCursor(cursor: JSONObject?): DatabaseHelper.RecordListCursor? = cursor?.let {
        DatabaseHelper.RecordListCursor(it.getString("date"), integer(it, "sort_order").toInt(), id(it, "record_id"))
    }

    private fun proposedRecord(args: JSONObject, old: Record?, assets: Map<Long, Asset>): Record {
        if (old != null) require(args.keys().asSequence().any { it in writeFields })
        val type = if (args.has("type")) integer(args, "type").toInt().also { require(it in 0..2 && integer(args, "type") == it.toLong()) }
            else requireNotNull(old).type
        val date = if (args.has("date")) args.getString("date") else requireNotNull(old).date
        require(validDate(date))
        val amount = if (args.has("amount")) money(args, "amount", false) else requireNotNull(Money.toMinor(requireNotNull(old).amount))
        require(amount > 0)
        val sourceId = if (args.has("asset_id")) {
            if (args.isNull("asset_id")) null else id(args, "asset_id")
        } else old?.assetId
        require(type != 2 || sourceId != null)
        val source = sourceId?.let { requireNotNull(assets[it]).also { asset -> require(!asset.isArchived) } }
        val destinationId = if (type == 2) {
            if (args.has("destination_asset_id")) id(args, "destination_asset_id") else requireNotNull(old?.destinationAssetId)
        } else null
        val destination = destinationId?.let { requireNotNull(assets[it]).also { asset -> require(!asset.isArchived && asset.id != sourceId) } }
        val categoryId = if (type == 2) null else {
            if (args.has("category_id")) id(args, "category_id") else requireNotNull(old?.categoryId)
        }
        val category = categoryId?.let { categoryIdValue ->
            requireNotNull(db.getLeafCategoriesByType(type).firstOrNull { it.id == categoryIdValue })
        }
        val fee = if (type != 2) {
            if (args.has("fee")) require(money(args, "fee", true) == 0L)
            0L
        } else if (args.has("fee")) money(args, "fee", true) else requireNotNull(Money.toMinor(old?.fee ?: 0.0))
        Math.addExact(amount, fee)
        if (type != 2) require(!args.has("destination_asset_id"))
        if (type == 2) require(!args.has("category_id"))
        val description = if (args.has("description")) args.getString("description").also {
            require(args.get("description") is String && it.length <= 2000)
        } else old?.description
        require(Money.toMinor(Money.toMajorDouble(amount)) == amount && Money.toMinor(Money.toMajorDouble(fee)) == fee)
        return (old?.copy() ?: Record()).copy(
            date = date, amount = Money.toMajorDouble(amount), type = type, fee = Money.toMajorDouble(fee),
            assetId = source?.id, assetSource = source?.name, destinationAssetId = destination?.id,
            destinationAssetSource = destination?.name, categoryId = category?.id,
            category = category?.name.orEmpty(), categoryNameSnapshot = category?.name,
            categoryPathSnapshot = category?.let { db.buildCategoryPathLabel(it.id) }, description = description,
            ledgerId = db.getCurrentLedger()?.id
        )
    }

    private fun balanceEffects(old: Record?, next: Record?): Map<Long, Long> {
        val result = linkedMapOf<Long, Long>()
        fun apply(record: Record?, reverse: Boolean) {
            if (record == null) return
            val amount = requireNotNull(Money.toMinor(record.amount))
            val fee = requireNotNull(Money.toMinor(record.fee))
            val direction = if (reverse) -1L else 1L
            fun add(id: Long?, delta: Long) { if (id != null) result[id] = Math.addExact(result[id] ?: 0L, delta * direction) }
            when (record.type) {
                0 -> add(record.assetId, -amount)
                1 -> add(record.assetId, amount)
                2 -> { add(record.assetId, -Math.addExact(amount, fee)); add(record.destinationAssetId, amount) }
            }
        }
        apply(old, true); apply(next, false)
        return result
    }

    fun receipt(plan: Plan, result: JSONObject, card: AiToolCard? = null): Receipt {
        val receiptText = localResult(plan, result)
        return when (plan.call.name) {
            "query_records" -> {
                val key = queryKey(JSONObject(plan.call.arguments))
                val next = queryCursor(result.optJSONObject("next_cursor"))?.let { key.copy(after = it) }
                val scope = plan.details + "\n" + text(R.string.ai_record_page_count, result.getJSONArray("records").length())
                Receipt(receiptText, scope, QueryPage(key, next), card)
            }
            "get_record" -> Receipt(receiptText, plan.details, card = card)
            else -> Receipt(receiptText, card = card)
        }
    }

    private fun localResult(plan: Plan, result: JSONObject): String {
        val summary = text(R.string.ai_record_done, plan.title)
        val records = result.optJSONArray("records")
        return when {
            result.has("analysis") -> summary + "\n" + text(R.string.ai_aggregate_receipt)
            records != null -> summary + "\n" + (0 until records.length()).joinToString("\n\n") {
                val row = records.getJSONObject(it)
                text(R.string.ai_record_result_row, row.getLong("id"), row.getString("date"),
                    row.getString("amount"), row.getString("category"), row.getString("asset"), row.getString("description"),
                    text(when (row.getInt("type")) { 0 -> R.string.record_type_expense; 1 -> R.string.record_type_income; else -> R.string.record_type_transfer }),
                    row.getString("destination_asset"), row.getString("fee"))
            }.ifEmpty { text(R.string.ai_record_no_results) } +
                if (!result.isNull("next_cursor")) "\n" + text(R.string.ai_record_more_results) else ""
            result.has("record") -> {
                val row = result.getJSONObject("record")
                summary + "\n" + text(R.string.ai_record_result_row, row.getLong("id"), row.getString("date"),
                    row.getString("amount"), row.getString("category"), row.getString("asset"), row.getString("description"),
                    text(when (row.getInt("type")) { 0 -> R.string.record_type_expense; 1 -> R.string.record_type_income; else -> R.string.record_type_transfer }),
                    row.getString("destination_asset"), row.getString("fee"))
            }
            result.has("record_id") -> summary + "\n" + text(R.string.ai_record_id, result.getLong("record_id"))
            else -> summary + "\n" + text(R.string.ai_record_options_result,
                result.getJSONArray("assets").length(), result.getJSONArray("categories").length())
        }
    }

    private fun describe(record: Record): String = text(R.string.ai_record_description,
        record.date, text(when (record.type) { 0 -> R.string.record_type_expense; 1 -> R.string.record_type_income; else -> R.string.record_type_transfer }),
        Money.formatYuan(record.amount), record.categoryPathSnapshot ?: record.category,
        record.assetSource?.takeIf { it.isNotBlank() } ?: text(R.string.record_asset_no_selection),
        record.destinationAssetSource.orEmpty(), Money.formatYuan(record.fee), record.description.orEmpty())

    companion object {
        fun validDate(value: String): Boolean {
            if (!value.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")) || value.startsWith("0000")) return false
            return try {
                SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
                    calendar = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC"), Locale.ROOT).apply {
                        gregorianChange = java.util.Date(Long.MIN_VALUE)
                    }
                    isLenient = false
                }.parse(value) != null
            }
            catch (_: java.text.ParseException) { false }
        }
        fun integer(args: JSONObject, name: String): Long {
            val value = args.get(name)
            require(value is Number)
            return requireNotNull(value.toString().toLongOrNull())
        }
        fun id(args: JSONObject, name: String): Long = integer(args, name).also { require(it > 0) }
        fun money(args: JSONObject, name: String, zeroAllowed: Boolean): Long {
            require(args.get(name) is String)
            return requireNotNull(Money.parseYuan(args.getString(name))).also { require(if (zeroAllowed) it >= 0 else it > 0) }
        }
        internal fun recordJson(record: Record, availableAssetIds: Set<Long>): JSONObject {
            val assetId = record.assetId?.takeIf { it in availableAssetIds }
            val destinationAssetId = record.destinationAssetId?.takeIf { it in availableAssetIds }
            return JSONObject().put("id", record.id).put("date", record.date)
                .put("amount", Money.formatYuan(record.amount)).put("type", record.type)
                .put("category_id", record.categoryId ?: JSONObject.NULL)
                .put("category", record.categoryPathSnapshot ?: record.category)
                .put("asset_id", assetId ?: JSONObject.NULL)
                .put("asset", assetId?.let { record.assetSource }.orEmpty())
                .put("destination_asset_id", destinationAssetId ?: JSONObject.NULL)
                .put("destination_asset", destinationAssetId?.let { record.destinationAssetSource }.orEmpty())
                .put("fee", Money.formatYuan(record.fee)).put("description", record.description.orEmpty())
        }
        private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}

internal fun AiRecordEngine.QueryKey.coverageScope(): AiRecordCoverage.Scope = AiRecordCoverage.Scope(
    start, end, keyword, categoryId,
    after?.let { "${it.date}|${it.sortOrder}|${it.recordId}" }
)

internal fun AiRecordEngine.QueryPage.coveragePage(): AiRecordCoverage.Page =
    AiRecordCoverage.Page(key.coverageScope(), next?.coverageScope())
