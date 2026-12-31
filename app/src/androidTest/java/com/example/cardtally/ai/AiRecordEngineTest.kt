package com.example.cardtally.ai

import android.os.CancellationSignal
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.AiRecordChangeFields
import com.example.cardtally.model.AiToolCardType
import com.example.cardtally.model.AiToolStatus
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Record
import com.example.cardtally.util.AiRecordAnchor
import com.example.cardtally.testing.IsolatedTestGuard
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Only isolated SQLite data; never starts an AI/network request. */
@RunWith(AndroidJUnit4::class)
class AiRecordEngineTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: DatabaseHelper
    private lateinit var engine: AiRecordEngine
    private var clock = 1000L
    private var assetId = 0L
    private var categoryId = 0L
    private val photoFixtures = mutableListOf<File>()

    @Before fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        context.deleteDatabase("CardTally.db")
        db = DatabaseHelper(context)
        assetId = db.addAsset(Asset(name = "Test wallet", amount = 100.0))
        categoryId = db.getLeafCategoriesByType(0).first().id
        engine = AiRecordEngine(context, db) { clock }
    }
    @After fun tearDown() {
        if (IsolatedTestGuard.isIsolatedBuild) {
            if (::db.isInitialized) db.close()
            context.deleteDatabase("CardTally.db")
            photoFixtures.forEach { it.delete() }
        }
    }
    private fun plan(name: String, args: JSONObject): AiRecordEngine.Plan =
        engine.prepare(RecordToolProtocol.Call("call", name, args.toString()))
    private fun register(
        plan: AiRecordEngine.Plan,
        ledgerId: Long = db.getCurrentLedger()!!.id
    ): String = UUID.randomUUID().toString().also {
        AiRecordAuditStore(db.writableDatabase).propose(it, 1, ledgerId,
            "https://service.example", "test-model", plan.call.name, plan.targetId, plan.fingerprint)
    }
    private fun execute(name: String, args: JSONObject): JSONObject {
        val proposal = plan(name, args)
        return engine.execute(proposal, register(proposal))
    }
    private fun creation(amount: String = "12.50") = JSONObject().put("date", "2026-10-04")
        .put("type", 0).put("amount", amount).put("asset_id", assetId).put("category_id", categoryId)
    private fun balance(id: Long = assetId) = (db.getAllAssets() + db.getArchivedAssets()).first { it.id == id }.amount

    @Test fun confirmedCrud_usesExistingBalanceRules() {
        val proposal = plan("create_record", creation())
        assertTrue(db.getRecordsPage().records.isEmpty()) // Preview has no write effect.
        assertEquals(100.0, balance(), 0.0)
        val id = engine.execute(proposal, register(proposal)).getLong("record_id")
        assertEquals(87.5, balance(), 0.0)
        execute("update_record", JSONObject().put("record_id", id).put("amount", "20.00"))
        assertEquals(80.0, balance(), 0.0)
        execute("delete_record", JSONObject().put("record_id", id))
        assertNull(db.getRecordById(id))
        assertEquals(100.0, balance(), 0.0)

        val unlinkedArgs = creation().apply { remove("asset_id") }
        val unlinked = execute("create_record", unlinkedArgs).getLong("record_id")
        assertNull(db.getRecordById(unlinked)!!.assetId)
        assertNull(db.getRecordById(unlinked)!!.assetSource)
        assertEquals(100.0, balance(), 0.0)
        execute("update_record", JSONObject().put("record_id", unlinked).put("asset_id", assetId))
        assertEquals(87.5, balance(), 0.0)
        execute("update_record", JSONObject().put("record_id", unlinked).put("asset_id", JSONObject.NULL))
        assertNull(db.getRecordById(unlinked)!!.assetId)
        assertNull(db.getRecordById(unlinked)!!.assetSource)
        assertEquals(100.0, balance(), 0.0)
        execute("update_record", JSONObject().put("record_id", unlinked).put("amount", "20.00"))
        assertNull(db.getRecordById(unlinked)!!.assetId) // Omitted asset retains no selection.
        execute("delete_record", JSONObject().put("record_id", unlinked))
        assertEquals(100.0, balance(), 0.0)

        val incomeArgs = creation().put("type", 1).put("asset_id", JSONObject.NULL)
            .put("category_id", db.getLeafCategoriesByType(1).first().id)
        val income = execute("create_record", incomeArgs).getLong("record_id")
        assertNull(db.getRecordById(income)!!.assetId)
        assertEquals(100.0, balance(), 0.0)
        execute("update_record", JSONObject().put("record_id", income).put("asset_id", assetId))
        assertEquals(112.5, balance(), 0.0)
        execute("update_record", JSONObject().put("record_id", income).put("asset_id", JSONObject.NULL))
        assertEquals(100.0, balance(), 0.0)
    }

    @Test fun transferCrud_preservesFeeSymmetry() {
        val destination = db.addAsset(Asset(name = "Destination", amount = 0.0))
        val args = JSONObject().put("date", "2026-10-04").put("type", 2).put("amount", "10.00")
            .put("asset_id", assetId).put("destination_asset_id", destination).put("fee", "1.00")
        assertThrows(IllegalArgumentException::class.java) {
            plan("create_record", JSONObject(args.toString()).put("asset_id", JSONObject.NULL))
        }
        val id = execute("create_record", args).getLong("record_id")
        assertEquals(89.0, balance(), 0.0)
        assertEquals(10.0, balance(destination), 0.0)
        execute("update_record", JSONObject().put("record_id", id).put("amount", "15.00").put("fee", "2.00"))
        assertEquals(83.0, balance(), 0.0)
        assertEquals(15.0, balance(destination), 0.0)
        val photo = createPhoto("ai-transfer-delete")
        val transfer = requireNotNull(db.getRecordById(id)).apply {
            photoUri = photo.second
            photoUris = listOf(photo.second)
        }
        assertEquals(1, db.updateRecord(transfer))
        execute("delete_record", JSONObject().put("record_id", id))
        assertFalse(photo.first.exists())
        assertEquals(100.0, balance(), 0.0)
        assertEquals(0.0, balance(destination), 0.0)
    }

    @Test fun archivedTransferDelete_isRejectedBeforeConfirmationAndAllowedAfterUnarchive() {
        val destination = db.addAsset(Asset(name = "Destination", amount = 0.0))
        val args = JSONObject().put("date", "2026-10-04").put("type", 2).put("amount", "10.00")
            .put("asset_id", assetId).put("destination_asset_id", destination).put("fee", "1.00")
        val id = execute("create_record", args).getLong("record_id")
        db.archiveAsset(destination)

        val deleteArgs = JSONObject().put("record_id", id)
        val error = assertThrows(AiRecordEngine.RecordDeleteBlockedException::class.java) {
            plan("delete_record", deleteArgs)
        }
        assertEquals(DatabaseHelper.RecordDeletionBlockReason.ARCHIVED_ASSET, error.reason)
        assertNotNull(db.getRecordById(id))
        assertEquals(89.0, balance(), 0.0)
        assertEquals(10.0, balance(destination), 0.0)

        assertTrue(db.unarchiveAsset(destination))
        execute("delete_record", deleteArgs)
        assertNull(db.getRecordById(id))
        assertEquals(100.0, balance(), 0.0)
        assertEquals(0.0, balance(destination), 0.0)
    }

    @Test fun archivedLedgerDelete_isRejectedByWriteTransactionWithoutChangingBillOrBalance() {
        val archivedLedgerId = db.addLedger("AI archived ledger")
        val scoped = DatabaseHelper(context, archivedLedgerId)
        try {
            val scopedEngine = AiRecordEngine(context, scoped) { clock }
            engine = scopedEngine
            val id = scoped.addRecord(
                Record(
                    date = "2026-10-04",
                    amount = 10.0,
                    categoryId = categoryId,
                    category = "Food",
                    type = 0,
                    assetId = assetId,
                    assetSource = "Test wallet"
                )
            )
            assertTrue(id > 0L)
            assertEquals(90.0, balance(), 0.0)

            val proposal = plan("delete_record", JSONObject().put("record_id", id))
            assertNotNull("active-ledger delete proposal exists before archival", proposal.preview)
            val operationId = register(proposal, archivedLedgerId)

            assertTrue(db.archiveLedger(archivedLedgerId))
            assertThrows(IllegalArgumentException::class.java) {
                scopedEngine.execute(proposal, operationId)
            }
            assertNotNull(scoped.getRecordById(id))
            assertEquals(90.0, balance(), 0.0)
            assertEquals(0, db.getLedgerRecordCount(db.getDefaultLedgerId()))
            assertEquals(1, db.getLedgerRecordCount(archivedLedgerId))
        } finally {
            scoped.close()
        }
    }

    @Test fun archivedAssetIsAbsentFromAiChoicesAndRestoreFollowsLedgerFuturePolicy() {
        val master = db.getMasterLedgerId()
        val masterLedger = db.getLedgers().first { it.id == master }
        val noAutoAdd = db.previewLedgerAssetScope(master, emptySet(), includeFuture = false)
        assertTrue(db.saveLedgerSettings(master, masterLedger.name, masterLedger.iconName, noAutoAdd))
        val autoAddLedger = db.addLedger("AI auto-add ledger")

        db.archiveAsset(assetId)
        assertFalse(db.isAssetAvailable(master, assetId))
        assertFalse(db.isAssetAvailable(autoAddLedger, assetId))
        assertTrue(db.getLedgerAvailableAssets(master).none { it.id == assetId })
        assertThrows(IllegalArgumentException::class.java) { plan("create_record", creation()) }

        assertTrue(db.unarchiveAsset(assetId))
        assertFalse(db.isAssetAvailable(master, assetId))
        assertTrue(db.isAssetAvailable(autoAddLedger, assetId))
        assertThrows(IllegalArgumentException::class.java) { plan("create_record", creation()) }
        DatabaseHelper(context, autoAddLedger).use { ledgerDb ->
            val ledgerEngine = AiRecordEngine(context, ledgerDb) { clock }
            assertNotNull(ledgerEngine.prepare(
                RecordToolProtocol.Call("auto-add", "create_record", creation().toString())
            ))
        }
    }

    @Test fun changedOrExpiredPreview_cannotApplyABalanceEffect() {
        val expired = plan("create_record", creation())
        val expiredOp = register(expired)
        clock += 300_001L
        assertThrows(IllegalArgumentException::class.java) { engine.execute(expired, expiredOp) }
        val stale = plan("create_record", creation())
        val staleOp = register(stale)
        db.updateAsset(db.getAllAssets().first { it.id == assetId }.copy(amount = 90.0))
        assertThrows(IllegalArgumentException::class.java) { engine.execute(stale, staleOp) }
        assertTrue(db.getRecordsPage().records.isEmpty())
        assertEquals(90.0, balance(), 0.0)
    }

    @Test fun aggregateRanking_returnsExactTiesAndNeverSerializesCandidateRows() {
        listOf(10.05, 10.05, 1.00).forEachIndexed { index, amount ->
            assertTrue(db.addRecord(Record(
                date = "2026-10-0${index + 1}",
                amount = amount,
                category = db.getCategoryById(categoryId)?.name.orEmpty(),
                categoryId = categoryId,
                categoryNameSnapshot = db.getCategoryById(categoryId)?.name,
                categoryPathSnapshot = db.getCategoryById(categoryId)?.name,
                type = 0,
                description = "private candidate note $index"
            )) > 0L)
        }
        val args = JSONObject()
            .put("operation", "highest")
            .put("measure", "amount")
            .put("record_type", 0)
            .put("start_date", "2026-10-01")
            .put("end_date", "2026-10-31")
        val plan = plan("analyze_records", args)
        val execution = engine.executeAnalysisReadOnly(plan, CancellationSignal())

        val analysis = execution.result.getJSONObject("analysis")
        assertTrue(analysis.getBoolean("complete"))
        assertEquals(3, analysis.getInt("matched_count"))
        val hits = analysis.getJSONObject("result").getJSONArray("hits")
        assertEquals(2, hits.length())
        assertEquals("10.05", hits.getJSONObject(0).getString("value_yuan"))
        assertFalse(execution.result.toString().contains("private candidate note"))
        assertFalse(execution.result.has("records"))
        assertEquals(AiToolCardType.AGGREGATE, execution.card?.type)
        assertEquals(2, execution.card?.aggregate?.rankedRecords?.size)
        assertTrue(execution.card?.aggregate?.rankedRecords?.first()?.snapshot?.description
            ?.contains("private candidate note") == true)
    }

    @Test fun aggregateSumAverageAndCount_followExpenseFeeAndCalendarDenominators() {
        val food = db.getCategoryById(categoryId)?.name.orEmpty()
        val incomeCategory = db.getLeafCategoriesByType(1).first()
        listOf(
            Record(date = "2026-10-01", amount = 10.00, category = food, categoryId = categoryId,
                categoryPathSnapshot = food, type = 0),
            Record(date = "2026-10-02", amount = 20.00, category = food, categoryId = categoryId,
                categoryPathSnapshot = food, type = 0),
            Record(date = "2026-10-02", amount = 9.00, category = incomeCategory.name,
                categoryId = incomeCategory.id, categoryNameSnapshot = incomeCategory.name,
                categoryPathSnapshot = incomeCategory.name, type = 1),
            Record(date = "2026-10-03", amount = 1.00, category = "", type = 2,
                fee = 2.00, assetId = assetId,
                destinationAssetId = db.addAsset(Asset(name = "Fee target", amount = 0.0)))
        ).forEach { assertTrue(db.addRecord(it) > 0L) }

        fun analyze(operation: String) = AiRecordAnalysis.run(
            db,
            AiRecordAnalysis.parse(JSONObject()
                .put("operation", operation)
                .put("measure", "spending_total")
                .put("start_date", "2026-10-01")
                .put("end_date", "2026-10-03"))
        )
        assertEquals(3_200L, analyze("sum").totalMinor)
        assertEquals(3, analyze("count").matchedCount)
        assertEquals(1_067L, analyze("average_per_record").averageMinor)
        val daily = analyze("average_per_calendar_day")
        assertEquals(3, daily.calendarDayCount)
        assertEquals(1_067L, daily.averageMinor)
    }

    @Test fun aggregateComparisonAndSafetyCap_areExplicitAndDoNotClaimCompleteCoverage() {
        val food = db.getCategoryById(categoryId)?.name.orEmpty()
        listOf(10.00, 20.00).forEachIndexed { index, amount ->
            assertTrue(db.addRecord(Record(
                date = "2026-10-0${index + 1}", amount = amount, category = food,
                categoryId = categoryId, categoryPathSnapshot = food, type = 0
            )) > 0L)
        }
        val compare = AiRecordAnalysis.run(
            db,
            AiRecordAnalysis.parse(JSONObject()
                .put("operation", "compare_periods")
                .put("measure", "spending_total")
                .put("start_date", "2026-10-01")
                .put("end_date", "2026-10-01")
                .put("compare_start_date", "2026-10-02")
                .put("compare_end_date", "2026-10-02"))
        )
        assertEquals(listOf(1_000L, 2_000L), compare.periods.map { it.totalMinor })
        assertEquals(1_000L, compare.differenceMinor)
        assertEquals("100.00", compare.percentChange)

        val capped = AiRecordAnalysis.run(
            db,
            AiRecordAnalysis.parse(JSONObject()
                .put("operation", "highest")
                .put("measure", "amount")
                .put("record_type", 0)
                .put("start_date", "2026-10-01")
                .put("end_date", "2026-10-31")),
            scanLimit = 1
        )
        assertFalse(capped.complete)
        assertEquals(2, capped.scannedCount)

        val cancellation = CancellationSignal().apply { cancel() }
        assertThrows(android.os.OperationCanceledException::class.java) {
            AiRecordAnalysis.run(db, AiRecordAnalysis.parse(JSONObject()
                .put("operation", "count")
                .put("measure", "amount")
                .put("record_type", 0)
                .put("start_date", "2026-10-01")
                .put("end_date", "2026-10-31")), cancellation)
        }
    }

    @Test fun repeatedConfirmation_cannotCreateADuplicate() {
        val proposal = plan("create_record", creation())
        val op = register(proposal)
        engine.execute(proposal, op)
        assertThrows(IllegalStateException::class.java) { engine.execute(proposal, op) }
        assertEquals(1, db.getRecordsPage().records.size)
        assertEquals(87.5, balance(), 0.0)
        assertEquals("success", AiRecordAuditStore(db.readableDatabase).state(op))
    }

    @Test fun queries_areLedgerScopedAndUseContinuousPagination() {
        val category = db.getCategoryById(categoryId)!!
        fun record() = Record(date = "2026-10-04", amount = 1.0, type = 0,
            category = category.name, categoryId = categoryId, assetId = assetId)
        repeat(21) { assertTrue(db.addRecord(record()) > 0) }
        val other = requireNotNull(db.createLedgerInAssetGroup("Other", db.getCurrentLedger()!!.id))
        val otherRecord = DatabaseHelper(context, other).use { it.addRecord(record()) }
        val first = execute("query_records", JSONObject())
        assertEquals(20, first.getJSONArray("records").length())
        val second = execute("query_records", JSONObject().put("after", first.getJSONObject("next_cursor")))
        assertEquals(1, second.getJSONArray("records").length())
        assertTrue(second.isNull("next_cursor"))
        db.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM ai_record_audit WHERE tool = 'query_records' AND state = 'success' AND confirmed_at IS NULL", null
        ).use {
            assertTrue(it.moveToFirst())
            assertEquals(2, it.getInt(0)) // Automatic reads must not claim a native user confirmation.
        }
        val crossLedger = plan("get_record", JSONObject().put("record_id", otherRecord))
        assertThrows(IllegalArgumentException::class.java) { engine.execute(crossLedger, register(crossLedger)) }
        assertThrows(IllegalArgumentException::class.java) { plan("delete_record", JSONObject().put("record_id", otherRecord)) }
    }

    @Test fun combinedCategoryAndKeyword_intersectsAndKeepsFiltersAcrossPagination() {
        val category = db.getCategoryById(categoryId)!!
        val otherCategory = db.getLeafCategoriesByType(0).first { it.id != categoryId }
        val expected = mutableSetOf<Long>()
        repeat(21) { index ->
            val id = db.addRecord(Record(date = "2026-12-02", amount = 1.0, type = 0,
                category = category.name, categoryId = categoryId, assetId = assetId,
                description = "咖啡 第${index}笔"))
            assertTrue(id > 0)
            expected += id
        }
        val otherCategoryRecord = db.addRecord(Record(date = "2026-12-03", amount = 1.0, type = 0,
            category = otherCategory.name, categoryId = otherCategory.id, assetId = assetId, description = "咖啡 其他分类"))
        val otherKeywordRecord = db.addRecord(Record(date = "2026-12-03", amount = 1.0, type = 0,
            category = category.name, categoryId = categoryId, assetId = assetId, description = "午餐"))

        val args = JSONObject().put("start_date", "2026-12-01").put("end_date", "2026-12-31")
            .put("category_id", categoryId).put("keyword", "咖啡")
        val first = execute("query_records", args)
        assertEquals(20, first.getJSONArray("records").length())
        assertFalse(first.getBoolean("page_complete"))
        val effective = first.getJSONObject("effective_query")
        assertEquals(categoryId, effective.getLong("category_id"))
        assertEquals("咖啡", effective.getString("keyword"))
        assertEquals("2026-12-01", effective.getString("start_date"))
        assertEquals("2026-12-31", effective.getString("end_date"))
        val second = execute("query_records", JSONObject(args.toString())
            .put("after", first.getJSONObject("next_cursor")))
        assertEquals(1, second.getJSONArray("records").length())
        assertTrue(second.getBoolean("page_complete"))
        val returned = (listOf(first, second)).flatMap { result ->
            val records = result.getJSONArray("records")
            (0 until records.length()).map { records.getJSONObject(it).getLong("id") }
        }.toSet()
        assertEquals(expected, returned)
        assertFalse(otherCategoryRecord in returned)
        assertFalse(otherKeywordRecord in returned)

        val direct = db.getRecordsPage("2026-12-01", "2026-12-31", "咖啡", categoryId, limit = 100)
        assertEquals(expected, direct.records.map { it.id }.toSet())
        val proposal = plan("query_records", args)
        val receipt = engine.receipt(proposal, engine.execute(proposal, register(proposal)))
        assertEquals(categoryId, receipt.page?.key?.categoryId)
        assertEquals("咖啡", receipt.page?.key?.keyword)
        assertTrue(receipt.billScope.orEmpty().contains("咖啡"))
        assertTrue(receipt.billScope.orEmpty().contains(categoryId.toString()))
    }

    @Test fun writePreviewAndCards_useTrustedSnapshotsDiffsAndSharedLedgerOnly() {
        val currentLedger = requireNotNull(db.getCurrentLedger())
        requireNotNull(db.createLedgerInAssetGroup("Other", currentLedger.id))
        val createPlan = plan("create_record", creation("12.50").put("description", "午餐"))
        val createPreview = requireNotNull(createPlan.preview)
        assertEquals(AiToolCardType.RECORD_CREATE, createPreview.action)
        assertNull(createPreview.before)
        val previewAfter = requireNotNull(createPreview.after)
        assertEquals("12.50", previewAfter.amount)
        assertEquals("Test wallet", previewAfter.assetName)
        assertEquals("午餐", previewAfter.description)
        assertEquals(currentLedger.name, previewAfter.ledgerName)
        assertEquals(1, createPreview.balanceChanges.size)
        assertEquals("100.00", createPreview.balanceChanges.single().beforeYuan)
        assertEquals("87.50", createPreview.balanceChanges.single().afterYuan)
        assertEquals(listOf("Other"), createPreview.sharedLedgerNames)

        val createExec = engine.executeWithReceipt(createPlan, register(createPlan))
        val createCard = requireNotNull(createExec.card)
        assertEquals(AiToolCardType.RECORD_CREATE, createCard.type)
        assertEquals(AiToolStatus.SUCCESS, createCard.status)
        val created = requireNotNull(db.getRecordById(createExec.result.getLong("record_id")))
        assertEquals(AiRecordAnchor.of(created), createCard.after?.anchor)

        val updatePlan = plan("update_record", JSONObject().put("record_id", created.id).put("amount", "20.00"))
        val updatePreview = requireNotNull(updatePlan.preview)
        assertEquals(created.id, updatePreview.recordId)
        assertEquals(listOf(AiRecordChangeFields.AMOUNT), updatePreview.changedFields)
        assertEquals("12.50", updatePreview.before?.amount)
        assertEquals("20.00", updatePreview.after?.amount)
        assertEquals("87.50", updatePreview.balanceChanges.single().beforeYuan)
        assertEquals("80.00", updatePreview.balanceChanges.single().afterYuan)
        val updateExec = engine.executeWithReceipt(updatePlan, register(updatePlan))
        val updateCard = requireNotNull(updateExec.card)
        assertEquals(AiToolCardType.RECORD_UPDATE, updateCard.type)
        assertEquals(listOf(AiRecordChangeFields.AMOUNT), updateCard.changedFields)
        assertEquals(created.id, updateCard.before?.recordId)
        assertEquals(created.id, updateCard.after?.recordId)
        assertEquals("20.00", updateCard.after?.amount)
        assertEquals(AiRecordAnchor.of(requireNotNull(db.getRecordById(created.id))), updateCard.after?.anchor)

        val otherCategory = db.getLeafCategoriesByType(0).first { it.id != categoryId }
        val categoryPlan = plan("update_record", JSONObject().put("record_id", created.id).put("category_id", otherCategory.id))
        val categoryPreview = requireNotNull(categoryPlan.preview)
        assertTrue("unchanged asset balance must not show a zero effect", categoryPreview.balanceChanges.isEmpty())
        assertTrue("no balance change must not report shared balance impact", categoryPreview.sharedLedgerNames.isEmpty())
        assertEquals(listOf(AiRecordChangeFields.CATEGORY), categoryPreview.changedFields)

        val deletePlan = plan("delete_record", JSONObject().put("record_id", created.id))
        val deletePreview = requireNotNull(deletePlan.preview)
        assertEquals(AiToolCardType.RECORD_DELETE, deletePreview.action)
        assertEquals(created.id, deletePreview.recordId)
        assertEquals("20.00", deletePreview.before?.amount)
        assertNull(deletePreview.after)
        assertEquals(listOf("Other"), deletePreview.sharedLedgerNames)
        val deleteExec = engine.executeWithReceipt(deletePlan, register(deletePlan))
        val deleteCard = requireNotNull(deleteExec.card)
        assertEquals(AiToolCardType.RECORD_DELETE, deleteCard.type)
        assertEquals(created.id, deleteCard.before?.recordId)
        assertNull(deleteCard.after)
        assertNull(db.getRecordById(created.id))
    }

    @Test fun queryReadAndOptionsCards_keepScopeRowsPartialPageAndNoMetadataInToolResult() {
        val category = db.getCategoryById(categoryId)!!
        repeat(21) { index ->
            assertTrue(db.addRecord(Record(date = "2026-12-02", amount = 1.0, type = 0,
                category = category.name, categoryId = categoryId, assetId = assetId,
                description = "咖啡 第${index}笔")) > 0)
        }
        val readableBefore = db.readableDatabase
        val args = JSONObject().put("start_date", "2026-12-01").put("end_date", "2026-12-31")
            .put("keyword", "咖啡")
        val firstPlan = plan("query_records", args)
        val firstExec = engine.executeWithReceipt(firstPlan, register(firstPlan))
        val firstCard = requireNotNull(firstExec.card)
        assertEquals(AiToolCardType.QUERY, firstCard.type)
        assertEquals(AiToolStatus.SUCCESS, firstCard.status)
        val query = requireNotNull(firstCard.query)
        assertEquals(requireNotNull(db.getCurrentLedger()).name, query.ledgerName)
        assertEquals(20, query.returnedCount)
        assertTrue(query.hasMore)
        assertTrue(query.explicitDetails)
        assertEquals(20, query.rows.size)
        assertEquals("咖啡 第0笔", query.rows.first().description)
        assertEquals("Test wallet", query.rows.first().assetName)
        assertFalse(firstExec.result.toString().contains("anchor"))
        assertFalse(firstExec.result.toString().contains("tool_cards"))

        val nextPlan = plan("query_records", JSONObject(args.toString())
            .put("after", firstExec.result.getJSONObject("next_cursor")))
        val secondExec = engine.executeWithReceipt(nextPlan, register(nextPlan))
        val secondQuery = requireNotNull(secondExec.card?.query)
        assertEquals(1, secondQuery.returnedCount)
        assertFalse(secondQuery.hasMore)

        val emptyPlan = plan("query_records", JSONObject().put("keyword", "不存在的关键词"))
        val emptyExec = engine.executeWithReceipt(emptyPlan, register(emptyPlan))
        assertEquals(AiToolStatus.EMPTY, emptyExec.card?.status)
        assertEquals(0, emptyExec.card?.query?.returnedCount)

        val targetId = query.rows.first().recordId
        val readPlan = plan("get_record", JSONObject().put("record_id", targetId))
        val readExec = engine.executeWithReceipt(readPlan, register(readPlan))
        assertEquals(AiToolCardType.RECORD_READ, readExec.card?.type)
        assertEquals(targetId, readExec.card?.after?.recordId)
        assertEquals("咖啡 第0笔", readExec.card?.after?.description)

        val optionsPlan = plan("record_options", JSONObject())
        val optionsOp = register(optionsPlan)
        val optionsExec = engine.executeWithReceipt(optionsPlan, optionsOp)
        assertEquals(AiToolCardType.OPTIONS, optionsExec.card?.type)
        assertEquals(1, optionsExec.card?.options?.assetCount)
        assertTrue((optionsExec.card?.options?.categoryCount ?: 0) > 0)
        assertEquals(requireNotNull(db.getCurrentLedger()).name, optionsExec.card?.options?.ledgerName)
        assertEquals("success", AiRecordAuditStore(db.readableDatabase).state(optionsOp))
        assertSame("read/card snapshots must not close the engine database connection", readableBefore, db.readableDatabase)
        assertSame("transaction writes must keep the same open helper connection", readableBefore, db.writableDatabase)
    }

    @Test fun executeWithReceipt_rollsBackWriteAuditAndReceiptCallbackTogether() {
        val createPlan = plan("create_record", creation("12.50"))
        val op = register(createPlan)
        val before = db.getAllRecords().size
        assertThrows(IllegalStateException::class.java) {
            engine.executeWithReceipt(createPlan, op) {
                throw IllegalStateException("receipt persistence failed")
            }
        }
        assertEquals("receipt callback failure must roll back the record", before, db.getAllRecords().size)
        assertEquals("audit success must roll back with the write", "proposed",
            AiRecordAuditStore(db.readableDatabase).state(op))

        val destination = db.addAsset(Asset(name = "Rollback destination", amount = 0.0))
        val transferArgs = JSONObject().put("date", "2026-10-04").put("type", 2).put("amount", "1.00")
            .put("asset_id", assetId).put("destination_asset_id", destination)
        val transferId = execute("create_record", transferArgs).getLong("record_id")
        val photo = createPhoto("ai-transfer-rollback")
        val transfer = requireNotNull(db.getRecordById(transferId)).apply {
            photoUri = photo.second
            photoUris = listOf(photo.second)
        }
        assertEquals(1, db.updateRecord(transfer))
        val deletePlan = plan("delete_record", JSONObject().put("record_id", transferId))
        val deleteOp = register(deletePlan)
        assertThrows(IllegalStateException::class.java) {
            engine.executeWithReceipt(deletePlan, deleteOp) {
                throw IllegalStateException("receipt persistence failed")
            }
        }
        assertNotNull(db.getRecordById(transferId))
        assertTrue(photo.first.exists())
    }

    @Test fun recordAnchor_changesWhenRecordEditedOrDeleted() {
        val id = execute("create_record", creation()).getLong("record_id")
        val original = requireNotNull(db.getRecordById(id))
        val anchor = AiRecordAnchor.of(original)
        assertEquals(1, db.updateRecord(original.copy(amount = 20.0)))
        val edited = requireNotNull(db.getRecordById(id))
        assertNotEquals(anchor, AiRecordAnchor.of(edited))
        execute("delete_record", JSONObject().put("record_id", id))
        assertNull(db.getRecordById(id))
    }

    private fun createPhoto(name: String): Pair<File, String> {
        val file = File(context.filesDir, "record_photos/$name.jpg").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3))
        }
        photoFixtures += file
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file).toString()
        return file to uri
    }
}
