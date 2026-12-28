package com.example.cardtally.database

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Record
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.util.LedgerSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseHelperLedgerArchiveTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(DATABASE_NAME)
        helper = DatabaseHelper(context)
        LedgerSession.setCurrentId(context, helper.getMasterLedgerId())
    }

    @After
    fun tearDown() {
        helper.close()
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun archiveRestore_preservesHistoryAndAiOwnershipAndRejectsStaleWrites() {
        val firstId = helper.getMasterLedgerId()
        val ledgerId = helper.addLedger("Archive candidate")
        val scoped = DatabaseHelper(context, ledgerId)
        try {
            assertTrue(scoped.addRecord(Record(date = "2026-12-01", amount = 12.0, category = "Food", type = 0)) > 0L)
            val sessionId = scoped.addAiChatSession("Preserved owner")
            val enabledTaskId = insertRecurringTask(ledgerId, "Enabled before archive", enabled = true)
            val disabledTaskId = insertRecurringTask(ledgerId, "Disabled before archive", enabled = false)
            LedgerSession.setCurrentId(context, ledgerId)

            assertTrue(helper.archiveLedger(ledgerId))
            assertEquals(listOf(firstId), helper.getLedgers().map { it.id })
            assertEquals(ledgerId, helper.getArchivedLedgers().single().id)
            assertNotNull(helper.getArchivedLedgers().single().archivedAt)
            assertFalse("archived ledgers cannot be permanently deleted", helper.deleteLedgers(setOf(ledgerId)))
            assertEquals(1, helper.getLedgerRecordCount(ledgerId))
            assertEquals(
                ledgerId,
                requireNotNull(helper.getAiChatSessionAcrossLedgers(sessionId)).ledgerId
            )
            assertEquals(firstId, helper.getCurrentLedger()?.id)
            assertEquals(0, recurringInt(enabledTaskId, "enabled"))
            assertEquals(1, recurringInt(enabledTaskId, "archive_was_enabled"))
            assertEquals(0, recurringInt(disabledTaskId, "enabled"))
            assertEquals(0, recurringInt(disabledTaskId, "archive_was_enabled"))
            assertTrue(
                "a stale scoped helper cannot add to an archived ledger",
                scoped.addRecord(Record(date = "2026-12-02", amount = 3.0, category = "Food", type = 0)) <= 0L
            )

            assertTrue(helper.restoreLedger(ledgerId))
            assertNull(helper.getLedgers().first { it.id == ledgerId }.archivedAt)
            assertEquals(1, helper.getLedgerRecordCount(ledgerId))
            assertEquals(
                ledgerId,
                requireNotNull(helper.getAiChatSessionAcrossLedgers(sessionId)).ledgerId
            )
            assertEquals(1, recurringInt(enabledTaskId, "enabled"))
            assertEquals(0, recurringInt(disabledTaskId, "enabled"))
            assertEquals(-1, recurringIntOrNull(disabledTaskId, "archive_was_enabled"))
        } finally {
            scoped.close()
        }
    }

    @Test
    fun lastActiveLedger_cannotBeArchivedOrDeleted() {
        val firstId = helper.getMasterLedgerId()
        assertFalse(helper.archiveLedger(firstId))
        assertFalse(helper.deleteLedgers(setOf(firstId)))
        assertEquals(listOf(firstId), helper.getLedgers().map { it.id })
    }

    @Test
    fun firstLedger_canBeDeletedWhenAnotherActiveLedgerRemains() {
        val firstId = helper.getDefaultLedgerId()
        val secondId = helper.addLedger("Replacement active ledger")

        assertEquals(DatabaseHelper.LedgerMergeFailure.NONE, helper.validateLedgerMerge(firstId, secondId))
        assertFalse("changed preview must not delete rows", helper.deleteLedgers(
            setOf(firstId),
            expectedRecordCounts = mapOf(firstId to 1),
            expectedRecurringCounts = mapOf(firstId to 0)
        ))
        assertEquals(listOf(firstId, secondId), helper.getLedgers().map { it.id })
        assertTrue(helper.deleteLedgers(setOf(firstId)))
        assertEquals(listOf(secondId), helper.getLedgers().map { it.id })
        assertEquals(secondId, helper.getDefaultLedgerId())
    }

    @Test
    fun archiveLedgers_batchIsAtomicAndPreservesHistorySessionOwnershipAndRecurringState() {
        val retainedId = helper.getLedgers().single().id
        val firstId = helper.addLedger("Batch archive first")
        val secondId = helper.addLedger("Batch archive second")
        val firstScoped = DatabaseHelper(context, firstId)
        val secondScoped = DatabaseHelper(context, secondId)
        try {
            assertTrue(firstScoped.addRecord(Record(date = "2026-12-02", amount = 8.0, category = "Food", type = 0)) > 0L)
            assertTrue(secondScoped.addRecord(Record(date = "2026-12-03", amount = 9.0, category = "Food", type = 0)) > 0L)
            val firstSession = firstScoped.addAiChatSession("First owner")
            val secondSession = secondScoped.addAiChatSession("Second owner")
            val enabledTask = insertRecurringTask(firstId, "First recurring", enabled = true)
            val disabledTask = insertRecurringTask(secondId, "Second recurring", enabled = false)

            assertFalse(
                "a stale history preview rejects the entire archive batch",
                helper.archiveLedgers(
                    setOf(firstId, secondId),
                    expectedRecordCounts = mapOf(firstId to 0, secondId to 1),
                    expectedRecurringCounts = mapOf(firstId to 1, secondId to 1)
                )
            )
            assertEquals(setOf(retainedId, firstId, secondId), helper.getLedgers().map { it.id }.toSet())
            assertTrue(helper.getArchivedLedgers().isEmpty())
            assertEquals(1, recurringInt(enabledTask, "enabled"))

            assertTrue(
                helper.archiveLedgers(
                    setOf(firstId, secondId),
                    expectedRecordCounts = mapOf(firstId to 1, secondId to 1),
                    expectedRecurringCounts = mapOf(firstId to 1, secondId to 1)
                )
            )
            assertEquals(listOf(retainedId), helper.getLedgers().map { it.id })
            assertEquals(setOf(firstId, secondId), helper.getArchivedLedgers().map { it.id }.toSet())
            assertEquals(1, helper.getLedgerRecordCount(firstId))
            assertEquals(1, helper.getLedgerRecordCount(secondId))
            assertEquals(
                firstId,
                requireNotNull(helper.getAiChatSessionAcrossLedgers(firstSession)).ledgerId
            )
            assertEquals(
                secondId,
                requireNotNull(helper.getAiChatSessionAcrossLedgers(secondSession)).ledgerId
            )
            assertEquals(0, recurringInt(enabledTask, "enabled"))
            assertEquals(1, recurringInt(enabledTask, "archive_was_enabled"))
            assertEquals(0, recurringInt(disabledTask, "enabled"))
            assertEquals(0, recurringInt(disabledTask, "archive_was_enabled"))
            assertFalse("replaying a stale batch must be rejected", helper.archiveLedgers(setOf(firstId, secondId)))

            assertTrue(helper.restoreLedger(firstId))
            assertTrue(helper.restoreLedger(secondId))
            assertEquals(1, recurringInt(enabledTask, "enabled"))
            assertEquals(0, recurringInt(disabledTask, "enabled"))
            assertEquals(
                firstId,
                requireNotNull(helper.getAiChatSessionAcrossLedgers(firstSession)).ledgerId
            )
            assertEquals(
                secondId,
                requireNotNull(helper.getAiChatSessionAcrossLedgers(secondSession)).ledgerId
            )
        } finally {
            firstScoped.close()
            secondScoped.close()
        }
    }

    @Test
    fun archiveLedgers_rejectsBatchThatWouldLeaveNoActiveLedgerWithoutPartialWrites() {
        val firstId = helper.getLedgers().single().id
        val secondId = helper.addLedger("Only remaining ledger")
        val taskId = insertRecurringTask(firstId, "Must remain unchanged", enabled = true)
        assertFalse(helper.archiveLedgers(setOf(firstId, secondId)))
        assertEquals(setOf(firstId, secondId), helper.getLedgers().map { it.id }.toSet())
        assertTrue(helper.getArchivedLedgers().isEmpty())
        assertEquals(1, recurringInt(taskId, "enabled"))
        assertEquals(-1, recurringIntOrNull(taskId, "archive_was_enabled"))
    }

    @Test
    fun deleteLedgers_batchRevalidatesPreviewAndKeepsAssetsWhileStoppingRecurringTasks() {
        val retainedId = helper.getLedgers().single().id
        val firstId = helper.addLedger("Batch delete first")
        val secondId = helper.addLedger("Batch delete second")
        val firstScoped = DatabaseHelper(context, firstId)
        val secondScoped = DatabaseHelper(context, secondId)
        try {
            val assetId = helper.addAsset(Asset(name = "Batch delete protected balance", amount = 100.0))
            assertTrue(firstScoped.addRecord(
                Record(date = "2026-12-04", amount = 7.0, category = "Food", type = 0, assetId = assetId)
            ) > 0L)
            assertTrue(secondScoped.addRecord(Record(date = "2026-12-05", amount = 6.0, category = "Food", type = 0)) > 0L)
            val balanceBeforeDelete = helper.getAllAssets().single { it.id == assetId }.amount
            val sessionId = firstScoped.addAiChatSession("Deleted owner pending attribution")
            val firstTask = insertRecurringTask(firstId, "First recurring delete", enabled = true)
            val secondTask = insertRecurringTask(secondId, "Second recurring delete", enabled = true)

            assertFalse(
                helper.deleteLedgers(
                    setOf(firstId, secondId),
                    expectedRecordCounts = mapOf(firstId to 1, secondId to 1),
                    expectedRecurringCounts = mapOf(firstId to 1, secondId to 0)
                )
            )
            assertEquals(1, helper.getLedgerRecordCount(firstId))
            assertEquals(1, helper.getLedgerRecordCount(secondId))
            assertEquals(
                firstId,
                requireNotNull(helper.getAiChatSessionAcrossLedgers(sessionId)).ledgerId
            )
            assertEquals(1, recurringInt(firstTask, "enabled"))
            assertEquals(1, recurringInt(secondTask, "enabled"))

            assertTrue(
                helper.deleteLedgers(
                    setOf(firstId, secondId),
                    expectedRecordCounts = mapOf(firstId to 1, secondId to 1),
                    expectedRecurringCounts = mapOf(firstId to 1, secondId to 1)
                )
            )
            assertEquals(listOf(retainedId), helper.getLedgers().map { it.id })
            assertEquals(0, helper.getLedgerRecordCount(firstId))
            assertEquals(0, helper.getLedgerRecordCount(secondId))
            assertEquals(balanceBeforeDelete, helper.getAllAssets().single { it.id == assetId }.amount, 0.0)
            val survivingSession = helper.getAiChatSessionAcrossLedgers(sessionId)
            assertNotNull("AI conversation survives deletion", survivingSession)
            assertNull(
                "deleted ledger attribution is cleared",
                survivingSession?.ledgerId
            )
            assertEquals(0, recurringInt(firstTask, "enabled"))
            assertEquals(0, recurringInt(secondTask, "enabled"))
        } finally {
            firstScoped.close()
            secondScoped.close()
        }
    }

    @Test
    fun mergeLedgers_rejectsStaleBatchBeforeMovingAnyRecordsOrRecurringTasks() {
        val targetId = helper.getLedgers().single().id
        val firstSourceId = helper.addLedger("Batch merge first")
        val secondSourceId = helper.addLedger("Batch merge second")
        val firstScoped = DatabaseHelper(context, firstSourceId)
        val secondScoped = DatabaseHelper(context, secondSourceId)
        try {
            assertTrue(firstScoped.addRecord(Record(date = "2026-12-06", amount = 5.0, category = "Food", type = 0)) > 0L)
            assertTrue(secondScoped.addRecord(Record(date = "2026-12-07", amount = 6.0, category = "Food", type = 0)) > 0L)
            val sessionId = firstScoped.addAiChatSession("Merge owner pending attribution")
            val firstTask = insertRecurringTask(firstSourceId, "First merge recurring", enabled = true)
            val secondTask = insertRecurringTask(secondSourceId, "Second merge recurring", enabled = true)
            val sources = setOf(firstSourceId, secondSourceId)

            assertFalse(
                helper.mergeLedgersInto(
                    sources,
                    targetId,
                    expectedRecordCounts = mapOf(firstSourceId to 1, secondSourceId to 0),
                    expectedRecurringCounts = mapOf(firstSourceId to 1, secondSourceId to 1)
                )
            )
            assertEquals(sources + targetId, helper.getLedgers().map { it.id }.toSet())
            assertEquals(1, helper.getLedgerRecordCount(firstSourceId))
            assertEquals(1, helper.getLedgerRecordCount(secondSourceId))
            assertEquals(firstSourceId.toInt(), recurringInt(firstTask, "ledger_id"))
            assertEquals(secondSourceId.toInt(), recurringInt(secondTask, "ledger_id"))
            assertEquals(
                firstSourceId,
                requireNotNull(helper.getAiChatSessionAcrossLedgers(sessionId)).ledgerId
            )

            assertTrue(
                helper.mergeLedgersInto(
                    sources,
                    targetId,
                    expectedRecordCounts = mapOf(firstSourceId to 1, secondSourceId to 1),
                    expectedRecurringCounts = mapOf(firstSourceId to 1, secondSourceId to 1)
                )
            )
            assertEquals(listOf(targetId), helper.getLedgers().map { it.id })
            assertEquals(2, helper.getLedgerRecordCount(targetId))
            assertEquals(targetId.toInt(), recurringInt(firstTask, "ledger_id"))
            assertEquals(targetId.toInt(), recurringInt(secondTask, "ledger_id"))
            val mergedSession = helper.getAiChatSessionAcrossLedgers(sessionId)
            assertNotNull("AI conversation survives merge", mergedSession)
            assertNull("merged source ledger attribution is cleared", mergedSession?.ledgerId)
        } finally {
            firstScoped.close()
            secondScoped.close()
        }
    }

    @Test
    fun ledgerDeletionPreviewListsStableCrossLedgerAssetReferencesAndRejectsStaleReferenceChanges() {
        val retainedId = helper.getLedgers().single().id
        val firstDeletedId = helper.addLedger("Preview deleted first")
        val secondDeletedId = helper.addLedger("Preview deleted second")
        val poolMemberId = helper.createLedgerInAssetGroup("Preview retained pool member", firstDeletedId)!!
        val archivedRetainedId = helper.addLedger("Preview archived retained")
        val sharedAssetId = helper.addAsset(Asset(name = "Cross-ledger reserve", amount = 250.0))
        val archivedOnlyAssetId = helper.addAsset(Asset(name = "Archived history reserve", amount = 80.0))
        DatabaseHelper(context, firstDeletedId).use { scoped ->
            assertTrue(scoped.addRecord(
                Record(date = "2026-12-08", amount = 5.0, category = "Food", type = 0, assetId = sharedAssetId)
            ) > 0L)
        }
        DatabaseHelper(context, secondDeletedId).use { scoped ->
            assertTrue(scoped.addRecord(
                Record(date = "2026-12-09", amount = 6.0, category = "Food", type = 0, assetId = sharedAssetId)
            ) > 0L)
            assertTrue(scoped.addRecord(
                Record(date = "2026-12-09", amount = 3.0, category = "Food", type = 0, assetId = archivedOnlyAssetId)
            ) > 0L)
        }
        DatabaseHelper(context, retainedId).use { scoped ->
            assertTrue(scoped.addRecord(
                Record(date = "2026-12-10", amount = 7.0, category = "Food", type = 0, assetId = sharedAssetId)
            ) > 0L)
        }
        DatabaseHelper(context, archivedRetainedId).use { scoped ->
            assertTrue(scoped.addRecord(
                Record(date = "2026-12-11", amount = 8.0, category = "Food", type = 0, assetId = archivedOnlyAssetId)
            ) > 0L)
        }
        assertTrue(helper.archiveLedger(archivedRetainedId))
        helper.writableDatabase.insertOrThrow(
            "ledger_asset_override",
            null,
            android.content.ContentValues().apply {
                put("ledger_id", firstDeletedId)
                put("asset_id", sharedAssetId)
                put("allowed", 0)
            }
        )
        helper.writableDatabase.insertOrThrow(
            "ledger_shared_assets",
            null,
            android.content.ContentValues().apply {
                put("ledger_id", firstDeletedId)
                put("asset_id", sharedAssetId)
            }
        )
        helper.writableDatabase.insertOrThrow(
            "ledger_shared_assets",
            null,
            android.content.ContentValues().apply {
                put("ledger_id", retainedId)
                put("asset_id", sharedAssetId)
            }
        )

        val preview = requireNotNull(helper.previewLedgerDeletion(setOf(firstDeletedId, secondDeletedId)))
        val sharedAsset = preview.assets.single { it.assetId == sharedAssetId }
        assertEquals(setOf(firstDeletedId, secondDeletedId), preview.selectedLedgers.map { it.ledgerId }.toSet())
        assertEquals(3, preview.totalRecordCount)
        assertTrue(preview.selectedLedgers.first { it.ledgerId == firstDeletedId }.futureAssetsAutomaticallyIncluded)
        assertFalse(preview.selectedLedgers.first { it.ledgerId == firstDeletedId }.futureAssetSettingExplicit)
        assertEquals(
            mapOf(firstDeletedId to 1, secondDeletedId to 1),
            sharedAsset.deletedRecordReferences.associate { it.ledgerId to it.recordCount }
        )
        assertEquals(mapOf(retainedId to 1), sharedAsset.retainedRecordReferences.associate { it.ledgerId to it.recordCount })
        assertEquals(listOf(firstDeletedId), sharedAsset.removedScopeReferences.map { it.ledgerId })
        assertEquals(
            listOf(firstDeletedId to poolMemberId),
            preview.sharedPoolLinks.map { it.sourceLedgerId to it.memberLedgerId }
        )
        assertEquals(1, preview.retainedLegacyAssetLinks.size)
        assertEquals(sharedAssetId, preview.retainedLegacyAssetLinks.single().assetId)
        assertEquals(
            mapOf(retainedId to 1),
            preview.retainedLegacyAssetLinks.single().retainedLedgerLinks.associate { it.ledgerId to it.linkCount }
        )
        assertEquals(
            mapOf(archivedRetainedId to 1),
            preview.assets.single { it.assetId == archivedOnlyAssetId }
                .retainedRecordReferences.associate { it.ledgerId to it.recordCount }
        )
        assertEquals(
            mapOf(secondDeletedId to 1),
            preview.assets.single { it.assetId == archivedOnlyAssetId }
                .deletedRecordReferences.associate { it.ledgerId to it.recordCount }
        )

        DatabaseHelper(context, retainedId).use { scoped ->
            assertTrue(scoped.addRecord(
                Record(date = "2026-12-12", amount = 9.0, category = "Food", type = 0, assetId = sharedAssetId)
            ) > 0L)
        }
        assertFalse(
            "new surviving-ledger asset references invalidate the old confirmation",
            helper.deleteLedgers(
                setOf(firstDeletedId, secondDeletedId),
                expectedRecordCounts = preview.selectedLedgers.associate { it.ledgerId to it.recordCount },
                expectedRecurringCounts = preview.selectedLedgers.associate { it.ledgerId to it.recurringCount },
                expectedImpactFingerprint = preview.fingerprint
            )
        )
        assertTrue(helper.getLedgers().any { it.id == firstDeletedId })
        assertTrue(helper.getLedgers().any { it.id == secondDeletedId })
        assertEquals(1, helper.getLedgerRecordCount(firstDeletedId))
        assertEquals(2, helper.getLedgerRecordCount(secondDeletedId))
        assertEquals(2, helper.getLedgerRecordCount(retainedId))
        helper.writableDatabase.insertOrThrow(
            "ledger_asset_policy",
            null,
            android.content.ContentValues().apply {
                put("ledger_id", firstDeletedId)
                put("mode", 1)
            }
        )
        assertFalse(
            "future-asset policy changes invalidate the old confirmation",
            helper.deleteLedgers(
                setOf(firstDeletedId, secondDeletedId),
                expectedRecordCounts = preview.selectedLedgers.associate { it.ledgerId to it.recordCount },
                expectedRecurringCounts = preview.selectedLedgers.associate { it.ledgerId to it.recurringCount },
                expectedImpactFingerprint = preview.fingerprint
            )
        )
        val currentPreview = requireNotNull(helper.previewLedgerDeletion(setOf(firstDeletedId, secondDeletedId)))
        assertFalse(currentPreview.selectedLedgers.first { it.ledgerId == firstDeletedId }.futureAssetsAutomaticallyIncluded)
        assertTrue(currentPreview.selectedLedgers.first { it.ledgerId == firstDeletedId }.futureAssetSettingExplicit)
        assertTrue(
            helper.deleteLedgers(
                setOf(firstDeletedId, secondDeletedId),
                expectedRecordCounts = currentPreview.selectedLedgers.associate { it.ledgerId to it.recordCount },
                expectedRecurringCounts = currentPreview.selectedLedgers.associate { it.ledgerId to it.recurringCount },
                expectedImpactFingerprint = currentPreview.fingerprint
            )
        )
        assertFalse(helper.getLedgers().any { it.id == firstDeletedId || it.id == secondDeletedId })
        assertEquals(setOf(sharedAssetId), helper.getSharedAssetIds(firstDeletedId))
        assertNull(helper.getSharedSourceLedgerId(poolMemberId))
        assertEquals(2, helper.getLedgerRecordCount(retainedId))
    }

    private fun insertRecurringTask(ledgerId: Long, name: String, enabled: Boolean): Long {
        val values = android.content.ContentValues().apply {
            put("ledger_id", ledgerId)
            put("type", 0)
            put("name", name)
            put("amount", 100L)
            put("category_name", "Food")
            put("frequency", "monthly")
            put("start_date", "2026-01-01")
            put("enabled", if (enabled) 1 else 0)
            put("next_due_date", "2026-12-01")
        }
        return helper.writableDatabase.insertOrThrow("recurring_records", null, values)
    }

    private fun recurringInt(id: Long, column: String): Int =
        recurringIntOrNull(id, column).takeIf { it >= 0 } ?: error("Missing recurring value $column")

    private fun recurringIntOrNull(id: Long, column: String): Int =
        helper.readableDatabase.rawQuery(
            "SELECT $column FROM recurring_records WHERE id = ?",
            arrayOf(id.toString())
        ).use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) -1 else cursor.getInt(0)
        }

    companion object {
        private const val DATABASE_NAME = "CardTally.db"
    }
}
