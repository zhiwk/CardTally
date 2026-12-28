package com.example.cardtally.database

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Record
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.util.LedgerSession
import com.example.cardtally.util.DefaultRecordAssetPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Global-asset identity and ledger-directed availability contracts. */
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
    private fun rawSessionLedgerId(sessionId: Long): Long? = db.readableDatabase.rawQuery(
        "SELECT ledger_id FROM ai_chat_sessions WHERE id = ?", arrayOf(sessionId.toString())
    ).use { cursor ->
        require(cursor.moveToFirst())
        if (cursor.isNull(0)) null else cursor.getLong(0)
    }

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
    fun newLedgerDefaultsRespectAssetSideRestrictionsAndAutomaticallyIncludesFutureAccounts() {
        val master = db.getMasterLedgerId()
        val unrestricted = account("Unrestricted", 10.0)
        val restricted = account("Restricted", 20.0)
        db.updateAssetLedgerAvailability(restricted, allLedgers = false, ledgerIds = setOf(master))

        val defaults = db.getNewLedgerDefaultAssetIds()
        assertEquals(setOf(unrestricted), defaults)
        val preview = db.previewNewLedgerAssetScope(defaults, includeFuture = true)
        assertFalse(preview.hasChanges)
        val ledgerId = requireNotNull(db.createLedgerWithSettings("Future-aware", "tabler_book", preview))

        assertTrue(db.isAssetAvailable(ledgerId, unrestricted))
        assertFalse(db.isAssetAvailable(ledgerId, restricted))
        val future = account("Created later", 30.0)
        assertTrue(db.isAssetAvailable(ledgerId, future))
    }

    @Test
    fun confirmedLedgerScopeKeepsArchivedAssetsHiddenAndRejectsStaleDrafts() {
        val ledgerId = ledger("Editable")
        val active = account("Active", 40.0)
        val archived = account("Archived", 50.0)
        val stalePreview = db.previewLedgerAssetScope(ledgerId, emptySet(), includeFuture = false)
        db.archiveAsset(archived)
        assertFalse(db.isAssetAvailable(ledgerId, archived))
        assertTrue(db.getAllAssets(ledgerId).none { it.id == archived })
        assertFalse(db.saveLedgerSettings(ledgerId, "Stale draft", "tabler_plane", stalePreview))
        assertEquals("Editable", db.getLedgers().first { it.id == ledgerId }.name)

        val preview = db.previewLedgerAssetScope(ledgerId, emptySet(), includeFuture = false)
        assertEquals(listOf("Active"), preview.removedNames)
        assertFalse(preview.targetIncludeFuture)
        assertTrue(db.saveLedgerSettings(ledgerId, "Renamed", "tabler_plane", preview))

        assertEquals("Renamed", db.getLedgers().first { it.id == ledgerId }.name)
        assertFalse(db.getLedgerIncludesFutureAssets(ledgerId))
        assertFalse(db.isAssetAvailable(ledgerId, active))
        assertFalse(db.isAssetAvailable(ledgerId, archived))
        assertTrue(db.getAllAssets(ledgerId).none { it.id == archived })
        val future = account("Created later", 60.0)
        assertFalse(db.isAssetAvailable(ledgerId, future))
        assertEquals(50.0, db.getArchivedAssets().first { it.id == archived }.amount, 0.0)
        assertEquals(100.0, db.getAllAssets().sumOf { it.amount }, 0.0)
    }

    @Test
    fun explicitCurrentAccountSetCanIndependentlyIncludeFutureAccounts() {
        val ledgerId = ledger("Scoped")
        val included = account("Included", 11.0)
        val excluded = account("Excluded", 12.0)
        val preview = db.previewLedgerAssetScope(ledgerId, setOf(included), includeFuture = true)

        assertEquals(listOf("Excluded"), preview.removedNames)
        assertTrue(db.saveLedgerSettings(ledgerId, "Scoped", "tabler_book", preview))
        assertTrue(db.isAssetAvailable(ledgerId, included))
        assertFalse(db.isAssetAvailable(ledgerId, excluded))
        assertTrue(db.getLedgerIncludesFutureAssets(ledgerId))
        val future = account("Future", 13.0)
        assertTrue(db.isAssetAvailable(ledgerId, future))
    }

    @Test
    fun staleLedgerScopePreviewCannotSaveIdentityOrAvailability() {
        val ledgerId = ledger("Before")
        val cash = account("Cash", 5.0)
        val preview = db.previewLedgerAssetScope(ledgerId, emptySet(), includeFuture = false)
        account("Changed after preview", 1.0)

        assertFalse(db.saveLedgerSettings(ledgerId, "After", "tabler_plane", preview))
        assertEquals("Before", db.getLedgers().first { it.id == ledgerId }.name)
        assertTrue(db.isAssetAvailable(ledgerId, cash))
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
        val master = db.getMasterLedgerId()
        val second = ledger("Second")
        val kept = ledger("Kept")
        val assetId = account("Global", 123.45)
        val token = "0123456789abcdef0123456789abcdef"
        val removedSession = DatabaseHelper(context, second).use { scoped ->
            val id = scoped.addAiChatSession("被删账本会话", createdAt = 1_000L)
            scoped.addAiChatMessage(AiChatMessage(
                sessionId = id, role = AiChatRole.USER, content = "删除后保留",
                createdAt = 1_100L, localThumbnail = token
            ))
            assertTrue(scoped.archiveAiChatSession(id, 2_000L))
            id
        }
        val keptSession = DatabaseHelper(context, kept).use {
            it.addAiChatSession("保留账本会话", createdAt = 1_000L)
        }
        val masterSession = db.addAiChatSession("主账本会话", createdAt = 1_000L)

        assertTrue(db.deleteLedgers(setOf(second)))

        assertEquals(1, db.getAllAssets().count { it.id == assetId })
        assertEquals(12_345L, db.getTotalAssetsMinor())
        assertNull(rawSessionLedgerId(removedSession))
        assertEquals(kept, rawSessionLedgerId(keptSession))
        assertEquals(master, rawSessionLedgerId(masterSession))
        val pending = requireNotNull(db.getAiChatSessionById(removedSession))
        assertNull(pending.ledgerId)
        assertTrue(pending.isArchived)
        assertEquals(2_000L, pending.archivedAt)
        val message = db.getAiChatMessages(removedSession).single()
        assertEquals("删除后保留", message.content)
        assertEquals(token, message.localThumbnail)
    }

    @Test
    fun mergeAcrossFormerAssetGroupsIsAllowedAndDoesNotDuplicateAssets() {
        val master = db.getMasterLedgerId()
        val source = db.createLedgerInAssetGroup("Source", null)!!
        val target = db.createLedgerInAssetGroup("Target", master)!!
        val assetId = account("Once", 50.0)
        val token = "fedcba9876543210fedcba9876543210"
        val sourceSession = DatabaseHelper(context, source).use { scoped ->
            val id = scoped.addAiChatSession("来源会话", createdAt = 1_000L)
            scoped.addAiChatMessage(AiChatMessage(
                sessionId = id, role = AiChatRole.USER, content = "合并后保留",
                createdAt = 1_100L, localThumbnail = token
            ))
            assertTrue(scoped.archiveAiChatSession(id, 2_000L))
            id
        }
        val targetSession = DatabaseHelper(context, target).use {
            it.addAiChatSession("目标会话", createdAt = 1_000L)
        }
        val masterSession = db.addAiChatSession("主账本会话", createdAt = 1_000L)

        assertEquals(DatabaseHelper.LedgerMergeFailure.NONE, db.validateLedgerMerge(source, target))
        assertTrue(db.mergeLedgerInto(source, target))

        assertEquals(1, db.getAllAssets().count { it.id == assetId })
        assertEquals(5_000L, db.getTotalAssetsMinor())
        assertNull(rawSessionLedgerId(sourceSession))
        assertEquals(target, rawSessionLedgerId(targetSession))
        assertEquals(master, rawSessionLedgerId(masterSession))
        val pending = requireNotNull(db.getAiChatSessionById(sourceSession))
        assertNull(pending.ledgerId)
        assertTrue(pending.isArchived)
        assertEquals(2_000L, pending.archivedAt)
        val message = db.getAiChatMessages(sourceSession).single()
        assertEquals("合并后保留", message.content)
        assertEquals(token, message.localThumbnail)
        DatabaseHelper(context, target).use { targetScoped ->
            val stillPending = requireNotNull(targetScoped.getAiChatSessionById(sourceSession))
            assertNull("source session must not bind to the merge target", stillPending.ledgerId)
            assertEquals(target, targetScoped.getAiChatSessionById(targetSession)?.ledgerId)
        }
    }

    @Test
    fun failedLedgerRemovalRollsBackSessionAttribution() {
        val target = ledger("Target")
        val deleteSource = ledger("Delete source")
        val mergeSource = ledger("Merge source")
        val token = "00112233445566778899aabbccddeeff"
        fun seed(ledgerId: Long, text: String): Long = DatabaseHelper(context, ledgerId).use { scoped ->
            val id = scoped.addAiChatSession(text, createdAt = 1_000L)
            scoped.addAiChatMessage(AiChatMessage(
                sessionId = id, role = AiChatRole.USER, content = text,
                createdAt = 1_100L, localThumbnail = token
            ))
            assertTrue(scoped.archiveAiChatSession(id, 2_000L))
            id
        }
        val deleteSession = seed(deleteSource, "删除失败保留")
        val mergeSession = seed(mergeSource, "合并失败保留")
        db.writableDatabase.execSQL(
            "CREATE TRIGGER fail_ledger_removal BEFORE DELETE ON ledgers " +
                "WHEN OLD.id IN ($deleteSource, $mergeSource) " +
                "BEGIN SELECT RAISE(ABORT, 'injected'); END"
        )
        try {
            var deleteFailed = false
            try {
                db.deleteLedgers(setOf(deleteSource))
            } catch (_: Exception) {
                deleteFailed = true
            }
            assertTrue(deleteFailed)
            assertFalse(db.mergeLedgerInto(mergeSource, target))
        } finally {
            db.writableDatabase.execSQL("DROP TRIGGER fail_ledger_removal")
        }

        assertEquals(deleteSource, rawSessionLedgerId(deleteSession))
        assertEquals(mergeSource, rawSessionLedgerId(mergeSession))
        assertTrue(db.getLedgers().any { it.id == deleteSource })
        assertTrue(db.getLedgers().any { it.id == mergeSource })
        DatabaseHelper(context, deleteSource).use { scoped ->
            val session = requireNotNull(scoped.getAiChatSessionById(deleteSession))
            assertTrue(session.isArchived)
            val message = scoped.getAiChatMessages(deleteSession).single()
            assertEquals("删除失败保留", message.content)
            assertEquals(token, message.localThumbnail)
        }
        DatabaseHelper(context, mergeSource).use { scoped ->
            val session = requireNotNull(scoped.getAiChatSessionById(mergeSession))
            assertTrue(session.isArchived)
            val message = scoped.getAiChatMessages(mergeSession).single()
            assertEquals("合并失败保留", message.content)
            assertEquals(token, message.localThumbnail)
        }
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
        assertEquals(11_500L, db.getTotalAssetsMinor())

        db.close()
        context.openOrCreateDatabase(DATABASE_NAME, 0, null).use { oldDb ->
            oldDb.execSQL("DROP TABLE asset_ledger_allow")
            oldDb.execSQL("DROP TABLE asset_ledger_policy")
            oldDb.execSQL("DROP TABLE ledger_asset_allow")
            oldDb.execSQL("DROP TABLE ledger_asset_policy")
            oldDb.execSQL("DROP TABLE IF EXISTS ledger_asset_override")
            oldDb.version = 47
            DatabaseHelper(context).use { migrationHelper ->
                migrationHelper.upgradeSyntheticDatabasePreservingDataForVerification(oldDb, 47)
            }
            oldDb.version = 52
        }
        db = DatabaseHelper(context)

        assertEquals(ledgerIds, db.getLedgers().map { it.id }.toSet())
        assertEquals(activeAssetIds, db.getAllAssets().map { it.id }.toSet())
        assertEquals(archivedAssetIds, db.getArchivedAssets().map { it.id }.toSet())
        assertEquals(setOf(sharedAsset, independentAsset), db.getAllAssets(shared).map { it.id }.toSet())
        assertEquals(setOf(sharedAsset, independentAsset), db.getAllAssets(independent).map { it.id }.toSet())
        assertEquals(11_500L, db.getTotalAssetsMinor())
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
        assertEquals(14_500L, db.getTotalAssetsMinor())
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
        context.openOrCreateDatabase(DATABASE_NAME, 0, null).use { oldDb ->
            oldDb.version = 50
            DatabaseHelper(context).use { migrationHelper ->
                migrationHelper.upgradeSyntheticDatabasePreservingDataForVerification(oldDb, 50)
            }
            oldDb.version = 52
        }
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
        context.openOrCreateDatabase(DATABASE_NAME, 0, null).use { oldDb ->
            oldDb.version = 50
            DatabaseHelper(context).use { migrationHelper ->
                migrationHelper.upgradeSyntheticDatabasePreservingDataForVerification(oldDb, 50)
            }
            oldDb.version = 52
        }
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

        assertEquals(setOf(first, second), db.getAllAssets(futureLedger).map { it.id }.toSet())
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
    fun archivedAssetRestoresAccordingToCurrentLedgerFuturePolicyAndDropsOldExceptions() {
        val master = db.getMasterLedgerId()
        val autoAdd = ledger("Auto add")
        val noAutoAddWithOldAllow = ledger("No auto add with old allow")
        val noAutoAdd = ledger("No auto add")
        val cash = account("Cash", 42.0)
        val other = account("Other", 13.0)

        val autoAddPreview = db.previewLedgerAssetScope(autoAdd, setOf(other), includeFuture = true)
        assertTrue(db.saveLedgerSettings(autoAdd, "Auto add", "tabler_book", autoAddPreview))
        val noAutoAddWithOldAllowPreview = db.previewLedgerAssetScope(
            noAutoAddWithOldAllow, setOf(cash, other), includeFuture = false
        )
        assertTrue(db.saveLedgerSettings(
            noAutoAddWithOldAllow, "No auto add with old allow", "tabler_book", noAutoAddWithOldAllowPreview
        ))
        val noAutoAddPreview = db.previewLedgerAssetScope(noAutoAdd, setOf(other), includeFuture = false)
        assertTrue(db.saveLedgerSettings(noAutoAdd, "No auto add", "tabler_book", noAutoAddPreview))

        // Legacy asset-side restrictions also wrote per-ledger override rows. These rows have no
        // source marker, so archival intentionally clears all of this asset's old link state.
        db.updateAssetLedgerAvailability(cash, allLedgers = false, ledgerIds = setOf(master))
        db.writableDatabase.execSQL(
            "INSERT OR REPLACE INTO ledger_asset_override(ledger_id, asset_id, allowed) VALUES (?, ?, 0)",
            arrayOf(autoAdd, cash)
        )
        db.writableDatabase.execSQL(
            "INSERT OR REPLACE INTO ledger_asset_override(ledger_id, asset_id, allowed) VALUES (?, ?, 1)",
            arrayOf(noAutoAddWithOldAllow, cash)
        )
        assertFalse("explicit ledger denial is active before archival",
            db.isAssetAvailable(autoAdd, cash))
        assertFalse(db.getLedgerIncludesFutureAssets(noAutoAddWithOldAllow))
        assertTrue(db.getLedgerAssetAllowList(noAutoAddWithOldAllow)?.contains(cash) == true)
        assertTrue(db.isAssetAvailable(noAutoAddWithOldAllow, cash))
        assertEquals(1, availabilityRowsForAsset("asset_ledger_policy", cash))
        assertTrue(availabilityRowsForAsset("asset_ledger_allow", cash) > 0)
        assertTrue(availabilityRowsForAsset("ledger_asset_allow", cash) > 0)
        assertTrue(availabilityRowsForAsset("ledger_asset_override", cash) > 0)

        val recordId = db.addRecord(
            Record(date = "2026-12-26", amount = 5.0, category = "Food", assetId = cash)
        )
        assertTrue(recordId > 0L)
        val balanceBeforeArchive = db.getAllAssets().first { it.id == cash }.amount

        db.archiveAsset(cash)
        assertFalse(db.isAssetAvailable(master, cash))
        assertFalse(db.isAssetAvailable(autoAdd, cash))
        assertFalse(db.isAssetAvailable(noAutoAddWithOldAllow, cash))
        assertFalse(db.isAssetAvailable(noAutoAdd, cash))
        assertTrue(db.getLedgerAvailableAssets(master).none { it.id == cash })
        listOf(master, autoAdd, noAutoAddWithOldAllow, noAutoAdd).forEach { ledgerId ->
            assertTrue(db.getAllAssets(ledgerId).none { it.id == cash })
        }
        assertTrue(db.addRecord(
            Record(date = "2026-12-26", amount = 2.0, category = "Food", assetId = cash)
        ) < 0L)
        assertEquals(0, availabilityRowsForAsset("ledger_asset_override", cash))
        assertEquals(0, availabilityRowsForAsset("ledger_asset_allow", cash))
        assertEquals(0, availabilityRowsForAsset("asset_ledger_allow", cash))
        assertEquals(0, availabilityRowsForAsset("asset_ledger_policy", cash))
        assertTrue(db.getLedgerIncludesFutureAssets(autoAdd))
        assertFalse(db.getLedgerIncludesFutureAssets(noAutoAddWithOldAllow))
        assertFalse(db.getLedgerIncludesFutureAssets(noAutoAdd))

        assertTrue(db.getArchivedAssets().any { it.id == cash && it.isArchived })
        assertEquals(1_300L, db.getTotalAssetsMinor())
        assertTrue(db.unarchiveAsset(cash))
        assertTrue(db.isAssetAvailable(master, cash))
        assertTrue(db.isAssetAvailable(autoAdd, cash))
        assertFalse(db.isAssetAvailable(noAutoAddWithOldAllow, cash))
        assertFalse(db.isAssetAvailable(noAutoAdd, cash))
        assertTrue(db.getAllAssets(autoAdd).any { it.id == cash })
        assertTrue(db.getAllAssets(noAutoAddWithOldAllow).none { it.id == cash })
        assertTrue(db.getAllAssets(noAutoAdd).none { it.id == cash })
        assertTrue(db.getAllAssets(autoAdd).any { it.id == other })
        assertTrue(db.getAllAssets(noAutoAddWithOldAllow).any { it.id == other })
        assertTrue(db.getAllAssets(noAutoAdd).any { it.id == other })
        assertTrue(db.getLedgerIncludesFutureAssets(autoAdd))
        assertFalse(db.getLedgerIncludesFutureAssets(noAutoAddWithOldAllow))
        assertFalse(db.getLedgerIncludesFutureAssets(noAutoAdd))
        assertEquals(balanceBeforeArchive, db.getAllAssets().first { it.id == cash }.amount, 0.0)
        assertEquals(cash, db.getRecordById(recordId)?.assetId)
        assertEquals(5.0, db.getRecordById(recordId)?.amount ?: 0.0, 0.0)
        assertEquals(5_000L, db.getTotalAssetsMinor())
    }

    @Test
    fun unarchiveActiveAssetDoesNotResetNormalAssetPolicies() {
        val master = db.getMasterLedgerId()
        val second = ledger("Second")
        val cash = account("Cash", 42.0)
        db.updateAssetLedgerAvailability(cash, allLedgers = false, ledgerIds = setOf(master))
        assertFalse(db.isAssetAvailable(second, cash))
        assertEquals(1, availabilityRowsForAsset("asset_ledger_policy", cash))
        assertTrue(availabilityRowsForAsset("ledger_asset_override", cash) > 0)

        assertFalse(db.unarchiveAsset(cash))

        assertFalse(db.isAssetLedgerScopeAll(cash))
        assertFalse(db.isAssetAvailable(second, cash))
        assertEquals(1, availabilityRowsForAsset("asset_ledger_policy", cash))
        assertTrue(availabilityRowsForAsset("asset_ledger_allow", cash) > 0)
        assertTrue(availabilityRowsForAsset("ledger_asset_override", cash) > 0)
    }

    @Test
    fun restoredAssetMayHaveNoAvailableLedgerWhenAllFutureAutoAddIsOff() {
        val ledgers = listOf(db.getMasterLedgerId(), ledger("No future assets"))
        val cash = account("Cash", 42.0)
        ledgers.forEach { ledgerId ->
            val existing = db.getLedgers().first { it.id == ledgerId }
            val preview = db.previewLedgerAssetScope(ledgerId, emptySet(), includeFuture = false)
            assertTrue(db.saveLedgerSettings(ledgerId, existing.name, existing.iconName, preview))
            assertFalse(db.getLedgerIncludesFutureAssets(ledgerId))
        }

        db.archiveAsset(cash)
        assertTrue(ledgers.all { !db.isAssetAvailable(it, cash) })
        assertTrue(db.unarchiveAsset(cash))

        assertTrue(db.getAllAssets().any { it.id == cash })
        assertTrue(ledgers.all { !db.isAssetAvailable(it, cash) })
        assertTrue(ledgers.all { db.getAllAssets(it).none { asset -> asset.id == cash } })
        assertEquals(4_200L, db.getTotalAssetsMinor())
    }

    private fun availabilityRowsForAsset(table: String, assetId: Long): Int {
        require(table in setOf(
            "ledger_asset_override", "ledger_asset_allow", "asset_ledger_allow", "asset_ledger_policy"
        ))
        return db.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM $table WHERE asset_id = ?",
            arrayOf(assetId.toString())
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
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
    fun specifiedLedgerScopePreviewListsRemovedPairsAndSavesAtomically() {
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
        assertTrue(db.isAssetAvailable(targetLedger, cash))
        assertFalse(db.isAssetAvailable(targetLedger, bank))
    }

    @Test
    fun assetSideSpecificAndAllPreviewsRemainReadOnlyUntilConfirmed() {
        val targetLedger = ledger("Target")
        val cash = account("Cash", 50.0)
        val specified = db.previewAssetLedgerAvailability(
            cash, allLedgers = false, ledgerIds = setOf(db.getMasterLedgerId())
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
    fun explicitLedgerSelectionAndNewLedgerDefaultAreIndependentAndRevalidated() {
        val cash = account("Cash", 50.0)
        val master = db.getMasterLedgerId()
        val second = ledger("Second")
        val partial = db.previewAssetLedgerScope(cash, setOf(master), includeFuture = true)
        assertEquals(listOf("Second"), partial.removedNames)
        assertEquals(listOf("Second"), partial.explicitOverrideDeniedNames)
        assertTrue(db.isAssetAvailable(second, cash))
        assertTrue(db.applyAssetAvailabilityChange(partial))
        assertFalse(db.isAssetAvailable(second, cash))
        assertTrue(cash in db.getNewLedgerDefaultAssetIds())
        val third = ledger("Third")
        assertTrue(db.isAssetAvailable(third, cash))

        db.updateLedgerAssetAvailability(second, allAssets = false, assetIds = emptySet())
        val all = setOf(master, second, third)
        val explicit = db.previewAssetLedgerScope(cash, all, includeFuture = false)
        assertEquals(listOf("Second"), explicit.explicitOverrideAllowedNames)
        assertTrue(db.applyAssetAvailabilityChange(explicit))
        assertTrue(all.all { db.isAssetAvailable(it, cash) })
        assertFalse(cash in db.getNewLedgerDefaultAssetIds())
        val futureOnly = db.previewAssetLedgerScope(cash, all, includeFuture = true)
        assertTrue(futureOnly.hasChanges)
        assertTrue(futureOnly.addedNames.isEmpty() && futureOnly.removedNames.isEmpty())
        db.archiveAsset(cash)
        assertFalse(db.applyAssetAvailabilityChange(futureOnly))
        assertTrue(db.isAssetLedgerScopeAll(cash))
        assertTrue(db.getArchivedAssets().any { it.id == cash && it.isArchived })
        val emptyScopePreview = db.previewAssetLedgerScope(cash, emptySet(), true)
        assertFalse("an archived asset has no pending scope changes", emptyScopePreview.hasChanges)
        assertFalse(
            "a fresh scope request cannot re-enable an archived asset",
            db.applyAssetAvailabilityChange(db.previewAssetLedgerScope(cash, setOf(master), true))
        )
        assertTrue(db.getArchivedAssets().any { it.id == cash && it.isArchived })
        assertEquals(0, availabilityRowsForAsset("asset_ledger_policy", cash))
        assertEquals(0, availabilityRowsForAsset("asset_ledger_allow", cash))
        assertEquals(0, availabilityRowsForAsset("ledger_asset_allow", cash))
        assertEquals(0, availabilityRowsForAsset("ledger_asset_override", cash))
    }

    @Test
    fun staleAvailabilityPreviewRefusesToApplyWithoutOverwritingConcurrentScope() {
        val targetLedger = ledger("Target")
        val cash = account("Cash", 50.0)
        val preview = db.previewLedgerAssetAvailability(
            targetLedger, allAssets = false, assetIds = setOf(cash)
        )
        db.updateAssetLedgerAvailability(cash, allLedgers = false, ledgerIds = setOf(db.getMasterLedgerId()))

        assertFalse(db.applyAssetAvailabilityChange(preview))
        assertTrue(db.getLedgerIncludesFutureAssets(targetLedger))
        assertFalse(db.isLedgerAssetScopeAll(targetLedger))
        assertFalse(db.isAssetAvailable(targetLedger, cash))
        assertTrue(db.isAssetAvailable(db.getMasterLedgerId(), cash))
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
