package com.example.cardtally.util

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Record
import com.example.cardtally.testing.ForegroundHostRule
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.testing.StageDiagnosticInputStream
import com.example.cardtally.testing.StageDiagnosticOutputStream
import com.example.cardtally.testing.TestLifecycleDiagnostics
import com.example.cardtally.testing.TestLifecycleDiagnosticsRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class BackupRecordBalanceMergeTest {
    private val diagnosticsRule = TestLifecycleDiagnosticsRule("backup-record-balance-merge.log")
    private val foregroundHostRule = ForegroundHostRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(diagnosticsRule).around(foregroundHostRule)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun setUp() {
        mark("before:start")
        IsolatedTestGuard.requireIsolatedBuild()
        resetInstallation()
        mark("before:done")
    }

    @After fun tearDown() {
        mark("after:start")
        if (IsolatedTestGuard.isIsolatedBuild) resetInstallation()
        mark("after:done")
    }

    private fun mark(stage: String) = TestLifecycleDiagnostics.stage(stage)

    @Test fun amountEditCannotUpdateBalanceWhileKeepingOriginalRecord() {
        val id = DatabaseHelper(context).use { db ->
            val wallet = db.addAsset(Asset(name = "Wallet", amount = 100.0))
            db.addRecord(expense(10.0, wallet))
        }
        assertTrue(id > 0)
        val original = backup()
        DatabaseHelper(context).use { db ->
            val record = requireNotNull(db.getRecordById(id))
            assertEquals(1, db.updateRecord(record.copy(amount = 20.0)))
            // Even independent rows staged before detecting the conflict must roll back.
            val other = db.addAsset(Asset(name = "Another wallet", amount = 40.0))
            assertTrue(db.addRecord(expense(5.0, other)) > 0)
        }
        assertEquals(8_000L, balances().getValue("Wallet"))
        val edited = backup()

        restoreInNewInstallation(original, withUnrelatedAsset = true)
        assertRejectedWithoutWrites(edited)
        assertEquals(9_000L, balances().getValue("Wallet"))
        assertEquals(10.0, records().single().amount, 0.0)
    }

    @Test fun deletionOfSourceTransferDoesNotChangeEitherRetainedBalance() {
        val id = DatabaseHelper(context).use { db ->
            val wallet = db.addAsset(Asset(name = "Wallet", amount = 100.0))
            val savings = db.addAsset(Asset(name = "Savings", amount = 40.0))
            db.addRecord(transfer(10.0, 2.0, wallet, savings))
        }
        assertTrue(id > 0)
        val original = backup()
        DatabaseHelper(context).use {
            assertEquals(DatabaseHelper.RecordDeletionResult.Deleted, it.deleteRecord(id))
        }
        assertEquals(mapOf("Wallet" to 10_000L, "Savings" to 4_000L), balances())
        val deleted = backup()

        restoreInNewInstallation(original)
        assertRejectedWithoutWrites(deleted)
        assertEquals(mapOf("Wallet" to 8_800L, "Savings" to 5_000L), balances())
        val retained = records().single()
        assertEquals(10.0, retained.amount, 0.0)
        assertEquals(2.0, retained.fee, 0.0)
    }

    @Test fun transferFeeAndEachAccountLinkAreCheckedIndependently() {
        val (original, edited) = DatabaseHelper(context).use { db ->
            val wallet = db.addAsset(Asset(name = "Wallet", amount = 100.0))
            val savings = db.addAsset(Asset(name = "Savings", amount = 40.0))
            val other = db.addAsset(Asset(name = "Other", amount = 30.0))
            val id = db.addRecord(transfer(10.0, 2.0, wallet, savings))
            val originalRecord = requireNotNull(db.getRecordById(id))
            val original = backup()
            val edited = listOf(
                originalRecord.copy(fee = 3.0),
                originalRecord.copy(assetId = other),
                originalRecord.copy(destinationAssetId = other)
            ).map {
                assertEquals(1, db.updateRecord(it))
                backup()
            }

            original to edited
        }

        restoreInNewInstallation(original, withUnrelatedAsset = true)
        edited.forEach(::assertRejectedWithoutWrites)
        assertEquals(8_800L, balances().getValue("Wallet"))
        assertEquals(5_000L, balances().getValue("Savings"))
        assertEquals(3_000L, balances().getValue("Other"))
    }

    @Test fun addingOrRemovingAnAccountLinkOnAnExistingExpenseIsBlocked() {
        val (original, removedLink, addedLink) = DatabaseHelper(context).use { db ->
            val wallet = db.addAsset(Asset(name = "Wallet", amount = 100.0))
            val linked = requireNotNull(db.getRecordById(db.addRecord(expense(10.0, wallet))))
            val unlinked = requireNotNull(db.getRecordById(db.addRecord(expense(5.0))))
            val original = backup()
            assertEquals(1, db.updateRecord(linked.copy(assetId = null)))
            val removedLink = backup()
            assertEquals(1, db.updateRecord(linked))
            assertEquals(1, db.updateRecord(unlinked.copy(assetId = wallet)))
            Triple(original, removedLink, backup())
        }

        restoreInNewInstallation(original, withUnrelatedAsset = true)
        assertRejectedWithoutWrites(removedLink)
        assertRejectedWithoutWrites(addedLink)
        assertEquals(9_000L, balances().getValue("Wallet"))
    }

    @Test fun safeIncrementAndRepeatAllowNonfinancialDifferencesAndDistinctIdenticalBills() {
        val (original, increment) = DatabaseHelper(context).use { db ->
            val wallet = db.addAsset(Asset(name = "Wallet", amount = 100.0))
            val savings = db.addAsset(Asset(name = "Savings", amount = 40.0))
            val retained = requireNotNull(db.getRecordById(db.addRecord(expense(10.0, wallet))))
            val original = backup()
            assertEquals(1, db.updateRecord(retained.copy(description = "Source note")))
            assertTrue(db.addRecord(expense(5.0, wallet)) > 0)
            assertTrue(db.addRecord(expense(5.0, wallet)) > 0)
            assertTrue(db.addRecord(transfer(10.0, 2.0, wallet, savings)) > 0)
            original to backup()
        }

        restoreInNewInstallation(original, withUnrelatedAsset = true)
        val preview = merge(increment, dryRun = true)
        assertEquals(3, preview.records)
        assertEquals(1, preview.different)
        assertEquals(1, records().size)
        assertEquals(3, merge(increment).records)
        assertEquals(0, merge(increment).records)
        assertEquals(4, records().size)
        assertEquals(2, records().count { it.amount == 5.0 })
        assertNull(records().single { it.type == 0 && it.amount == 10.0 }.description)
        assertEquals(mapOf("Unrelated" to 600L, "Wallet" to 6_800L, "Savings" to 5_000L), balances())
    }

    @Test fun netZeroNewBillsMergeWithoutReplacingBalanceOrRemovingLocalOnlyExpense() {
        val (original, increment) = DatabaseHelper(context).use { db ->
            val wallet = db.addAsset(Asset(name = "Wallet", amount = 100.0))
            val original = backup()
            assertTrue(db.addRecord(income(20.0, wallet)) > 0)
            assertTrue(db.addRecord(expense(20.0, wallet)) > 0)
            original to backup()
        }
        assertEquals(10_000L, balances().getValue("Wallet"))

        restoreWithLocalExpense(original)
        val before = financialRows()
        assertEquals(2, merge(increment, dryRun = true).records)
        assertEquals(before, financialRows())
        assertEquals(2, merge(increment).records)
        assertEquals(9_000L, balances().getValue("Wallet"))
        assertEquals(listOf(10.0, 20.0, 20.0), records().map { it.amount }.sorted())
        assertEquals("Local", records().single { it.amount == 10.0 }.description)
        assertRepeatChangesNothing(increment)
    }

    @Test fun netZeroManualAdjustmentsMergeWithoutReplacingBalanceOrRemovingLocalOnlyExpense() {
        val (original, increment) = DatabaseHelper(context).use { db ->
            db.addAsset(Asset(name = "Wallet", amount = 100.0))
            val original = backup()
            val wallet = db.getAllAssets().single()
            db.updateAsset(wallet.copy(amount = 120.0))
            db.updateAsset(wallet.copy(amount = 100.0))
            original to backup()
        }
        assertEquals(10_000L, balances().getValue("Wallet"))

        restoreWithLocalExpense(original)
        val before = financialRows()
        assertEquals(2, merge(increment, dryRun = true).balanceEvents)
        assertEquals(before, financialRows())
        assertEquals(2, merge(increment).balanceEvents)
        assertEquals(9_000L, balances().getValue("Wallet"))
        assertEquals("Local", records().single().description)
        assertRepeatChangesNothing(increment)
    }

    @Test fun netZeroLocalOnlyBillsSurviveAdoptingANewSourceBalance() {
        val (original, increment) = walletBackupWithNewExpense()
        restoreWithNetZeroLocalBills(original)
        assertEquals(10_000L, balances().getValue("Wallet"))

        val before = financialRows()
        val preview = merge(increment, dryRun = true)
        assertEquals(1, preview.records)
        assertEquals(0, preview.balanceConflicts)
        assertEquals(before, financialRows())

        assertEquals(1, merge(increment).records)
        assertEquals(9_000L, balances().getValue("Wallet"))
        val retained = records().filter { it.description == "Local" }
        assertEquals(listOf(0, 1), retained.map { it.type }.sorted())
        assertTrue(retained.all { it.amount == 20.0 })
        assertEquals(10.0, records().single { it.description == "Source" }.amount, 0.0)
        assertRepeatChangesNothing(increment)
    }

    @Test fun netZeroLocalOnlyBillsDoNotBypassExplicitBalanceChoiceAfterAManualAdjustment() {
        val (original, increment) = walletBackupWithNewExpense()
        restoreWithNetZeroLocalBills(original)
        DatabaseHelper(context).use { db ->
            db.updateAsset(db.getAllAssets().single().copy(amount = 80.0))
        }
        assertEquals(8_000L, balances().getValue("Wallet"))

        val before = financialRows()
        for (dryRun in listOf(true, false)) {
            assertThrows(BackupArchiveManager.AssetBalanceConflictException::class.java) {
                merge(increment, dryRun = dryRun)
            }
            assertEquals(before, financialRows())
        }
        val preview = merge(increment, dryRun = true, useBackupBalances = true)
        assertEquals(1, preview.balanceConflicts)
        assertEquals(before, financialRows())
        assertEquals(1, merge(increment, approval = requireNotNull(preview.approval)).balanceConflicts)
        assertEquals(9_000L, balances().getValue("Wallet"))
        assertEquals(3, records().size)
        assertRepeatChangesNothing(increment)
    }

    @Test fun approvalBindsConflictCountIdentityLocalAmountAndPreviousSnapshot() {
        DatabaseHelper(context).use { db ->
            listOf("A", "B").forEach { db.addAsset(Asset(name = it, amount = 100.0)) }
        }
        val original = backup()
        fun adjust(name: String, amount: Double) = DatabaseHelper(context).use { db ->
            db.updateAsset(db.getAllAssets().single { it.name == name }.copy(amount = amount))
        }
        adjust("A", 90.0)
        adjust("B", 90.0)
        val increment = backup()
        restoreInNewInstallation(original)
        val zero = requireNotNull(merge(increment, dryRun = true).approval)
        fun reject(approval: BackupArchiveManager.PreviewApproval) {
            val before = financialRows()
            assertThrows(BackupArchiveManager.PreviewChangedException::class.java) {
                merge(increment, approval = approval)
            }
            assertEquals(before, financialRows())
        }
        adjust("A", 80.0)
        reject(zero)
        val preview = merge(increment, dryRun = true, useBackupBalances = true)
        assertEquals(1, preview.balanceConflicts)
        val approval = requireNotNull(preview.approval)
        assertThrows(BackupArchiveManager.AssetBalanceConflictException::class.java) {
            merge(increment, useBackupBalances = true)
        }
        adjust("B", 70.0)
        reject(approval) // two conflicts
        adjust("A", 100.0)
        reject(approval) // only B
        adjust("B", 100.0)
        reject(approval) // none
        adjust("A", 75.0)
        reject(approval) // same asset, different amount
        adjust("A", 80.0)
        fun snapshot(amount: Long) = DatabaseHelper(context).use { db ->
            db.writableDatabase.execSQL("UPDATE backup_asset_snapshot SET source_amount = ? " +
                "WHERE local_row_id = (SELECT id FROM assets WHERE name = 'A')", arrayOf(amount))
        }
        snapshot(9900)
        reject(approval)
        snapshot(10000)
        assertEquals(1, merge(increment, approval = approval).balanceConflicts)
        assertEquals(mapOf("A" to 9000L, "B" to 9000L), balances())
    }

    @Test fun equalAndOppositeChangesToPreviouslyImportedBillsCannotCancelByAccount() {
        val (original, increment) = DatabaseHelper(context).use { db ->
            val wallet = db.addAsset(Asset(name = "Wallet", amount = 100.0))
            assertTrue(db.addRecord(income(20.0, wallet)) > 0)
            assertTrue(db.addRecord(expense(20.0, wallet)) > 0)
            val original = backup()
            assertTrue(db.addRecord(expense(10.0, wallet)) > 0)
            original to backup()
        }

        restoreInNewInstallation(original)
        DatabaseHelper(context).use { db ->
            db.getAllRecords().forEach { record ->
                assertEquals(1, db.updateRecord(record.copy(amount = 30.0)))
            }
        }
        assertEquals(10_000L, balances().getValue("Wallet"))
        assertRejectedWithoutWrites(increment)
        assertEquals(listOf(30.0, 30.0), records().map { it.amount })
    }

    @Test fun commitRechecksAfterPreviewEvenIfBothBalancesEndUpEqual() {
        val (original, increment) = DatabaseHelper(context).use { db ->
            val wallet = db.addAsset(Asset(name = "Wallet", amount = 100.0))
            val original = backup()
            assertTrue(db.addRecord(expense(10.0, wallet).copy(description = "Source")) > 0)
            original to backup()
        }

        restoreInNewInstallation(original)
        assertEquals(1, merge(increment, dryRun = true).records)
        DatabaseHelper(context).use { db ->
            val wallet = db.getAllAssets().single().id
            assertTrue(db.addRecord(expense(10.0, wallet).copy(description = "Local")) > 0)
        }
        assertRejectedWithoutWrites(increment)
        assertEquals("Local", records().single().description)
        assertEquals(9_000L, balances().getValue("Wallet"))
    }

    @Test fun transferEffectsCannotCancelAcrossAccountsWhenBothBalancesAlreadyEqualTheSource() {
        val (original, increment) = DatabaseHelper(context).use { db ->
            val wallet = db.addAsset(Asset(name = "Wallet", amount = 100.0))
            val savings = db.addAsset(Asset(name = "Savings", amount = 100.0))
            val original = backup()
            assertTrue(db.addRecord(transfer(10.0, 0.0, wallet, savings)) > 0)
            original to backup()
        }
        val sourceBalances = balances()

        restoreInNewInstallation(original)
        DatabaseHelper(context).use { db ->
            val accounts = db.getAllAssets().associateBy { it.name }
            val wallet = accounts.getValue("Wallet").id
            val savings = accounts.getValue("Savings").id
            assertTrue(db.addRecord(transfer(10.0, 0.0, wallet, savings).copy(description = "Local")) > 0)
        }
        assertEquals(sourceBalances, balances())
        assertRejectedWithoutWrites(increment)
        assertEquals("Local", records().single().description)
    }

    @Test fun localOnlyRoundTripTransfersWithAResidualFeeAreNotNetZero() {
        val (original, increment) = DatabaseHelper(context).use { db ->
            val wallet = db.addAsset(Asset(name = "Wallet", amount = 100.0))
            db.addAsset(Asset(name = "Savings", amount = 100.0))
            val original = backup()
            assertTrue(db.addRecord(expense(1.0, wallet)) > 0)
            original to backup()
        }
        val sourceBalances = balances()

        restoreInNewInstallation(original)
        DatabaseHelper(context).use { db ->
            val accounts = db.getAllAssets().associateBy { it.name }
            val wallet = accounts.getValue("Wallet").id
            val savings = accounts.getValue("Savings").id
            assertTrue(db.addRecord(transfer(10.0, 1.0, wallet, savings)) > 0)
            assertTrue(db.addRecord(transfer(10.0, 0.0, savings, wallet)) > 0)
        }
        assertEquals(sourceBalances, balances())
        assertRejectedWithoutWrites(increment)
        assertEquals(2, records().size)
    }

    @Test fun deletionAndIdenticalNewBillCannotBypassTheCheckWithAnUnchangedBalance() {
        val (original, replacement) = DatabaseHelper(context).use { db ->
            val wallet = db.addAsset(Asset(name = "Wallet", amount = 100.0))
            val originalId = db.addRecord(expense(10.0, wallet))
            assertTrue(originalId > 0)
            val original = backup()
            assertTrue(db.deleteRecord(originalId).isSuccess)
            assertTrue(db.addRecord(expense(10.0, wallet)) > originalId)
            original to backup()
        }
        assertEquals(9_000L, balances().getValue("Wallet"))

        restoreInNewInstallation(original)
        assertRejectedWithoutWrites(replacement)
        assertEquals(1, records().size)
        assertEquals(9_000L, balances().getValue("Wallet"))
    }

    @Test fun netZeroNewBillsDoNotHideDeletionOfPreviouslyImportedSourceBills() {
        val (original, replacement) = DatabaseHelper(context).use { db ->
            val wallet = db.addAsset(Asset(name = "Wallet", amount = 100.0))
            val incomeId = db.addRecord(income(20.0, wallet))
            val expenseId = db.addRecord(expense(20.0, wallet))
            assertTrue(incomeId > 0 && expenseId > 0)
            val original = backup()
            assertTrue(db.deleteRecord(expenseId).isSuccess)
            assertTrue(db.deleteRecord(incomeId).isSuccess)
            assertTrue(db.addRecord(income(20.0, wallet)) > expenseId)
            assertTrue(db.addRecord(expense(20.0, wallet)) > expenseId)
            original to backup()
        }
        assertEquals(10_000L, balances().getValue("Wallet"))

        restoreWithLocalExpense(original)
        assertRejectedWithoutWrites(replacement)
        assertEquals(3, records().size)
        assertEquals(9_000L, balances().getValue("Wallet"))
    }

    @Test fun locallyDeletedLinkedRecordIsNotResurrectedByAnUnchangedSnapshot() {
        DatabaseHelper(context).use { db ->
            val wallet = db.addAsset(Asset(name = "Wallet", amount = 100.0))
            assertTrue(db.addRecord(expense(10.0, wallet)) > 0)
        }
        val original = backup()

        restoreInNewInstallation(original)
        val id = records().single().id
        DatabaseHelper(context).use { assertTrue(it.deleteRecord(id).isSuccess) }
        assertRejectedWithoutWrites(original)
        assertTrue(records().isEmpty())
        assertEquals(10_000L, balances().getValue("Wallet"))
    }

    private fun expense(amount: Double, assetId: Long? = null) =
        Record(date = "2026-09-27", amount = amount, category = "餐饮", type = 0, assetId = assetId)

    private fun income(amount: Double, assetId: Long) =
        Record(date = "2026-09-27", amount = amount, category = "工资", type = 1, assetId = assetId)

    private fun transfer(amount: Double, fee: Double, from: Long, to: Long) =
        Record(date = "2026-09-27", amount = amount, type = 2, fee = fee,
            assetId = from, destinationAssetId = to)

    private fun walletBackupWithNewExpense(): Pair<ByteArray, ByteArray> = DatabaseHelper(context).use { db ->
        val wallet = db.addAsset(Asset(name = "Wallet", amount = 100.0))
        val original = backup()
        assertTrue(db.addRecord(expense(10.0, wallet).copy(description = "Source")) > 0)
        original to backup()
    }

    private fun backup(): ByteArray {
        mark("helper:backup:start")
        val manager = BackupArchiveManager(context)
        mark("helper:backup:manager-created")
        return ByteArrayOutputStream().use { raw ->
            mark("helper:backup:buffer-created")
            val output = StageDiagnosticOutputStream(
                raw, prefix = "zip-export", firstWriteLabel = "first", secondWriteLabel = "second"
            )
            mark("helper:backup:stream-created")
            mark("helper:backup:call-export-to")
            manager.exportZipTo(output)
            mark("helper:backup:export-zip-to-returned")
            val bytes = raw.toByteArray()
            mark("helper:backup:bytes-copied")
            bytes
        }.also { mark("helper:backup:done") }
    }

    private fun merge(archive: ByteArray, dryRun: Boolean = false, useBackupBalances: Boolean = false,
                      approval: BackupArchiveManager.PreviewApproval? = null): BackupArchiveManager.MergeResult {
        mark("helper:merge:start")
        val manager = BackupArchiveManager(context)
        mark("helper:merge:manager-created")
        val input = StageDiagnosticInputStream(ByteArrayInputStream(archive), prefix = "merge")
        mark("helper:merge:stream-created")
        mark("helper:merge:call-import-from")
        val result = manager.importFrom(
            input, dryRun = dryRun, useBackupBalances = useBackupBalances, approval = approval
        )
        mark("helper:merge:import-from-returned")
        return result.also { mark("helper:merge:done") }
    }

    private fun assertRejectedWithoutWrites(archive: ByteArray) {
        val baseline = financialRows()
        for (dryRun in listOf(true, false)) {
            for (useBackupBalances in listOf(false, true)) {
                assertThrows(BackupArchiveManager.RecordBalanceConflictException::class.java) {
                    merge(archive, dryRun, useBackupBalances)
                }
                assertEquals(baseline, financialRows())
            }
        }
    }

    private fun assertRepeatChangesNothing(archive: ByteArray) {
        val merged = financialRows()
        for (dryRun in listOf(true, false)) {
            val result = merge(archive, dryRun = dryRun)
            assertEquals(0, result.records)
            assertEquals(0, result.balanceEvents)
            assertEquals(merged, financialRows())
        }
    }

    private fun financialRows(): List<List<List<String?>>> = DatabaseHelper(context).use { helper ->
        val db = helper.readableDatabase
        listOf(
            "SELECT * FROM ledgers ORDER BY id",
            "SELECT * FROM assets ORDER BY id",
            "SELECT * FROM records ORDER BY id",
            "SELECT * FROM asset_balance_events ORDER BY id",
            "SELECT * FROM backup_import_map ORDER BY source_id, table_name, source_row_id",
            "SELECT * FROM backup_asset_snapshot ORDER BY source_id, source_row_id",
            "SELECT COUNT(*) FROM backup_pending_settings"
        ).map { query ->
            db.rawQuery(query, null).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add((0 until cursor.columnCount).map { cursor.getString(it) })
                    }
                }
            }
        }
    }

    private fun balances(): Map<String, Long> = DatabaseHelper(context).use { helper ->
        helper.readableDatabase.rawQuery("SELECT name, amount FROM assets", null).use { cursor ->
            buildMap {
                while (cursor.moveToNext()) put(cursor.getString(0), cursor.getLong(1))
            }
        }
    }

    private fun records(): List<Record> {
        val walletLedger = DatabaseHelper(context).use { helper ->
            val db = helper.readableDatabase
            db.rawQuery(
                "SELECT r.ledger_id FROM records r JOIN assets a " +
                    "ON a.id = r.asset_id OR a.id = r.destination_asset_id " +
                    "WHERE a.name = 'Wallet' ORDER BY r.id LIMIT 1",
                null
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0)
                else db.rawQuery("SELECT ledger_id FROM assets WHERE name = 'Wallet' LIMIT 1", null)
                    .use { assetCursor -> check(assetCursor.moveToFirst()); assetCursor.getLong(0) }
            }
        }
        return DatabaseHelper(context, walletLedger).use { it.getAllRecords() }
    }

    private fun restoreInNewInstallation(archive: ByteArray, withUnrelatedAsset: Boolean = false) {
        mark("helper:restore-installation:start")
        resetInstallation()
        if (withUnrelatedAsset) {
            DatabaseHelper(context).use { db ->
                val unrelated = db.addAsset(Asset(name = "Unrelated", amount = 7.0))
                assertTrue(db.addRecord(expense(1.0, unrelated)) > 0)
            }
        }
        merge(archive)
        mark("helper:restore-installation:done")
    }

    private fun restoreWithLocalExpense(archive: ByteArray) {
        restoreInNewInstallation(archive)
        DatabaseHelper(context).use { db ->
            val wallet = db.getAllAssets().single().id
            assertTrue(db.addRecord(expense(10.0, wallet).copy(description = "Local")) > 0)
        }
        // The local bill can have an import-map entry after exporting, but only under our source.
        backup()
    }

    private fun restoreWithNetZeroLocalBills(archive: ByteArray) {
        restoreInNewInstallation(archive)
        DatabaseHelper(context).use { db ->
            val wallet = db.getAllAssets().single().id
            assertTrue(db.addRecord(income(20.0, wallet).copy(description = "Local")) > 0)
            assertTrue(db.addRecord(expense(20.0, wallet).copy(description = "Local")) > 0)
        }
        backup()
    }

    private fun resetInstallation() {
        mark("helper:reset:delete-db-start")
        context.deleteDatabase("CardTally.db")
        mark("helper:reset:delete-db-done")
        mark("helper:reset:clear-prefs-start")
        context.getSharedPreferences("backup_internal", 0).edit().clear().commit()
        context.getSharedPreferences("ledger_session", 0).edit().clear().commit()
        mark("helper:reset:clear-prefs-done")
    }
}
