package com.example.cardtally.database

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.model.Asset
import com.example.cardtally.testing.IsolatedTestGuard
import com.example.cardtally.util.DataTransferManager
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DataTransferManagerTest {
    private lateinit var context: Context
    private lateinit var databaseHelper: DatabaseHelper

    @Before
    fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("CardTally.db")
        databaseHelper = DatabaseHelper(context)
    }

    @After
    fun tearDown() {
        databaseHelper.close()
        context.deleteDatabase("CardTally.db")
    }

    @Test
    fun exportAndImport_preservesNegativeAssetAndMergesWithoutDuplication() {
        val assetId = databaseHelper.addAsset(Asset(name = "Liability", amount = -123.45))
        assertTrue(assetId > 0)
        val manager = DataTransferManager(context)
        val json = manager.exportJson()
        manager.close()
        databaseHelper.close()
        context.deleteDatabase("CardTally.db")

        val imported = DataTransferManager(context)
        val first = imported.importJson(json)
        assertEquals(1, first.assets)
        val verificationHelper = DatabaseHelper(context)
        assertEquals(-123.45, verificationHelper.getAllAssets().single { it.name == "Liability" }.amount, 0.001)
        verificationHelper.close()
        val second = imported.importJson(json)
        assertEquals(0, second.assets)
        imported.close()
    }

    @Test
    fun legacyJsonGroupsDefaultImportedAssetsToAllLedgersWithoutIsolation() {
        val root = JSONObject()
            .put("format", "cardtally-json")
            .put("version", 1)
            .put("sourceId", "legacy-assets-source")
            .put("tables", JSONObject()
                .put("ledgers", JSONArray()
                    .put(JSONObject().put("id", 1).put("name", "Legacy main"))
                    .put(JSONObject().put("id", 2).put("name", "Legacy shared"))
                    .put(JSONObject().put("id", 3).put("name", "Legacy business")))
                .put("ledger_shared_ledgers", JSONArray()
                    .put(JSONObject().put("ledger_id", 2).put("source_ledger_id", 1)))
                .put("assets", JSONArray()
                    .put(JSONObject().put("id", 10).put("ledger_id", 1).put("name", "Main cash")
                        .put("amount", 10_000).put("type", 0))
                    .put(JSONObject().put("id", 11).put("ledger_id", 3).put("name", "Business cash")
                        .put("amount", 20_000).put("type", 0))))

        DataTransferManager(context).use { it.importJson(root.toString()) }
        val importedLedgers = databaseHelper.getLedgers().associateBy { it.name }
        val main = importedLedgers.getValue("Legacy main").id
        val shared = importedLedgers.getValue("Legacy shared").id
        val business = importedLedgers.getValue("Legacy business").id
        val assets = databaseHelper.getAllAssets().associateBy { it.name }
        val mainCash = assets.getValue("Main cash").id
        val businessCash = assets.getValue("Business cash").id

        assertTrue(databaseHelper.isAssetAvailable(main, mainCash))
        assertTrue(databaseHelper.isAssetAvailable(shared, mainCash))
        assertTrue(databaseHelper.isAssetAvailable(business, businessCash))
        assertTrue(databaseHelper.isAssetAvailable(main, businessCash))
        assertTrue(databaseHelper.isAssetAvailable(business, mainCash))
        assertEquals(setOf(mainCash, businessCash), databaseHelper.getAllAssets(business).map { it.id }.toSet())
        assertEquals(30_000L, databaseHelper.getTotalAssetsMinor())
        val sharedLedgerRows = databaseHelper.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM ledger_shared_ledgers", null
        ).use { it.moveToFirst(); it.getInt(0) }
        assertEquals(0, sharedLedgerRows)
        assertAvailabilityTablesEmpty()
    }

    @Test
    fun legacyJsonV3PoliciesDoNotRestoreIsolationRestrictions() {
        val root = JSONObject()
            .put("format", "cardtally-json")
            .put("version", 3)
            .put("sourceId", "legacy-v3-policy-source")
            .put("tables", JSONObject()
                .put("ledgers", JSONArray()
                    .put(JSONObject().put("id", 1).put("name", "Legacy main"))
                    .put(JSONObject().put("id", 2).put("name", "Legacy other")))
                .put("assets", JSONArray().put(
                    JSONObject().put("id", 10).put("ledger_id", 1).put("name", "Cash")
                        .put("amount", 5000).put("type", 0)))
                .put("ledger_asset_policy", JSONArray()
                    .put(JSONObject().put("ledger_id", 2).put("mode", 1)))
                .put("asset_ledger_policy", JSONArray()
                    .put(JSONObject().put("asset_id", 10).put("mode", 1)))
                .put("ledger_asset_allow", JSONArray())
                .put("asset_ledger_allow", JSONArray())
                .put("ledger_asset_override", JSONArray()
                    .put(JSONObject().put("ledger_id", 2).put("asset_id", 10).put("allowed", 0))))

        DataTransferManager(context).use { it.importJson(root.toString()) }
        val ledgers = databaseHelper.getLedgers().associateBy { it.name }
        val cash = databaseHelper.getAllAssets().single().id
        assertTrue(databaseHelper.isAssetAvailable(ledgers.getValue("Legacy main").id, cash))
        assertTrue(databaseHelper.isAssetAvailable(ledgers.getValue("Legacy other").id, cash))
        assertAvailabilityTablesEmpty()
        assertLegacyTransferImportIntegrity()
    }

    private fun assertLegacyTransferImportIntegrity() {
        val manager = DataTransferManager(context)
        try {
            val invalidCases = listOf(
                Triple("missing-endpoint", 10L, null),
                Triple("unmapped-endpoint", 99L, 11L),
                Triple("same-mapped-asset", 10L, 11L)
            )
            invalidCases.forEach { (case, from, to) ->
                if (case == "same-mapped-asset") {
                    val sharedAssetId = databaseHelper.addAsset(Asset(name = "Shared target", amount = 20.0))
                    listOf(10L, 11L).forEach { sourceAssetId ->
                        databaseHelper.writableDatabase.execSQL(
                            "INSERT OR REPLACE INTO backup_import_map(source_id, table_name, source_row_id, local_row_id) " +
                                "VALUES (?, 'assets', ?, ?)",
                            arrayOf("legacy-transfer-$case", sourceAssetId.toString(), sharedAssetId)
                        )
                    }
                }
                val beforeLedgerIds = databaseHelper.getLedgers().map { it.id }.toSet()
                val beforeAssets = databaseHelper.getAllAssets().map { it.id to it.amount }
                val beforeRecordCount = tableCount("records")
                val beforeImportMapCount = tableCount("backup_import_map")
                val error = org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
                    manager.importJson(
                        legacyTransferJson(
                            sourceId = "legacy-transfer-$case",
                            ledgerName = "Invalid transfer $case",
                            fromAssetId = from,
                            toAssetId = to
                        )
                    )
                }
                assertTrue(error.message.orEmpty().contains("record id=101"))
                assertEquals(beforeLedgerIds, databaseHelper.getLedgers().map { it.id }.toSet())
                assertEquals(beforeAssets, databaseHelper.getAllAssets().map { it.id to it.amount })
                assertEquals(beforeRecordCount, tableCount("records"))
                assertEquals(beforeImportMapCount, tableCount("backup_import_map"))
            }

            val result = manager.importJson(
                legacyTransferJson(
                    sourceId = "legacy-transfer-valid",
                    ledgerName = "Valid transfer",
                    fromAssetId = 10L,
                    toAssetId = 11L
                )
            )
            assertEquals(1, result.records)
            assertEquals(
                1,
                databaseHelper.readableDatabase.rawQuery(
                    "SELECT COUNT(*) FROM records WHERE description = 'legacy transfer' " +
                        "AND type = 2 AND asset_id != destination_asset_id",
                    null
                ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            )
        } finally {
            manager.close()
        }
    }

    @Test
    fun currentJsonRoundTripPreservesLaterManualAvailabilityRestrictions() {
        val master = databaseHelper.getMasterLedgerId()
        val other = databaseHelper.addLedger("Other")
        val cash = databaseHelper.addAsset(Asset(name = "Cash", amount = 50.0, type = 0, categoryLabel = "Cash"))
        val bank = databaseHelper.addAsset(Asset(name = "Bank", amount = 80.0, type = 0, categoryLabel = "Cash"))
        databaseHelper.updateLedgerAssetAvailability(other, allAssets = false, assetIds = setOf(cash))
        databaseHelper.updateAssetLedgerAvailability(bank, allLedgers = false, ledgerIds = setOf(master))
        assertFalse(databaseHelper.isAssetAvailable(other, bank))
        val json = DataTransferManager(context).use { it.exportJson() }
        assertEquals(5, JSONObject(json).getInt("version"))
        databaseHelper.close()
        context.deleteDatabase("CardTally.db")

        val imported = DataTransferManager(context).use { it.importJson(json) }
        assertEquals(1, imported.ledgers)
        assertEquals(2, imported.assets)
        val verificationHelper = DatabaseHelper(context)
        try {
            val restoredLedgers = verificationHelper.getLedgers().associateBy { it.name }
            assertEquals(2, restoredLedgers.size)
            val restoredOther = restoredLedgers.getValue("Other").id
            val restoredMaster = verificationHelper.getMasterLedgerId()
            val restoredCash = verificationHelper.getAllAssets().single { it.name == "Cash" }.id
            val restoredBank = verificationHelper.getAllAssets().single { it.name == "Bank" }.id
            assertTrue(verificationHelper.isAssetAvailable(restoredOther, restoredCash))
            assertTrue(
                "Restored bank availability mismatch; master=$restoredMaster, other=$restoredOther, " +
                    "bank=$restoredBank, policies=${availabilityRows(verificationHelper)}",
                verificationHelper.isAssetAvailable(restoredMaster, restoredBank)
            )
            assertFalse(verificationHelper.isAssetAvailable(restoredOther, restoredBank))
            assertFalse(verificationHelper.getLedgerIncludesFutureAssets(restoredOther))
            assertFalse(verificationHelper.isAssetLedgerScopeAll(restoredBank))
            assertEquals(13_000L, verificationHelper.getTotalAssetsMinor())
        } finally {
            verificationHelper.close()
        }
    }

    @Test
    fun jsonRoundTrip_preservesArchivedLedgerAndRejectsArchiveOnlyBackup() {
        val archivedId = databaseHelper.addLedger("Archived ledger")
        assertTrue(databaseHelper.archiveLedger(archivedId))
        val json = DataTransferManager(context).use { it.exportJson() }
        val exported = JSONObject(json).getJSONObject("tables").getJSONArray("ledgers")
        assertTrue((0 until exported.length()).any {
            exported.getJSONObject(it).optLong("id") == archivedId &&
                !exported.getJSONObject(it).isNull("archived_at")
        })

        databaseHelper.close()
        context.deleteDatabase("CardTally.db")
        DataTransferManager(context).use { it.importJson(json) }
        val restored = DatabaseHelper(context)
        try {
            assertTrue(restored.getLedgers().isNotEmpty())
            assertEquals("Archived ledger", restored.getArchivedLedgers().single().name)
        } finally {
            restored.close()
        }

        val archiveOnly = JSONObject(json)
        val archiveOnlyTables = archiveOnly.getJSONObject("tables")
        val rows = archiveOnlyTables.getJSONArray("ledgers")
        for (index in 0 until rows.length()) {
            rows.getJSONObject(index).put("archived_at", 1_800_000_000_000L)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            DataTransferManager(context).use { it.importJson(archiveOnly.toString()) }
        }
    }

    private fun assertAvailabilityTablesEmpty() {
        val db = databaseHelper.readableDatabase
        listOf(
            "ledger_asset_policy", "ledger_asset_allow", "asset_ledger_policy",
            "asset_ledger_allow", "ledger_asset_override"
        ).forEach { table ->
            val count = db.rawQuery("SELECT COUNT(*) FROM $table", null).use {
                if (it.moveToFirst()) it.getInt(0) else 0
            }
            assertEquals("$table should be empty", 0, count)
        }
    }

    private fun tableCount(table: String): Int =
        databaseHelper.readableDatabase.rawQuery("SELECT COUNT(*) FROM $table", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }

    private fun legacyTransferJson(
        sourceId: String,
        ledgerName: String,
        fromAssetId: Long?,
        toAssetId: Long?
    ): String = JSONObject()
        .put("format", "cardtally-json")
        .put("version", 1)
        .put("sourceId", sourceId)
        .put(
            "tables",
            JSONObject()
                .put("ledgers", JSONArray().put(JSONObject().put("id", 1).put("name", ledgerName)))
                .put(
                    "assets",
                    JSONArray()
                        .put(
                            JSONObject().put("id", 10).put("ledger_id", 1).put("name", "Source")
                                .put("amount", 10_000).put("type", 0)
                        )
                        .put(
                            JSONObject().put("id", 11).put("ledger_id", 1).put("name", "Destination")
                                .put("amount", 10_000).put("type", 0)
                        )
                )
                .put(
                    "records",
                    JSONArray().put(
                        JSONObject()
                            .put("id", 101)
                            .put("date", "2026-12-31")
                            .put("amount", 1_000)
                            .put("category", "")
                            .put("type", 2)
                            .put("fee", 0)
                            .put("description", "legacy transfer")
                            .put("ledger_id", 1)
                            .put("asset_id", fromAssetId ?: JSONObject.NULL)
                            .put("destination_asset_id", toAssetId ?: JSONObject.NULL)
                    )
                )
        )
        .toString()

    private fun availabilityRows(helper: DatabaseHelper): String {
        val db = helper.readableDatabase
        return listOf(
            "ledger_asset_policy", "ledger_asset_allow", "asset_ledger_policy",
            "asset_ledger_allow", "ledger_asset_override"
        ).joinToString("; ") { table ->
            val rows = db.rawQuery("SELECT * FROM $table ORDER BY 1, 2", null).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add((0 until cursor.columnCount).joinToString(",") { cursor.getString(it) })
                    }
                }
            }
            "$table=$rows"
        }
    }
}
