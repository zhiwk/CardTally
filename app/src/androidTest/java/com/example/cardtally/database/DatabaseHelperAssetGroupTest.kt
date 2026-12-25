package com.example.cardtally.database

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Record
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.util.LedgerSession
import com.example.cardtally.util.DefaultRecordAssetPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Global-asset identity and two-sided ledger availability contracts. */
@RunWith(AndroidJUnit4::class)
class DatabaseHelperAssetGroupTest {
    private companion object {
        const val DATABASE_NAME = "CardTally.db"
    }

    private lateinit var context: android.content.Context
    private lateinit var db: DatabaseHelper

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(DATABASE_NAME)
        db = DatabaseHelper(context)
        LedgerSession.setCurrentId(context, db.getMasterLedgerId())
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase(DATABASE_NAME)
        context.getSharedPreferences("default_record_asset_prefs", 0).edit().clear().commit()
    }

    private fun ledger(name: String): Long = db.addLedger(name)
    private fun account(name: String, balance: Double): Long = db.addAsset(
        Asset(name = name, amount = balance, type = 0, categoryLabel = "Cash")
    )

    @Test
    fun allLedgersSeeOneGlobalAssetAndTotalCountsItsBalanceOnce() {
        val master = db.getMasterLedgerId()
        val second = ledger("Second")
        val assetId = account("Cash", 250.0)

        assertTrue(db.isAssetAvailable(master, assetId))
        assertTrue(db.isAssetAvailable(second, assetId))
        assertEquals(listOf(assetId), db.getAllAssets(second).map { it.id })
        assertEquals(25_000L, db.getTotalAssetsMinor())
    }

    @Test
    fun availabilityRequiresBothSidesAndFilterDoesNotChangeBalance() {
        val master = db.getMasterLedgerId()
        val second = ledger("Second")
        val third = ledger("Third")
        val cash = account("Cash", 90.0)
        val bank = account("Bank", 200.0)

        db.updateLedgerAssetAvailability(second, allAssets = false, assetIds = setOf(cash))
        assertEquals(listOf(cash), db.getAllAssets(second).map { it.id })
        assertTrue(db.isAssetAvailable(third, bank))

        db.updateAssetLedgerAvailability(cash, allLedgers = false, ledgerIds = setOf(master))
        assertFalse(db.isAssetAvailable(second, cash))
        assertEquals(emptyList<Long>(), db.getAllAssets(second).map { it.id })
        val futureAsset = account("Future account", 15.0)
        val futureLedger = ledger("Future ledger")
        assertFalse(db.isAssetAvailable(second, futureAsset))
        assertFalse(db.isAssetAvailable(futureLedger, cash))
        assertEquals(30_500L, db.getTotalAssetsMinor())
    }

    @Test
    fun ordinaryEntryRequiresLedgerScopeButTransferAllowsAnyActiveGlobalAccounts() {
        val master = db.getMasterLedgerId()
        val other = ledger("Other")
        val source = account("Source", 100.0)
        val destination = account("Destination", 20.0)
        db.updateAssetLedgerAvailability(source, allLedgers = false, ledgerIds = setOf(other))
        db.updateAssetLedgerAvailability(destination, allLedgers = false, ledgerIds = setOf(other))
        LedgerSession.setCurrentId(context, master)

        assertTrue(db.addRecord(Record(
            date = "2026-12-25", amount = 5.0, category = "Food", assetId = source
        )) < 0L)
        val transferId = db.addRecord(Record(
            date = "2026-12-25", amount = 10.0, type = 2,
            assetId = source, destinationAssetId = destination, fee = 1.0
        ))
        assertTrue(transferId > 0L)
        assertEquals(89.0, db.getAllAssets().first { it.id == source }.amount, 0.0)
        assertEquals(30.0, db.getAllAssets().first { it.id == destination }.amount, 0.0)
    }

    @Test
    fun deletingLedgerDoesNotDeleteAssetsOrChangeTheirBalance() {
        val second = ledger("Second")
        val assetId = account("Global", 123.45)
        assertTrue(db.deleteLedgers(setOf(second)))

        assertEquals(1, db.getAllAssets().count { it.id == assetId })
        assertEquals(12_345L, db.getTotalAssetsMinor())
    }

    @Test
    fun mergeAcrossFormerAssetGroupsIsAllowedAndDoesNotDuplicateAssets() {
        val master = db.getMasterLedgerId()
        val source = db.createLedgerInAssetGroup("Source", null)!!
        val target = db.createLedgerInAssetGroup("Target", master)!!
        val assetId = account("Once", 50.0)

        assertEquals(DatabaseHelper.LedgerMergeFailure.NONE, db.validateLedgerMerge(source, target))
        assertTrue(db.mergeLedgerInto(source, target))
        assertEquals(1, db.getAllAssets().count { it.id == assetId })
        assertEquals(5_000L, db.getTotalAssetsMinor())
    }

    @Test
    fun legacyGlobalDefaultMovesOnlyToThePreviouslyActiveLedger() {
        val master = db.getMasterLedgerId()
        val other = ledger("Other")
        val assetId = account("Default", 10.0)
        context.getSharedPreferences("default_record_asset_prefs", 0).edit()
            .clear().putLong("default_expense_asset_id", assetId).commit()

        DefaultRecordAssetPreferences.migrateLegacyDefaultToLedger(context, master)

        assertEquals(assetId, DefaultRecordAssetPreferences.getExpenseAssetId(context, master))
        assertEquals(null, DefaultRecordAssetPreferences.getExpenseAssetId(context, other))
    }

    @Test
    fun v47UpgradeClearsLegacyPoolScopesAndKeepsAssetData() {
        val master = db.getMasterLedgerId()
        val shared = db.createLedgerInAssetGroup("Shared", master)!!
        val independent = db.addLedger("Independent")
        val sharedAsset = account("Shared cash", 80.0)
        LedgerSession.setCurrentId(context, independent)
        val independentAsset = account("Private cash", 40.0)
        LedgerSession.setCurrentId(context, shared)
        val archivedAsset = account("Archived cash", 30.0)
        db.archiveAsset(archivedAsset)
        val recordId = db.addRecord(Record(
            date = "2026-12-25", amount = 5.0, category = "Food", assetId = sharedAsset
        ))
        assertTrue(recordId > 0L)
        val ledgerIds = db.getLedgers().map { it.id }.toSet()
        val activeAssetIds = db.getAllAssets().map { it.id }.toSet()
        val archivedAssetIds = db.getArchivedAssets().map { it.id }.toSet()
        assertEquals(12_000L, db.getTotalAssetsMinor())

        db.close()
        context.openOrCreateDatabase(DATABASE_NAME, 0, null).use { oldDb ->
            oldDb.execSQL("DROP TABLE asset_ledger_allow")
            oldDb.execSQL("DROP TABLE asset_ledger_policy")
            oldDb.execSQL("DROP TABLE ledger_asset_allow")
            oldDb.execSQL("DROP TABLE ledger_asset_policy")
            oldDb.execSQL("DROP TABLE IF EXISTS ledger_asset_override")
            oldDb.version = 47
        }
        db = DatabaseHelper(context)

        assertEquals(ledgerIds, db.getLedgers().map { it.id }.toSet())
        assertEquals(activeAssetIds, db.getAllAssets().map { it.id }.toSet())
        assertEquals(archivedAssetIds, db.getArchivedAssets().map { it.id }.toSet())
        assertEquals(setOf(sharedAsset, independentAsset), db.getAllAssets(shared).map { it.id }.toSet())
        assertEquals(setOf(sharedAsset, independentAsset), db.getAllAssets(independent).map { it.id }.toSet())
        assertEquals(12_000L, db.getTotalAssetsMinor())
        DatabaseHelper(context, shared).use { scoped ->
            val record = scoped.getRecordById(recordId)
            assertEquals(recordId, record?.id)
            assertEquals(sharedAsset, record?.assetId)
        }
        assertAllAvailabilityTablesEmpty()
        assertTrue(db.unarchiveAsset(archivedAsset))
        assertEquals(
            setOf(sharedAsset, independentAsset, archivedAsset),
            db.getAllAssets(independent).map { it.id }.toSet()
        )
        assertEquals(15_000L, db.getTotalAssetsMinor())
    }

    @Test
    fun v50UpgradeClearsBothPolicySidesAndOverridesWhileKeepingData() {
        val master = db.getMasterLedgerId()
        val second = ledger("Second")
        val restricted = account("Restricted", 75.0)
        val other = account("Other", 20.0)
        val archived = account("Archived", 25.0)
        db.updateLedgerAssetAvailability(second, allAssets = false, assetIds = setOf(restricted, other))
        db.updateAssetLedgerAvailability(restricted, allLedgers = false, ledgerIds = setOf(master))
        db.updateAssetLedgerAvailability(archived, allLedgers = false, ledgerIds = setOf(second))
        db.archiveAsset(archived)
        val recordId = db.addRecord(Record(
            date = "2026-12-25", amount = 10.0, category = "Food", assetId = restricted
        ))
        assertTrue(recordId > 0L)
        val ledgerIds = db.getLedgers().map { it.id }.toSet()
        val assetIds = (db.getAllAssets() + db.getArchivedAssets()).map { it.id }.toSet()
        val archivedIds = db.getArchivedAssets().map { it.id }.toSet()
        assertEquals(8_500L, db.getTotalAssetsMinor())
        assertTrue(tableCount("ledger_asset_policy") > 0)
        assertTrue(tableCount("ledger_asset_allow") > 0)
        assertTrue(tableCount("asset_ledger_policy") > 0)
        assertTrue(tableCount("asset_ledger_allow") > 0)
        assertTrue(tableCount("ledger_asset_override") > 0)

        db.close()
        context.openOrCreateDatabase(DATABASE_NAME, 0, null).use { oldDb -> oldDb.version = 50 }
        db = DatabaseHelper(context)

        assertAllAvailabilityTablesEmpty()
        assertEquals(ledgerIds, db.getLedgers().map { it.id }.toSet())
        assertEquals(assetIds, (db.getAllAssets() + db.getArchivedAssets()).map { it.id }.toSet())
        assertEquals(archivedIds, db.getArchivedAssets().map { it.id }.toSet())
        assertEquals(setOf(restricted, other), db.getAllAssets(master).map { it.id }.toSet())
        assertEquals(setOf(restricted, other), db.getAllAssets(second).map { it.id }.toSet())
        assertEquals(8_500L, db.getTotalAssetsMinor())
        DatabaseHelper(context, master).use { scoped ->
            val record = scoped.getRecordById(recordId)
            assertEquals(recordId, record?.id)
            assertEquals(restricted, record?.assetId)
        }
        assertTrue(db.unarchiveAsset(archived))
        assertEquals(setOf(restricted, other, archived), db.getAllAssets(second).map { it.id }.toSet())
        assertEquals(11_000L, db.getTotalAssetsMinor())
    }

    @Test
    fun v51MigrationRunsOnceAndKeepsLaterManualRestrictionsAcrossReopen() {
        val master = db.getMasterLedgerId()
        val second = ledger("Second")
        val cash = account("Cash", 50.0)
        val bank = account("Bank", 30.0)
        db.updateLedgerAssetAvailability(second, allAssets = false, assetIds = setOf(cash))
        assertFalse(db.isAssetAvailable(second, bank))
        db.close()
        context.openOrCreateDatabase(DATABASE_NAME, 0, null).use { it.version = 50 }
        db = DatabaseHelper(context)

        assertTrue(db.isAssetAvailable(second, cash))
        assertTrue(db.isAssetAvailable(second, bank))
        assertAllAvailabilityTablesEmpty()
        AssetAvailabilityRepository.clearAllPolicies(db.writableDatabase)

        db.updateLedgerAssetAvailability(second, allAssets = false, assetIds = setOf(cash))
        db.updateAssetLedgerAvailability(bank, allLedgers = false, ledgerIds = setOf(master))
        assertFalse(db.isAssetAvailable(second, bank))
        assertTrue(db.isAssetAvailable(second, cash))
        db.close()
        db = DatabaseHelper(context)

        assertFalse(db.isAssetAvailable(second, bank))
        assertTrue(db.isAssetAvailable(second, cash))
        assertTrue(db.isAssetAvailable(master, bank))
    }

    @Test
    fun freshInstallationAndFutureObjectsDefaultToAllLedgers() {
        val master = db.getMasterLedgerId()
        val first = account("First", 10.0)
        val secondLedger = ledger("Second")
        val second = account("Second", 20.0)
        val archived = account("Archived", 30.0)
        db.archiveAsset(archived)
        val futureLedger = ledger("Future")

        assertEquals(setOf(second), db.getAllAssets(futureLedger).map { it.id }.toSet())
        assertTrue(db.isAssetAvailable(master, first))
        assertTrue(db.isAssetAvailable(secondLedger, first))
        assertTrue(db.isAssetAvailable(futureLedger, first))
        assertTrue(db.isAssetAvailable(master, second))
        assertTrue(db.isAssetAvailable(secondLedger, second))
        assertTrue(db.isAssetAvailable(futureLedger, second))
        assertTrue(db.getAllAssets(futureLedger).none { it.id == archived })
        assertAllAvailabilityTablesEmpty()
        assertTrue(db.unarchiveAsset(archived))
        assertEquals(
            setOf(first, second, archived),
            db.getAllAssets(futureLedger).map { it.id }.toSet()
        )
    }

    @Test
    fun archivedAssetRestoresToDefaultAllLedgers() {
        val master = db.getMasterLedgerId()
        val second = ledger("Second")
        val third = ledger("Third")
        val cash = account("Cash", 42.0)
        db.updateAssetLedgerAvailability(cash, allLedgers = false, ledgerIds = setOf(master))
        assertFalse(db.isAssetAvailable(second, cash))
        db.archiveAsset(cash)
        assertTrue(db.getAllAssets().isEmpty())
        assertTrue(db.getArchivedAssets().any { it.id == cash && it.isArchived })
        assertEquals(0L, db.getTotalAssetsMinor())
        assertTrue(db.unarchiveAsset(cash))
        assertTrue(db.isAssetAvailable(master, cash))
        assertTrue(db.isAssetAvailable(second, cash))
        assertTrue(db.isAssetAvailable(third, cash))
        assertEquals(4_200L, db.getTotalAssetsMinor())
    }

    @Test
    fun allScopePreviewListsExistingExceptionsAndCancelKeepsThemUntouched() {
        val targetLedger = ledger("Target")
        val cash = account("Cash", 50.0)
        db.writableDatabase.execSQL(
            "INSERT INTO ledger_asset_override(ledger_id, asset_id, allowed) VALUES (?, ?, 1)",
            arrayOf(targetLedger, cash)
        )

        val preview = db.previewLedgerAssetAvailability(
            targetLedger, allAssets = true, assetIds = emptySet()
        )

        assertTrue(preview.hasChanges)
        assertTrue(preview.addedNames.isEmpty())
        assertTrue(preview.removedNames.isEmpty())
        assertEquals(listOf("Cash"), preview.explicitOverrideNames)
        assertEquals(listOf("Cash"), preview.explicitOverrideAllowedNames)
        assertTrue(preview.explicitOverrideDeniedNames.isEmpty())
        assertEquals(1, overrideCount(targetLedger, cash))
        // A cancelled confirmation never calls applyAssetAvailabilityChange.
        assertEquals(1, overrideCount(targetLedger, cash))
        assertTrue(db.applyAssetAvailabilityChange(preview))
        assertEquals(0, overrideCount(targetLedger, cash))

        val futureOnly = db.previewLedgerAssetAvailability(
            targetLedger, allAssets = false, assetIds = setOf(cash)
        )
        assertTrue(futureOnly.hasChanges)
        assertTrue(futureOnly.addedNames.isEmpty())
        assertTrue(futureOnly.removedNames.isEmpty())
        assertFalse(futureOnly.targetAll)
        // The unchanged current count still previews a future-range change without writing.
        assertTrue(db.isLedgerAssetScopeAll(targetLedger))
    }

    @Test
    fun specifiedScopePreviewListsRemovedPairsAndSyncsBothEndpointsAtomically() {
        val targetLedger = ledger("Target")
        val cash = account("Cash", 50.0)
        val bank = account("Bank", 100.0)

        val preview = db.previewLedgerAssetAvailability(
            targetLedger, allAssets = false, assetIds = setOf(cash)
        )

        assertTrue(preview.hasChanges)
        assertTrue(preview.addedNames.isEmpty())
        assertEquals(listOf("Bank"), preview.removedNames)
        assertTrue(db.getAllAssets(targetLedger).any { it.id == bank })
        assertTrue(db.applyAssetAvailabilityChange(preview))

        assertEquals(setOf(cash), db.getLedgerAssetAllowList(targetLedger))
        assertTrue(targetLedger in db.getAssetLedgerAllowList(cash).orEmpty())
        assertFalse(targetLedger in db.getAssetLedgerAllowList(bank).orEmpty())
    }

    @Test
    fun assetSideSpecificAndAllPreviewsRemainReadOnlyUntilConfirmed() {
        val targetLedger = ledger("Target")
        val cash = account("Cash", 50.0)
        val specified = db.previewAssetLedgerAvailability(
            cash, allLedgers = false, ledgerIds = setOf(masterId())
        )
        assertEquals(listOf("Target"), specified.removedNames)
        assertTrue(db.isAssetAvailable(targetLedger, cash))
        assertTrue(db.applyAssetAvailabilityChange(specified))
        assertFalse(db.isAssetAvailable(targetLedger, cash))

        val allPreview = db.previewAssetLedgerAvailability(
            cash, allLedgers = true, ledgerIds = emptySet()
        )
        assertTrue(allPreview.targetAll)
        assertEquals(listOf("Target"), allPreview.addedNames)
        assertTrue(allPreview.explicitOverrideDeniedNames.contains("Target"))
        assertFalse(db.isAssetAvailable(targetLedger, cash))
        assertTrue(db.applyAssetAvailabilityChange(allPreview))
        assertTrue(db.isAssetAvailable(targetLedger, cash))
    }

    @Test
    fun staleAvailabilityPreviewRefusesToApplyWithoutOverwritingConcurrentScope() {
        val targetLedger = ledger("Target")
        val cash = account("Cash", 50.0)
        val preview = db.previewLedgerAssetAvailability(
            targetLedger, allAssets = false, assetIds = setOf(cash)
        )
        db.updateAssetLedgerAvailability(cash, allLedgers = false, ledgerIds = setOf(masterId()))

        assertFalse(db.applyAssetAvailabilityChange(preview))
        assertTrue(db.isLedgerAssetScopeAll(targetLedger))
        assertFalse(db.isAssetAvailable(targetLedger, cash))
        assertTrue(db.isAssetAvailable(masterId(), cash))
    }

    private fun overrideCount(ledgerId: Long, assetId: Long): Int =
        db.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM ledger_asset_override WHERE ledger_id = ? AND asset_id = ?",
            arrayOf(ledgerId.toString(), assetId.toString())
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    private fun tableCount(table: String): Int =
        db.readableDatabase.rawQuery("SELECT COUNT(*) FROM $table", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }

    private fun assertAllAvailabilityTablesEmpty() {
        listOf(
            "ledger_asset_policy", "ledger_asset_allow", "asset_ledger_policy",
            "asset_ledger_allow", "ledger_asset_override"
        ).forEach { table ->
            assertEquals("$table should be empty", 0, tableCount(table))
        }
    }
}
