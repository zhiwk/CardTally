package com.example.cardtally.database

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Category
import com.example.cardtally.model.Record
import com.example.cardtally.util.recordDeletionBlockedMessage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseHelperRecordDeletionTest {

    private lateinit var databaseHelper: DatabaseHelper

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(DATABASE_NAME)
        databaseHelper = DatabaseHelper(context)
    }

    @After
    fun tearDown() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        databaseHelper.close()
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun deleteExpenseAndUndo_restoresExactRecordAndBalanceOnlyOnce() {
        val assetId = databaseHelper.addAsset(Asset(name = ASSET_NAME, amount = 1_000.0))
        val categoryId = databaseHelper.addCategory(Category(name = "Breakfast", type = EXPENSE_TYPE))
        val recordId = databaseHelper.addRecord(
            Record(
                date = "2026-08-15",
                amount = 100.0,
                category = "Breakfast",
                categoryId = categoryId,
                categoryNameSnapshot = "Breakfast snapshot",
                categoryPathSnapshot = "Food / Breakfast snapshot",
                type = EXPENSE_TYPE,
                description = "Fixture note",
                assetId = assetId,
                assetSource = ASSET_NAME
            )
        )
        val expectedRecord = databaseHelper.getRecordById(recordId)

        val token = (databaseHelper.deleteRecord(recordId, DELETED_AT)
            as? DatabaseHelper.RecordDeletionResult.Undoable)?.token
            ?: throw AssertionError("Expected undoable deletion result")

        assertNull(databaseHelper.getRecordById(recordId))
        assertEquals(1_000.0, activeAssetAmount(assetId), 0.0)
        assertTrue(databaseHelper.undoRecordDeletion(token, DELETED_AT + 1))
        assertEquals(expectedRecord, databaseHelper.getRecordById(recordId))
        assertEquals(900.0, activeAssetAmount(assetId), 0.0)
        assertFalse(databaseHelper.undoRecordDeletion(token, DELETED_AT + 2))
        assertEquals(900.0, activeAssetAmount(assetId), 0.0)
    }

    @Test
    fun deleteIncomeAndUndo_restoresIncomeBalanceSemantics() {
        val assetId = databaseHelper.addAsset(Asset(name = ASSET_NAME, amount = 1_000.0))
        val recordId = databaseHelper.addRecord(
            Record(
                date = "2026-08-15",
                amount = 100.0,
                category = "Salary",
                type = INCOME_TYPE,
                assetId = assetId,
                assetSource = ASSET_NAME
            )
        )

        val token = (databaseHelper.deleteRecord(recordId, DELETED_AT)
            as? DatabaseHelper.RecordDeletionResult.Undoable)?.token
            ?: throw AssertionError("Expected undoable deletion result")

        assertEquals(1_000.0, activeAssetAmount(assetId), 0.0)
        assertTrue(databaseHelper.undoRecordDeletion(token, DELETED_AT + 1))
        assertEquals(1_100.0, activeAssetAmount(assetId), 0.0)
    }

    @Test
    fun archivedLedgerBlocksExpiredDeleteAndUndoWithoutAnySideEffects() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val ledgerId = databaseHelper.addLedger("ZzArchivedDeletionLedger")
        val assetId = databaseHelper.addAsset(Asset(name = "Archived ledger wallet", amount = 1_000.0))
        val categoryId = databaseHelper.addCategory(Category(name = "Archived ledger expense", type = EXPENSE_TYPE))

        DatabaseHelper(context, ledgerId).use { scoped ->
            val firstId = scoped.addRecord(
                Record(
                    date = "2026-12-01",
                    amount = 100.0,
                    category = "Archived ledger expense",
                    categoryId = categoryId,
                    type = EXPENSE_TYPE,
                    assetId = assetId,
                    assetSource = "Archived ledger wallet"
                )
            )
            val token = (scoped.deleteRecord(firstId, DELETED_AT) as? DatabaseHelper.RecordDeletionResult.Undoable)
                ?.token ?: throw AssertionError("Expected an undoable deletion")
            val secondId = scoped.addRecord(
                Record(
                    date = "2026-12-02",
                    amount = 50.0,
                    category = "Archived ledger expense",
                    categoryId = categoryId,
                    type = EXPENSE_TYPE,
                    assetId = assetId,
                    assetSource = "Archived ledger wallet"
                )
            )
            assertTrue(secondId > 0L)
            assertEquals(950.0, activeAssetAmount(assetId), 0.0)
            assertTrue(databaseHelper.archiveLedger(ledgerId))

            val expiry = token.expiresAtEpochMs
            val deleteResult = databaseHelper.deleteRecord(secondId, expiry + 1)
            assertEquals(
                DatabaseHelper.RecordDeletionResult.Blocked(DatabaseHelper.RecordDeletionBlockReason.ARCHIVED_LEDGER),
                deleteResult
            )
            assertEquals(1, databaseHelper.getLedgerRecordCount(ledgerId))
            assertNull(scoped.getRecordById(firstId))
            assertTrue(scoped.getRecordById(secondId) != null)
            assertEquals(950.0, activeAssetAmount(assetId), 0.0)
            assertEquals(1L, scalar("record_deletion_undo"))

            assertFalse(databaseHelper.undoRecordDeletion(token, DELETED_AT + 1))
            assertFalse(databaseHelper.undoRecordDeletion(token, expiry + 1))
            assertEquals(1, databaseHelper.getLedgerRecordCount(ledgerId))
            assertNull(scoped.getRecordById(firstId))
            assertTrue(scoped.getRecordById(secondId) != null)
            assertEquals(950.0, activeAssetAmount(assetId), 0.0)
            assertEquals(1L, scalar("record_deletion_undo"))
            assertEquals(
                context.getString(com.example.cardtally.R.string.record_delete_archived_ledger),
                context.recordDeletionBlockedMessage(DatabaseHelper.RecordDeletionBlockReason.ARCHIVED_LEDGER)
            )
        }
    }

    @Test
    fun deleteAndUndoFromAnotherActiveLedgerPreservesActualRecordLedger() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val ledgerId = databaseHelper.addLedger("ZzActualDeletionLedger")
        val assetId = databaseHelper.addAsset(Asset(name = "Actual ledger wallet", amount = 500.0))
        val categoryId = databaseHelper.addCategory(Category(name = "Actual ledger expense", type = EXPENSE_TYPE))
        val recordId = DatabaseHelper(context, ledgerId).use { scoped ->
            scoped.addRecord(
                Record(
                    date = "2026-12-04",
                    amount = 75.0,
                    category = "Actual ledger expense",
                    categoryId = categoryId,
                    type = EXPENSE_TYPE,
                    assetId = assetId,
                    assetSource = "Actual ledger wallet"
                )
            )
        }
        assertTrue(recordId > 0L)

        val token = (databaseHelper.deleteRecord(recordId, DELETED_AT)
            as? DatabaseHelper.RecordDeletionResult.Undoable)?.token
            ?: throw AssertionError("Expected an undoable deletion")
        assertEquals(500.0, activeAssetAmount(assetId), 0.0)
        assertTrue(databaseHelper.undoRecordDeletion(token, DELETED_AT + 1))

        DatabaseHelper(context, ledgerId).use { scoped ->
            val restored = scoped.getRecordById(recordId)
            assertTrue(restored != null)
            assertEquals(ledgerId, restored?.ledgerId)
        }
        assertEquals(425.0, activeAssetAmount(assetId), 0.0)
    }

    @Test
    fun undoRecordDeletion_afterExpirationIsNoOp() {
        val assetId = databaseHelper.addAsset(Asset(name = ASSET_NAME, amount = 1_000.0))
        val recordId = databaseHelper.addRecord(
            Record(
                date = "2026-08-15",
                amount = 100.0,
                category = "Food",
                type = EXPENSE_TYPE,
                assetId = assetId,
                assetSource = ASSET_NAME
            )
        )
        val token = (databaseHelper.deleteRecord(recordId, DELETED_AT)
            as? DatabaseHelper.RecordDeletionResult.Undoable)?.token
            ?: throw AssertionError("Expected undoable deletion result")

        assertFalse(databaseHelper.undoRecordDeletion(token, token.expiresAtEpochMs))
        assertNull(databaseHelper.getRecordById(recordId))
        assertEquals(1_000.0, activeAssetAmount(assetId), 0.0)
    }

    @Test
    fun protectedCategoryDeletion_stillRejectsChildrenAndRecordReferences() {
        val parentId = databaseHelper.addCategory(Category(name = "Parent", type = EXPENSE_TYPE))
        databaseHelper.addCategory(Category(name = "Child", type = EXPENSE_TYPE, parentId = parentId))
        val referencedId = databaseHelper.addCategory(Category(name = "Referenced", type = EXPENSE_TYPE))
        databaseHelper.addRecord(
            Record(
                date = "2026-08-15",
                amount = 20.0,
                category = "Referenced",
                categoryId = referencedId,
                type = EXPENSE_TYPE
            )
        )

        assertEquals(
            DatabaseHelper.CategoryOperationError.HAS_CHILDREN,
            categoryDeletionError(parentId)
        )
        assertEquals(
            DatabaseHelper.CategoryOperationError.IN_USE_BY_RECORDS,
            categoryDeletionError(referencedId)
        )
    }

    @Test
    fun activeAssetArchivesAndArchivedAssetWithRecordsCannotBePermanentlyDeleted() {
        val assetId = databaseHelper.addAsset(Asset(name = ASSET_NAME, amount = 1_000.0))
        databaseHelper.addRecord(
            Record(
                date = "2026-08-15",
                amount = 20.0,
                category = "Food",
                type = EXPENSE_TYPE,
                assetSource = ASSET_NAME
            )
        )

        databaseHelper.archiveAsset(assetId)

        assertTrue(databaseHelper.getArchivedAssets().any { it.id == assetId })
        assertArchivedAssetDeletionBlocked(assetId)
        assertTrue(databaseHelper.unarchiveAsset(assetId))
        assertFalse(databaseHelper.unarchiveAsset(assetId))
        assertTrue(databaseHelper.getAllAssets().any { it.id == assetId })
    }

    @Test
    fun archivedAssetWithoutRecords_canBePermanentlyDeleted() {
        val assetId = databaseHelper.addAsset(
            Asset(name = "Unused archive", amount = 25.0, isArchived = true)
        )

        assertTrue(databaseHelper.deleteArchivedAsset(assetId))

        assertFalse(databaseHelper.getArchivedAssets().any { it.id == assetId })
    }

    @Test
    fun archivedAssetWithPendingRecordUndo_cannotBePermanentlyDeleted() {
        val assetId = databaseHelper.addAsset(Asset(name = ASSET_NAME, amount = 1_000.0))
        val recordId = databaseHelper.addRecord(
            Record(
                date = "2026-08-15",
                amount = 20.0,
                category = "Food",
                type = EXPENSE_TYPE,
                assetSource = ASSET_NAME
            )
        )
        assertTrue(databaseHelper.deleteRecord(recordId) is DatabaseHelper.RecordDeletionResult.Undoable)
        databaseHelper.archiveAsset(assetId)
        assertArchivedAssetDeletionBlocked(assetId)

        // The destination is protected even when its name changed after the transfer.
        val sourceId = databaseHelper.addAsset(Asset(name = "Transfer source", amount = 1_000.0))
        val destinationId = databaseHelper.addAsset(Asset(name = "Transfer destination", amount = 500.0))
        val transferId = databaseHelper.addRecord(Record(
            date = "2026-08-15", type = 2, amount = 100.0, fee = 5.0,
            assetId = sourceId, destinationAssetId = destinationId
        ))
        assertTrue(transferId > 0)
        assertEquals(895.0, activeAssetAmount(sourceId), 0.0)
        assertEquals(600.0, activeAssetAmount(destinationId), 0.0)
        val destination = databaseHelper.getAllAssets().first { it.id == destinationId }
        assertEquals(1, databaseHelper.updateAsset(destination.copy(name = "Renamed destination")))
        databaseHelper.archiveAsset(destinationId)
        assertArchivedAssetDeletionBlocked(destinationId)

        assertTrue(databaseHelper.unarchiveAsset(destinationId))
        val undoCountBeforeTransferDelete = scalar("record_deletion_undo")
        val transferDelete = databaseHelper.deleteRecord(transferId)
        assertEquals(DatabaseHelper.RecordDeletionResult.Deleted, transferDelete)
        assertNull(databaseHelper.getRecordById(transferId))
        assertEquals(1_000.0, activeAssetAmount(sourceId), 0.0)
        assertEquals(500.0, activeAssetAmount(destinationId), 0.0)
        assertEquals(undoCountBeforeTransferDelete, scalar("record_deletion_undo"))
        assertEquals(DatabaseHelper.RecordDeletionResult.NotFound, databaseHelper.deleteRecord(transferId))
        databaseHelper.archiveAsset(destinationId)
        assertTrue(databaseHelper.deleteArchivedAsset(destinationId))
        assertFalse(databaseHelper.getArchivedAssets().any { it.id == destinationId })
    }

    @Test
    fun deletingTransferWithArchivedEndpoint_isBlockedAndPreservesRecordAndBalances() {
        for (archiveSource in listOf(true, false)) {
            val sourceId = databaseHelper.addAsset(Asset(name = "Source $archiveSource", amount = 1_000.0))
            val destinationId = databaseHelper.addAsset(Asset(name = "Destination $archiveSource", amount = 500.0))
            val transferId = databaseHelper.addRecord(Record(
                date = "2026-08-15", type = 2, amount = 100.0, fee = 5.0,
                assetId = sourceId, destinationAssetId = destinationId
            ))
            assertTrue(transferId > 0)
            val archivedId = if (archiveSource) sourceId else destinationId
            databaseHelper.archiveAsset(archivedId)
            assertTrue(databaseHelper.getArchivedAssets().any { it.id == archivedId })
            val beforeRecord = databaseHelper.getRecordById(transferId)
            val undoBefore = scalar("record_deletion_undo")

            assertEquals(
                DatabaseHelper.RecordDeletionResult.Blocked(
                    DatabaseHelper.RecordDeletionBlockReason.ARCHIVED_ASSET
                ),
                databaseHelper.deleteRecord(transferId)
            )
            assertEquals(beforeRecord, databaseHelper.getRecordById(transferId))
            assertEquals(895.0, activeOrArchivedAmount(sourceId), 0.0)
            assertEquals(600.0, activeOrArchivedAmount(destinationId), 0.0)
            assertEquals(undoBefore, scalar("record_deletion_undo"))
        }
    }

    @Test
    fun deletingRecordLinkedToUnavailableOrArchivedAsset_isBlockedWithoutPartialWrites() {
        val archivedWallet = databaseHelper.addAsset(Asset(name = "Archived wallet", amount = 100.0))
        for (type in 0..1) {
            val recordId = databaseHelper.addRecord(Record(
                date = "2026-08-15", amount = 10.0, category = if (type == 0) "Food" else "Salary",
                type = type, assetId = archivedWallet, assetSource = "Archived wallet"
            ))
            assertTrue(recordId > 0)
        }
        databaseHelper.archiveAsset(archivedWallet)
        assertTrue(databaseHelper.getArchivedAssets().any { it.id == archivedWallet })
        val beforeArchived = databaseHelper.getAllRecords()
        val beforeBalance = activeOrArchivedAmount(archivedWallet)
        val undoBefore = scalar("record_deletion_undo")
        beforeArchived.forEach { record ->
            assertEquals(
                DatabaseHelper.RecordDeletionResult.Blocked(
                    DatabaseHelper.RecordDeletionBlockReason.ARCHIVED_ASSET
                ),
                databaseHelper.deleteRecord(record.id)
            )
        }
        assertEquals(beforeArchived.map { it.id }.toSet(), databaseHelper.getAllRecords().map { it.id }.toSet())
        assertEquals(beforeArchived.first { it.type == 0 }, databaseHelper.getRecordById(beforeArchived.first { it.type == 0 }.id))
        assertEquals(beforeArchived.first { it.type == 1 }, databaseHelper.getRecordById(beforeArchived.first { it.type == 1 }.id))
        assertEquals(beforeBalance, activeOrArchivedAmount(archivedWallet), 0.0)
        assertEquals(undoBefore, scalar("record_deletion_undo"))

        val sourceId = databaseHelper.addAsset(Asset(name = "Orphan source", amount = 1_000.0))
        val destinationId = databaseHelper.addAsset(Asset(name = "Orphan destination", amount = 500.0))
        val transferId = databaseHelper.addRecord(Record(
            date = "2026-08-15", type = 2, amount = 100.0, fee = 5.0,
            assetId = sourceId, destinationAssetId = destinationId
        ))
        databaseHelper.writableDatabase.execSQL(
            "UPDATE records SET destination_asset_id = 999999 WHERE id = ?",
            arrayOf(transferId.toString())
        )
        val beforeTransfer = databaseHelper.getRecordById(transferId)
        assertEquals(
            DatabaseHelper.RecordDeletionResult.Blocked(
                DatabaseHelper.RecordDeletionBlockReason.UNAVAILABLE_ASSET
            ),
            databaseHelper.deleteRecord(transferId)
        )
        assertEquals(beforeTransfer, databaseHelper.getRecordById(transferId))
        assertEquals(895.0, activeAssetAmount(sourceId), 0.0)
        assertEquals(600.0, activeAssetAmount(destinationId), 0.0)
        assertEquals(undoBefore, scalar("record_deletion_undo"))
        assertEquals(DatabaseHelper.RecordDeletionResult.NotFound, databaseHelper.deleteRecord(999_999L))
    }

    private fun assertArchivedAssetDeletionBlocked(assetId: Long) {
        try {
            databaseHelper.deleteArchivedAsset(assetId)
            fail("Expected AssetOperationException")
        } catch (error: DatabaseHelper.AssetOperationException) {
            assertEquals(DatabaseHelper.AssetOperationError.IN_USE_BY_RECORDS, error.error)
        }
        assertTrue(databaseHelper.getArchivedAssets().any { it.id == assetId })
    }

    private fun activeAssetAmount(assetId: Long): Double {
        return databaseHelper.getAllAssets().first { it.id == assetId }.amount
    }

    private fun activeOrArchivedAmount(assetId: Long): Double =
        (databaseHelper.getAllAssets() + databaseHelper.getArchivedAssets()).first { it.id == assetId }.amount

    private fun scalar(table: String): Long =
        databaseHelper.readableDatabase.rawQuery("SELECT COUNT(*) FROM $table", null).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getLong(0)
        }

    private fun categoryDeletionError(categoryId: Long): DatabaseHelper.CategoryOperationError {
        return try {
            databaseHelper.deleteCategory(categoryId)
            fail("Expected CategoryOperationException")
            throw IllegalStateException("Unreachable")
        } catch (error: DatabaseHelper.CategoryOperationException) {
            error.error
        }
    }

    companion object {
        private const val DATABASE_NAME = "CardTally.db"
        private const val ASSET_NAME = "Test wallet"
        private const val EXPENSE_TYPE = 0
        private const val INCOME_TYPE = 1
        private const val DELETED_AT = 10_000L
    }
}
