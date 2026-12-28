package com.example.cardtally.database

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Record
import com.example.cardtally.model.RecurringRecord
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.util.LedgerSession
import com.example.cardtally.util.Money
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class DatabaseHelperRecurringRecordTest {
    private lateinit var context: Context
    private lateinit var database: DatabaseHelper
    private var previousLedgerId: Long? = null

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        context = InstrumentationRegistry.getInstrumentation().targetContext
        previousLedgerId = LedgerSession.getCurrentId(context)
        context.deleteDatabase(DATABASE_NAME)
        database = DatabaseHelper(context)
        LedgerSession.setCurrentId(context, database.getMasterLedgerId())
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(DATABASE_NAME)
        LedgerSession.setCurrentId(context, previousLedgerId ?: -1L)
    }

    @Test
    fun processingDueTemplate_createsMissedDatesOnceAndAdvancesNextDate() {
        val assetId = database.addAsset(Asset(name = "Wallet", amount = 1_000.0))
        val category = database.getCategoryTreeByType(0).first { it.parentId != null && database.getCategoryTreeByType(0).none { child -> child.parentId == it.id } }
        database.saveRecurringRecord(
            RecurringRecord(
                type = 0,
                name = "Daily coffee",
                amountMinor = Money.toMinor(10.0)!!,
                categoryId = category.id,
                categoryName = category.name,
                assetId = assetId,
                assetSource = "Wallet",
                frequency = RecurringRecord.DAILY,
                startDate = "2026-09-15",
                nextDueDate = "2026-09-15"
            )
        )

        assertEquals(3, database.processDueRecurringRecords("2026-09-17"))
        assertEquals(0, database.processDueRecurringRecords("2026-09-17"))
        assertEquals(3, database.getAllRecords().size)
        assertEquals(970.0, database.getAllAssets().single().amount, 0.0)
        assertEquals("2026-09-18", database.getRecurringRecords().single().nextDueDate)
    }

    @Test
    fun monthly31AndYearlyLeapDay_skipDatesThatDoNotExist() {
        val category = database.getCategoryTreeByType(0).first { it.parentId != null && database.getCategoryTreeByType(0).none { child -> child.parentId == it.id } }
        database.saveRecurringRecord(
            RecurringRecord(
                type = 0,
                name = "Month end day 31",
                amountMinor = 100,
                categoryId = category.id,
                categoryName = category.name,
                frequency = RecurringRecord.MONTHLY,
                monthlyDay = 31,
                startDate = "2026-01-31",
                nextDueDate = "2026-01-31"
            )
        )
        database.saveRecurringRecord(
            RecurringRecord(
                type = 0,
                name = "Leap day",
                amountMinor = 100,
                categoryId = category.id,
                categoryName = category.name,
                frequency = RecurringRecord.YEARLY,
                yearlyMonth = 2,
                yearlyDay = 29,
                startDate = "2028-02-29",
                nextDueDate = "2028-02-29"
            )
        )

        assertEquals(2, database.processDueRecurringRecords("2026-04-01"))
        assertEquals("2026-05-31", database.getRecurringRecords().first { it.name == "Month end day 31" }.nextDueDate)
        database.processDueRecurringRecords("2030-03-01")
        val records = database.getRecurringRecords()
        assertEquals("2030-03-31", records.first { it.name == "Month end day 31" }.nextDueDate)
        assertEquals("2032-02-29", records.first { it.name == "Leap day" }.nextDueDate)
    }

    @Test
    fun repairInvalidMonthEndDueDate_movesToTheCurrentMonthEnd() {
        val category = database.getCategoryTreeByType(0).first { it.parentId != null && database.getCategoryTreeByType(0).none { child -> child.parentId == it.id } }
        database.saveRecurringRecord(
            RecurringRecord(
                type = 0,
                name = "Stale month end",
                amountMinor = 100,
                categoryId = category.id,
                categoryName = category.name,
                frequency = RecurringRecord.MONTHLY,
                monthlyDay = 0,
                startDate = "2026-09-01",
                nextDueDate = "2026-09-21"
            )
        )

        assertEquals(1, database.repairInvalidRecurringNextDueDates())
        assertEquals("2026-09-30", database.getRecurringRecords().single().nextDueDate)
        assertEquals(2, database.processDueRecurringRecords("2026-10-31"))
        assertEquals(listOf("2026-09-30", "2026-10-31"), database.getAllRecords().map { it.date }.sorted())
        assertEquals("2026-11-30", database.getRecurringRecords().single().nextDueDate)
    }

    @Test
    fun transferTemplate_generatesRecordWithBothAssets() {
        val sourceId = database.addAsset(Asset(name = "Source", amount = 100.0))
        val destinationId = database.addAsset(Asset(name = "Destination", amount = 0.0))
        database.saveRecurringRecord(
            RecurringRecord(
                type = 2,
                name = "Move money",
                amountMinor = 1_000,
                assetId = sourceId,
                assetSource = "Source",
                destinationAssetId = destinationId,
                destinationAssetSource = "Destination",
                frequency = RecurringRecord.DAILY,
                startDate = "2026-09-19",
                nextDueDate = "2026-09-19"
            )
        )

        assertEquals(1, database.processDueRecurringRecords("2026-09-19"))
        val record = database.getAllRecords().single()
        assertEquals(2, record.type)
        assertEquals(sourceId, record.assetId)
        assertEquals(destinationId, record.destinationAssetId)
    }

    @Test
    fun transferBalanceOrProgressFailure_rollsBackOnlyThatOccurrenceAndRetryCommitsItOnce() {
        val sourceId = database.addAsset(Asset(name = "Source", amount = 100.0))
        val destinationId = database.addAsset(Asset(name = "Destination", amount = 0.0))
        val templateId = database.saveRecurringRecord(
            RecurringRecord(
                type = 2,
                name = "Move money",
                amountMinor = 1_000,
                assetId = sourceId,
                destinationAssetId = destinationId,
                startDate = "2026-09-19",
                nextDueDate = "2026-09-19",
                endDate = "2026-09-20"
            )
        )
        database.writableDatabase.execSQL(
            "CREATE TRIGGER fail_progress BEFORE UPDATE OF next_due_date ON recurring_records " +
                "WHEN OLD.id = $templateId AND OLD.next_due_date = '2026-09-20' " +
                "BEGIN SELECT RAISE(ABORT, 'injected failure'); END"
        )

        fun assertOnlyFirstOccurrenceCommitted() {
            assertEquals("2026-09-19", database.getAllRecords().single().date)
            assertEquals(90.0, assetBalance(sourceId), 0.0)
            assertEquals(10.0, assetBalance(destinationId), 0.0)
            val pending = database.getRecurringRecordById(templateId)!!
            assertEquals("2026-09-20", pending.nextDueDate)
            assertEquals("2026-09-19", RecurringProgress.read(database.readableDatabase, templateId)?.lastCompleted)
            assertTrue(pending.enabled)
        }

        assertEquals(1, database.processDueRecurringRecordsForAllLedgers("2026-09-30"))
        assertOnlyFirstOccurrenceCommitted()
        database.writableDatabase.execSQL("DROP TRIGGER fail_progress")
        database.writableDatabase.execSQL(
            "CREATE TRIGGER fail_credit BEFORE UPDATE OF amount ON assets WHEN OLD.id = $destinationId " +
                "BEGIN SELECT RAISE(ABORT, 'injected failure'); END"
        )
        assertEquals(
            setOf(templateId),
            database.processDueRecurringRecordsForWorker("2026-09-30").failedTemplateIds
        )
        assertOnlyFirstOccurrenceCommitted()
        database.writableDatabase.execSQL("DROP TRIGGER fail_credit")

        assertEquals(1, database.processDueRecurringRecordsForAllLedgers("2026-09-30"))
        assertTrue(database.processDueRecurringRecordsForWorker("2026-09-30").failedTemplateIds.isEmpty())
        assertEquals(listOf("2026-09-19", "2026-09-20"), database.getAllRecords().map { it.date }.sorted())
        assertEquals(80.0, assetBalance(sourceId), 0.0)
        assertEquals(20.0, assetBalance(destinationId), 0.0)
        val expired = database.getRecurringRecordById(templateId)!!
        assertEquals("2026-09-21", expired.nextDueDate)
        assertFalse(expired.enabled)
    }

    @Test
    fun staleTemplateSave_doesNotReopenACompletedOccurrence() {
        val id = database.saveRecurringRecord(
            RecurringRecord(
                name = "Daily",
                amountMinor = 200,
                categoryName = "Food",
                startDate = "2026-09-19",
                nextDueDate = "2026-09-19"
            )
        )
        val draft = database.getRecurringRecordById(id)!!
        assertEquals(1, database.processDueRecurringRecordsForAllLedgers("2026-09-19"))

        database.saveRecurringRecord(draft.copy(note = "Edited note"))

        assertEquals("2026-09-20", database.getRecurringRecordById(id)?.nextDueDate)
        assertEquals(0, database.processDueRecurringRecordsForAllLedgers("2026-09-19"))
        assertEquals(1, database.processDueRecurringRecordsForAllLedgers("2026-09-20"))
        assertEquals("Edited note", database.getAllRecords().single { it.date == "2026-09-20" }.description)
    }

    @Test
    fun expiredAndDeletedLedgerTemplates_doNotGenerateAndLeaveAnUnsetSelectionUntouched() {
        val expired = database.saveRecurringRecord(
            RecurringRecord(
                name = "Expired before the next valid day",
                amountMinor = 100,
                categoryName = "Food",
                frequency = RecurringRecord.MONTHLY,
                monthlyDay = 31,
                startDate = "2026-02-01",
                nextDueDate = "2026-02-01",
                endDate = "2026-02-28"
            )
        )
        val deletedLedger = database.addLedgerWithAssetPool("Temporary ledger")
        database.saveRecurringRecord(
            RecurringRecord(
                ledgerId = deletedLedger,
                name = "Orphan template",
                amountMinor = 100,
                categoryName = "Food",
                startDate = "2026-01-01",
                nextDueDate = "2026-01-01"
            )
        )
        assertTrue(database.deleteLedgers(setOf(deletedLedger)))
        LedgerSession.setCurrentId(context, -1L)

        assertEquals(0, database.processDueRecurringRecordsForAllLedgers("2026-03-31"))
        assertEquals(0, database.repairInvalidRecurringNextDueDates())
        assertNull(database.getEarliestRecurringDueDate())
        assertNull(LedgerSession.getCurrentId(context))
        val template = database.getRecurringRecordById(expired)!!
        assertFalse(template.enabled)
        assertEquals("2026-03-31", template.nextDueDate)
    }

    @Test
    fun concurrentHelpersAndOrdinaryAdds_keepProgressAndIndependentLedgerSelection() {
        val mainLedgerId = database.getMasterLedgerId()
        val mainAsset = database.addAsset(Asset(name = "Main wallet", amount = 100.0))
        val poolOwner = database.addLedgerWithAssetPool("Shared account owner")
        val targetLedger = database.addLedgerWithAssetPool("Recurring ledger", sharedSourceLedgerId = poolOwner)
        val sharedAsset = DatabaseHelper(context, poolOwner).use {
            it.addAsset(Asset(name = "Shared wallet", amount = 100.0))
        }
        val id = database.saveRecurringRecord(
            RecurringRecord(
                ledgerId = targetLedger,
                name = "Recurring expense",
                amountMinor = 500,
                categoryName = "Food",
                assetId = sharedAsset,
                startDate = "2026-09-18",
                nextDueDate = "2026-09-18"
            )
        )

        val barrier = CyclicBarrier(3)
        val threads = Executors.newFixedThreadPool(2)
        try {
            val results = List(2) {
                threads.submit<Int> {
                    DatabaseHelper(context).use { writer ->
                        writer.writableDatabase
                        barrier.await(10, TimeUnit.SECONDS)
                        writer.processDueRecurringRecordsForAllLedgers("2026-09-20")
                    }
                }
            }
            barrier.await(10, TimeUnit.SECONDS)
            val mainRecord = database.addRecord(Record(date = "2026-09-20", amount = 10.0, category = "Food", assetId = mainAsset))
            LedgerSession.setCurrentId(context, poolOwner)
            val ownerRecord = database.addRecord(Record(date = "2026-09-20", amount = 20.0, category = "Food", assetId = sharedAsset))

            assertEquals(3, results.sumOf { it.get(10, TimeUnit.SECONDS) })
            assertEquals(poolOwner, LedgerSession.getCurrentId(context))
            assertEquals(mainLedgerId, database.getLedgerIdForRecord(mainRecord))
            assertEquals(poolOwner, database.getLedgerIdForRecord(ownerRecord))
            assertEquals("2026-09-21", database.getRecurringRecordById(id)?.nextDueDate)
            DatabaseHelper(context, targetLedger).use { scoped ->
                assertEquals(
                    listOf("2026-09-18", "2026-09-19", "2026-09-20"),
                    scoped.getAllRecords().map { it.date }.sorted()
                )
                assertEquals(
                    65.0,
                    scoped.getAllAssets().single { it.id == sharedAsset }.amount,
                    0.0
                )
            }
            DatabaseHelper(context, mainLedgerId).use { scoped ->
                assertEquals(
                    90.0,
                    scoped.getAllAssets().single { it.id == mainAsset }.amount,
                    0.0
                )
            }
        } finally {
            threads.shutdownNow()
        }
    }

    private fun assetBalance(assetId: Long): Double = database.getAllAssets().single { it.id == assetId }.amount

    @Test
    fun changingCompletedMondayToTuesday_keepsTheImmediatelyFollowingDay() {
        val monday = daily().copy(frequency = RecurringRecord.WEEKLY, weeklyDay = 1)
        val id = database.saveRecurringRecord(monday)
        assertEquals(1, database.processDueRecurringRecordsForAllLedgers(MONDAY))
        val draft = database.getRecurringRecordById(id)!!
        assertEquals("2026-12-21", draft.nextDueDate)
        database.saveRecurringRecord(draft.copy(weeklyDay = 2))
        assertEquals(TUESDAY, database.getRecurringRecordById(id)?.nextDueDate)
        assertEquals(1, database.processDueRecurringRecordsForAllLedgers(TUESDAY))
        assertEquals(listOf(MONDAY, TUESDAY), database.getAllRecords().map { it.date }.sorted())
    }

    @Test
    fun movingStartForwardAndBackAcrossReopen_neverRegeneratesCompletedDay() {
        val id = database.saveRecurringRecord(daily())
        assertEquals(1, database.processDueRecurringRecordsForAllLedgers(MONDAY))
        database.saveRecurringRecord(database.getRecurringRecordById(id)!!.copy(startDate = TUESDAY))
        DatabaseHelper(context).use { reopened ->
            reopened.saveRecurringRecord(reopened.getRecurringRecordById(id)!!.copy(startDate = MONDAY))
            assertEquals(TUESDAY, reopened.getRecurringRecordById(id)?.nextDueDate)
            assertEquals(0, reopened.processDueRecurringRecordsForAllLedgers(MONDAY))
            assertEquals(MONDAY, reopened.getAllRecords().single().date)
            assertTrue(reopened.deleteRecurringRecord(id))
            assertNull(RecurringProgress.read(reopened.readableDatabase, id))
        }
    }

    @Test
    fun unexecutedTemplatesCanStartTodayAndLegacyAccountOrNoteEditsKeepTheCursor() {
        val id = database.saveRecurringRecord(daily().copy(startDate = TUESDAY))
        val draft = database.getRecurringRecordById(id)!!.copy(startDate = MONDAY)
        assertTrue(database.saveRecurringEdit(draft) { MONDAY } is RecurringSaveResult.Saved)
        assertEquals(1, database.processDueRecurringRecordsForAllLedgers(MONDAY))
        val legacy = legacyDaily()
        val wallet = database.addAsset(Asset(name = "Wallet", amount = 100.0))
        val edited = legacy.copy(note = "Updated", assetId = wallet, nextDueDate = "2020-01-01")
        assertTrue(database.saveRecurringEdit(edited) { MONDAY } is RecurringSaveResult.Saved)
        assertEquals(legacy.nextDueDate, database.getRecurringRecordById(legacy.id)?.nextDueDate)
        assertNull(RecurringProgress.read(database.readableDatabase, legacy.id))
    }

    @Test
    fun unknownLegacyHistory_showsActualFirstDateAndCancelOrSkipNeverInventsCompletion() {
        val legacy = legacyDaily()
        val edited = legacy.copy(startDate = "2026-11-30", frequency = RecurringRecord.WEEKLY, weeklyDay = 1)
        val prompt = database.saveRecurringEdit(edited) { MONDAY } as RecurringSaveResult.ChooseStart
        assertEquals(MONDAY, prompt.today)
        assertEquals("2026-12-21", prompt.firstIfSkipped)
        assertEquals(legacy, database.getRecurringRecordById(legacy.id))
        assertNull(RecurringProgress.read(database.readableDatabase, legacy.id))
        val ending = database.saveRecurringEdit(edited.copy(endDate = MONDAY)) { MONDAY }
            as RecurringSaveResult.ChooseStart
        assertNull(ending.firstIfSkipped)
        database.saveRecurringEdit(edited, RecurringStartChoice(prompt, includeToday = false)) { MONDAY }
        assertEquals("2026-12-21", database.getRecurringRecordById(legacy.id)?.nextDueDate)
        assertEquals(RecurringProgress(effectiveFrom = TUESDAY), RecurringProgress.read(database.readableDatabase, legacy.id))
        assertEquals(0, database.processDueRecurringRecordsForAllLedgers(MONDAY))
        assertTrue(database.saveRecurringEdit(legacy) { MONDAY } is RecurringSaveResult.Saved)
        assertEquals(TUESDAY, database.getRecurringRecordById(legacy.id)?.nextDueDate)
    }

    @Test
    fun includeTodayDoesNotBackfillAndAnOvernightChoiceNeedsFreshConfirmation() {
        val legacy = legacyDaily()
        val draft = legacy.copy(startDate = "2026-11-30")
        val prompt = database.saveRecurringEdit(draft) { MONDAY } as RecurringSaveResult.ChooseStart
        val afterMidnight = database.saveRecurringEdit(draft, RecurringStartChoice(prompt, true)) { TUESDAY }
            as RecurringSaveResult.ChooseStart
        assertEquals(TUESDAY, afterMidnight.today)
        database.saveRecurringEdit(draft, RecurringStartChoice(afterMidnight, true)) { TUESDAY }
        assertEquals(1, database.processDueRecurringRecordsForAllLedgers(TUESDAY))
        assertEquals(TUESDAY, database.getAllRecords().single().date)
        assertEquals(RecurringProgress(lastCompleted = TUESDAY), RecurringProgress.read(database.readableDatabase, legacy.id))
    }

    @Test
    fun extendingAnExpiredLegacyTaskToYesterday_doesNotReopenElapsedDates() {
        val today = "2026-12-17"
        val id = database.saveRecurringRecord(
            daily().copy(endDate = MONDAY, nextDueDate = TUESDAY, enabled = false)
        )
        database.writableDatabase.delete("recurring_progress", "template_id = ?", arrayOf(id.toString()))
        val legacy = database.getRecurringRecordById(id)!!
        val draft = legacy.copy(endDate = "2026-12-16", enabled = true)
        assertEquals(RecurringSaveResult.Saved(id), database.saveRecurringEdit(draft) { today })
        assertEquals(0, database.processDueRecurringRecordsForAllLedgers(today))
        assertTrue(database.getAllRecords().isEmpty())
        assertFalse(database.getRecurringRecordById(id)!!.enabled)
        assertNull(RecurringProgress.read(database.readableDatabase, id))

        val reopened = database.saveRecurringEdit(draft.copy(endDate = null)) { today }
        assertTrue(reopened is RecurringSaveResult.ChooseStart)
        val unchanged = legacyDaily()
        database.saveRecurringEdit(unchanged.copy(note = "Keep existing schedule")) { today }
        assertEquals(4, database.processDueRecurringRecordsForAllLedgers(today))
    }

    @Test
    fun overnightChoiceWithNoRemainingDate_leavesTheOriginalTaskUntouched() {
        val legacy = legacyDaily()
        val draft = legacy.copy(frequency = RecurringRecord.WEEKLY, weeklyDay = 1, endDate = MONDAY)
        val prompt = database.saveRecurringEdit(draft) { MONDAY } as RecurringSaveResult.ChooseStart
        assertNull(prompt.firstIfSkipped)
        for (includeToday in listOf(true, false)) {
            val result = database.saveRecurringEdit(draft, RecurringStartChoice(prompt, includeToday)) { TUESDAY }
            assertEquals(RecurringSaveResult.DateChanged, result)
            assertEquals(legacy, database.getRecurringRecordById(legacy.id))
            assertNull(RecurringProgress.read(database.readableDatabase, legacy.id))
            assertTrue(database.getAllRecords().isEmpty())
        }
    }

    @Test
    fun workerCompletingDuringPrompt_preventsSecondBillOnConfirmation() {
        val legacy = legacyDaily()
        val draft = legacy.copy(startDate = "2026-12-01", frequency = RecurringRecord.WEEKLY, weeklyDay = 1)
        val prompt = database.saveRecurringEdit(draft) { MONDAY } as RecurringSaveResult.ChooseStart
        DatabaseHelper(context).use { worker ->
            assertTrue(worker.processDueRecurringRecordsForWorker(MONDAY).failedTemplateIds.isEmpty())
        }
        database.saveRecurringEdit(draft, RecurringStartChoice(prompt, true)) { MONDAY }
        assertEquals(0, database.processDueRecurringRecordsForAllLedgers(MONDAY))
        assertEquals(MONDAY, database.getAllRecords().single().date)
        assertEquals("2026-12-21", database.getRecurringRecordById(legacy.id)?.nextDueDate)
        assertEquals(RecurringProgress(lastCompleted = MONDAY), RecurringProgress.read(database.readableDatabase, legacy.id))
    }

    @Test
    fun workerRetryAfterArchivedAssetFailure_preservesOccurrenceUntilUnarchived() {
        val wallet = database.addAsset(Asset(name = "Archived recurring wallet", amount = 100.0))
        val category = database.getCategoryTreeByType(0)
            .first { it.parentId != null && database.getCategoryTreeByType(0).none { child -> child.parentId == it.id } }
        val id = database.saveRecurringRecord(RecurringRecord(
            type = 0,
            name = "Blocked expense",
            amountMinor = Money.toMinor(10.0)!!,
            categoryId = category.id,
            categoryName = category.name,
            assetId = wallet,
            assetSource = "Archived recurring wallet",
            startDate = MONDAY,
            nextDueDate = MONDAY
        ))
        database.archiveAsset(wallet)

        val failedRun = database.processDueRecurringRecordsForWorker(MONDAY)
        assertEquals(setOf(id), failedRun.failedTemplateIds)
        assertTrue(database.getAllRecords().isEmpty())
        val pending = database.getRecurringRecordById(id)!!
        assertEquals(MONDAY, pending.nextDueDate)
        assertTrue(pending.enabled)
        assertNull(RecurringProgress.read(database.readableDatabase, id)?.lastCompleted)
        assertEquals(100.0, activeOrArchivedAmount(wallet), 0.0)

        assertTrue(database.unarchiveAsset(wallet))
        assertTrue(database.processDueRecurringRecordsForWorker(MONDAY).failedTemplateIds.isEmpty())
        assertTrue(database.processDueRecurringRecordsForWorker(MONDAY).failedTemplateIds.isEmpty())
        val records = database.getAllRecords()
        assertEquals(1, records.size)
        assertEquals(MONDAY, records.single().date)
        assertEquals(90.0, assetBalance(wallet), 0.0)
        assertEquals(TUESDAY, database.getRecurringRecordById(id)?.nextDueDate)
        assertEquals(MONDAY, RecurringProgress.read(database.readableDatabase, id)?.lastCompleted)
    }

    @Test
    fun disabledTemplateIsNotProcessedByWorkerAndKeepsItsSchedule() {
        val id = database.saveRecurringRecord(daily().copy(enabled = false))
        assertNull(database.getEarliestRecurringDueDate())

        assertTrue(database.processDueRecurringRecordsForWorker(MONDAY).failedTemplateIds.isEmpty())
        assertTrue(database.getAllRecords().isEmpty())
        val unchanged = database.getRecurringRecordById(id)!!
        assertFalse(unchanged.enabled)
        assertEquals(MONDAY, unchanged.nextDueDate)
        assertNull(RecurringProgress.read(database.readableDatabase, id)?.lastCompleted)
    }

    @Test
    fun sameBatchLocalFailureDoesNotBlockHealthyTaskOrItsNextSchedule() {
        val healthyWallet = database.addAsset(Asset(name = "Healthy wallet", amount = 100.0))
        val blockedWallet = database.addAsset(Asset(name = "Blocked wallet", amount = 100.0))
        val category = database.getCategoryTreeByType(0)
            .first { it.parentId != null && database.getCategoryTreeByType(0).none { child -> child.parentId == it.id } }
        val healthyId = database.saveRecurringRecord(RecurringRecord(
            type = 0,
            name = "Healthy task",
            amountMinor = Money.toMinor(10.0)!!,
            categoryId = category.id,
            categoryName = category.name,
            assetId = healthyWallet,
            assetSource = "Healthy wallet",
            startDate = MONDAY,
            nextDueDate = MONDAY
        ))
        val blockedId = database.saveRecurringRecord(RecurringRecord(
            type = 0,
            name = "Blocked task",
            amountMinor = Money.toMinor(10.0)!!,
            categoryId = category.id,
            categoryName = category.name,
            assetId = blockedWallet,
            assetSource = "Blocked wallet",
            startDate = MONDAY,
            nextDueDate = MONDAY
        ))
        database.archiveAsset(blockedWallet)

        val run = database.processDueRecurringRecordsForWorker(MONDAY)
        assertEquals(setOf(blockedId), run.failedTemplateIds)
        assertEquals(1, run.generated)
        val records = database.getAllRecords()
        assertEquals(1, records.size)
        assertEquals(MONDAY, records.single().date)
        assertEquals(90.0, assetBalance(healthyWallet), 0.0)
        assertEquals(100.0, activeOrArchivedAmount(blockedWallet), 0.0)
        assertEquals(TUESDAY, database.getRecurringRecordById(healthyId)?.nextDueDate)
        val blocked = database.getRecurringRecordById(blockedId)!!
        assertEquals(MONDAY, blocked.nextDueDate)
        assertTrue(blocked.enabled)
        assertNull(RecurringProgress.read(database.readableDatabase, blockedId)?.lastCompleted)

        val plan = database.getRecurringSchedulePlan(run.failedTemplateIds, MONDAY)
        assertEquals(TUESDAY, plan.earliestHealthyDueDate)
        assertTrue(plan.hasPendingFailures)
    }

    @Test
    fun laterHealthyTaskRemainsSeparatedFromPendingFailure() {
        val healthyWallet = database.addAsset(Asset(name = "Later healthy wallet", amount = 100.0))
        val blockedWallet = database.addAsset(Asset(name = "Later blocked wallet", amount = 100.0))
        val category = database.getCategoryTreeByType(0)
            .first { it.parentId != null && database.getCategoryTreeByType(0).none { child -> child.parentId == it.id } }
        val healthyId = database.saveRecurringRecord(RecurringRecord(
            type = 0,
            name = "Tomorrow task",
            amountMinor = Money.toMinor(10.0)!!,
            categoryId = category.id,
            categoryName = category.name,
            assetId = healthyWallet,
            assetSource = "Later healthy wallet",
            startDate = TUESDAY,
            nextDueDate = TUESDAY
        ))
        val blockedId = database.saveRecurringRecord(RecurringRecord(
            type = 0,
            name = "Today blocked task",
            amountMinor = Money.toMinor(10.0)!!,
            categoryId = category.id,
            categoryName = category.name,
            assetId = blockedWallet,
            assetSource = "Later blocked wallet",
            startDate = MONDAY,
            nextDueDate = MONDAY
        ))
        database.archiveAsset(blockedWallet)

        val run = database.processDueRecurringRecordsForWorker(MONDAY)
        assertEquals(setOf(blockedId), run.failedTemplateIds)
        assertTrue(database.getAllRecords().isEmpty())
        val plan = database.getRecurringSchedulePlan(run.failedTemplateIds, MONDAY)
        assertEquals(TUESDAY, plan.earliestHealthyDueDate)
        assertTrue(plan.hasPendingFailures)
        assertEquals(TUESDAY, database.getRecurringRecordById(healthyId)?.nextDueDate)
        val blocked = database.getRecurringRecordById(blockedId)!!
        assertEquals(MONDAY, blocked.nextDueDate)
        assertTrue(blocked.enabled)
    }

    @Test
    fun pendingFailureOnlyPlanHasNoHealthyDueAndNoImmediateRetryState() {
        val blockedWallet = database.addAsset(Asset(name = "Only blocked wallet", amount = 100.0))
        val category = database.getCategoryTreeByType(0)
            .first { it.parentId != null && database.getCategoryTreeByType(0).none { child -> child.parentId == it.id } }
        val blockedId = database.saveRecurringRecord(RecurringRecord(
            type = 0,
            name = "Only blocked task",
            amountMinor = Money.toMinor(10.0)!!,
            categoryId = category.id,
            categoryName = category.name,
            assetId = blockedWallet,
            assetSource = "Only blocked wallet",
            startDate = MONDAY,
            nextDueDate = MONDAY
        ))
        database.archiveAsset(blockedWallet)

        val run = database.processDueRecurringRecordsForWorker(MONDAY)
        assertEquals(setOf(blockedId), run.failedTemplateIds)
        val plan = database.getRecurringSchedulePlan(run.failedTemplateIds, MONDAY)
        assertNull(plan.earliestHealthyDueDate)
        assertTrue(plan.hasPendingFailures)
        val blocked = database.getRecurringRecordById(blockedId)!!
        assertEquals(MONDAY, blocked.nextDueDate)
        assertTrue(blocked.enabled)
        assertNull(RecurringProgress.read(database.readableDatabase, blockedId)?.lastCompleted)
    }

    @Test
    fun disabledFailedTaskIsExcludedFromPendingRetryAndStaysDisabled() {
        val healthyWallet = database.addAsset(Asset(name = "Disable healthy wallet", amount = 100.0))
        val blockedWallet = database.addAsset(Asset(name = "Disable blocked wallet", amount = 100.0))
        val category = database.getCategoryTreeByType(0)
            .first { it.parentId != null && database.getCategoryTreeByType(0).none { child -> child.parentId == it.id } }
        val healthyId = database.saveRecurringRecord(RecurringRecord(
            type = 0,
            name = "Healthy tomorrow task",
            amountMinor = Money.toMinor(10.0)!!,
            categoryId = category.id,
            categoryName = category.name,
            assetId = healthyWallet,
            assetSource = "Disable healthy wallet",
            startDate = TUESDAY,
            nextDueDate = TUESDAY
        ))
        val blockedId = database.saveRecurringRecord(RecurringRecord(
            type = 0,
            name = "Disable blocked task",
            amountMinor = Money.toMinor(10.0)!!,
            categoryId = category.id,
            categoryName = category.name,
            assetId = blockedWallet,
            assetSource = "Disable blocked wallet",
            startDate = MONDAY,
            nextDueDate = MONDAY
        ))
        database.archiveAsset(blockedWallet)
        val run = database.processDueRecurringRecordsForWorker(MONDAY)
        assertEquals(setOf(blockedId), run.failedTemplateIds)

        assertTrue(database.setRecurringEnabled(blockedId, false))
        val plan = database.getRecurringSchedulePlan(run.failedTemplateIds, MONDAY)
        assertEquals(TUESDAY, plan.earliestHealthyDueDate)
        assertFalse(plan.hasPendingFailures)
        val nextRun = database.processDueRecurringRecordsForWorker(MONDAY)
        assertTrue(nextRun.failedTemplateIds.isEmpty())
        assertFalse(database.getRecurringRecordById(blockedId)!!.enabled)
        assertEquals(MONDAY, database.getRecurringRecordById(blockedId)?.nextDueDate)
        assertEquals(TUESDAY, database.getRecurringRecordById(healthyId)?.nextDueDate)
    }

    private fun activeOrArchivedAmount(assetId: Long): Double =
        (database.getAllAssets() + database.getArchivedAssets()).first { it.id == assetId }.amount

    private fun daily() = RecurringRecord(name = "Tea", categoryName = "Food", amountMinor = 500, startDate = MONDAY)

    private fun legacyDaily(): RecurringRecord {
        val id = database.saveRecurringRecord(daily())
        database.writableDatabase.delete("recurring_progress", "template_id = ?", arrayOf(id.toString()))
        return database.getRecurringRecordById(id)!!
    }

    companion object {
        private const val DATABASE_NAME = "CardTally.db"
        private const val MONDAY = "2026-12-14"
        private const val TUESDAY = "2026-12-15"
    }
}
