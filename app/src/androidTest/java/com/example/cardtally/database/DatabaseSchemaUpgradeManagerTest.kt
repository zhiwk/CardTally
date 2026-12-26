package com.example.cardtally.database

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseSchemaUpgradeManagerTest {
    @Test
    fun version51Upgrade_addsLedgerArchiveColumnsAndRetainsRows() {
        val db = SQLiteDatabase.create(null)
        try {
            db.execSQL("CREATE TABLE ledgers(id INTEGER PRIMARY KEY, name TEXT NOT NULL)")
            db.execSQL("CREATE TABLE recurring_records(id INTEGER PRIMARY KEY, enabled INTEGER NOT NULL)")
            db.execSQL("INSERT INTO ledgers(id, name) VALUES (7, 'kept')")
            db.execSQL("INSERT INTO recurring_records(id, enabled) VALUES (9, 1)")
            val manager = DatabaseSchemaUpgradeManager(
                isVerificationBuild = false,
                resetVerificationDatabase = {},
                ensureColumn = { database, table, column, sql ->
                    val exists = database.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
                        buildSet {
                            while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
                        }.contains(column)
                    }
                    if (!exists) database.execSQL(sql)
                },
                initializeAssetSortOrders = {},
                createRecurringTableAndIndex = {},
                normalizeLegacyAssetCategory = {},
                normalizeLegacyCardBank = {},
                recurringScheduleColumns = emptyList(),
                recurringArchiveEnabledColumn = DatabaseSchemaUpgradeManager.ColumnMigration(
                    "recurring_records",
                    "archive_was_enabled",
                    "ALTER TABLE recurring_records ADD COLUMN archive_was_enabled INTEGER"
                ),
                ledgerArchivedAtColumn = DatabaseSchemaUpgradeManager.ColumnMigration(
                    "ledgers",
                    "archived_at",
                    "ALTER TABLE ledgers ADD COLUMN archived_at INTEGER"
                ),
                recurringTableRebuild = DatabaseSchemaUpgradeManager.TableRebuildMigration(
                    "recurring_records",
                    "CREATE TABLE recurring_records(id INTEGER PRIMARY KEY, enabled INTEGER NOT NULL)",
                    listOf("id", "enabled")
                ),
                createPerformanceIndices = {},
                config = DatabaseSchemaUpgradeManager.Config(
                    assetTable = "assets",
                    assetSortOrderColumn = "sort_order",
                    assetSortOrderSql = "",
                    recurringDueIndexSql = ""
                )
            )

            manager.upgrade(db, 51)

            assertEquals(7L, db.rawQuery("SELECT id FROM ledgers", null).use {
                assertTrue(it.moveToFirst())
                it.getLong(0)
            })
            assertEquals(1, db.rawQuery("SELECT enabled FROM recurring_records WHERE id = 9", null).use {
                assertTrue(it.moveToFirst())
                it.getInt(0)
            })
            listOf("ledgers" to "archived_at", "recurring_records" to "archive_was_enabled").forEach { (table, column) ->
                val exists = db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
                    buildSet {
                        while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
                    }.contains(column)
                }
                assertTrue("$table.$column is added", exists)
            }
        } finally {
            db.close()
        }
    }
}
