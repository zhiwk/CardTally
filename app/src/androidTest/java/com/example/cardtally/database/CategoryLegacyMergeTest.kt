package com.example.cardtally.database

import android.content.ContentValues
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.testing.IsolatedTestGuard
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CategoryLegacyMergeTest {
    private lateinit var context: Context
    private lateinit var helper: DatabaseHelper

    @Before fun setUp() {
        IsolatedTestGuard.requireIsolatedBuild()
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("CardTally.db")
        helper = DatabaseHelper(context)
        helper.writableDatabase
        replaceWithV2Catalog()
    }

    @After fun tearDown() {
        if (::helper.isInitialized) helper.close()
        if (::context.isInitialized) context.deleteDatabase("CardTally.db")
    }

    @Test fun oneConfirmedBatchConvergesCanonicalV2AndUpdatesAllLedgerReferences() {
        val db = helper.writableDatabase
        val source = id(0, "服饰美容", "衣服")
        db.execSQL(
            "INSERT INTO records (date, amount, category, category_id, type, ledger_id) " +
                "VALUES ('2026-12-20', 1200, '衣服', ?, 0, 1), ('2026-12-21', 2300, '衣服', ?, 0, 2)",
            arrayOf(source, source)
        )
        db.execSQL(
            "INSERT INTO recurring_records (ledger_id, type, name, amount, category_id, category_name, frequency, start_date, next_due_date) " +
                "VALUES (2, 0, '周期服装', 500, ?, '衣服', 'daily', '2026-12-20', '2026-12-21')",
            arrayOf(source)
        )
        db.execSQL(
            "INSERT INTO record_deletion_undo (undo_token, expires_at, balance_delta, id, date, amount, category, category_id, type, ledger_id, fee, sort_order) " +
                "VALUES ('legacy-test-undo', 9999999999999, 0, 9001, '2026-12-20', 300, '衣服', ?, 0, 1, 0, 5)",
            arrayOf(source)
        )
        db.execSQL(
            "INSERT INTO backup_import_map (source_id, table_name, source_row_id, local_row_id) " +
                "VALUES ('legacy-test', 'categories', 'source-leaf', ?)",
            arrayOf(source)
        )

        val preview = helper.previewLegacyCategoryMerge()
        assertTrue(preview.items.isNotEmpty())
        assertEquals(2L, preview.records)
        assertEquals(1L, preview.recurring)
        assertEquals(1L, preview.undo)
        helper.mergeLegacyCategories(preview)

        assertEquals(86, scalar("SELECT COUNT(*) FROM categories"))
        assertEquals(2, scalar(
            "SELECT COUNT(*) FROM records WHERE category_id = (" +
                "SELECT c.id FROM categories c JOIN categories p ON p.id = c.parent_id " +
                "WHERE c.type = 0 AND p.name = '日用购物' AND c.name = '服饰鞋包')"
        ))
        assertEquals(2, scalar("SELECT COUNT(*) FROM records WHERE category = '服饰鞋包' " +
            "AND category_path_snapshot = '日用购物 / 服饰鞋包'"))
        assertEquals(1, scalar("SELECT COUNT(*) FROM recurring_records WHERE category_name = '服饰鞋包' " +
            "AND category_path = '日用购物 / 服饰鞋包' AND ledger_id = 2 AND amount = 500"))
        assertEquals(1, scalar("SELECT COUNT(*) FROM record_deletion_undo WHERE category = '服饰鞋包' " +
            "AND category_path_snapshot = '日用购物 / 服饰鞋包' AND amount = 300"))
        assertEquals(2, scalar("SELECT COUNT(*) FROM records WHERE amount IN (1200, 2300)"))
        assertEquals(0, scalar("SELECT COUNT(*) FROM categories WHERE name IN ('服饰美容', '数码电子', '旅行度假')"))
        assertEquals(2, scalar("SELECT catalog_version FROM category_defaults_state WHERE id = 1"))
        assertEquals(0, helper.previewLegacyCategoryMerge().items.size)
        assertEquals(targetId(0, "日用购物", "服饰鞋包"),
            scalarLong("SELECT local_row_id FROM backup_import_map WHERE source_id = 'legacy-test'"))
    }

    @Test fun stalePreviewAndWriteFailureDoNotPartiallyAppendOrMerge() {
        val db = helper.writableDatabase
        val source = id(0, "服饰美容", "衣服")
        val before = scalar("SELECT COUNT(*) FROM categories")
        val preview = helper.previewLegacyCategoryMerge()
        db.execSQL("UPDATE categories SET name = '改名冲突' WHERE id = ?", arrayOf(source))
        try {
            helper.mergeLegacyCategories(preview)
            fail("Expected stale legacy preview")
        } catch (error: CategoryMergeException) {
            assertEquals(CategoryMergeException.Reason.STALE, error.reason)
        }
        db.execSQL("UPDATE categories SET name = '衣服' WHERE id = ?", arrayOf(source))
        val current = helper.previewLegacyCategoryMerge()
        db.execSQL(
            "CREATE TRIGGER fail_legacy_merge BEFORE DELETE ON categories " +
                "WHEN OLD.id = $source BEGIN SELECT RAISE(ABORT, 'injected'); END"
        )
        try {
            helper.mergeLegacyCategories(current)
            fail("Expected injected batch failure")
        } catch (_: android.database.sqlite.SQLiteException) {
            // The catalog append and earlier batch items must roll back with the failing item.
        }
        assertEquals(before, scalar("SELECT COUNT(*) FROM categories"))
        assertEquals("衣服", helper.getCategoryById(source)?.name)
        assertEquals(0, scalar("SELECT COUNT(*) FROM categories WHERE name = '休闲娱乐'"))
    }

    private fun replaceWithV2Catalog() {
        val db = helper.writableDatabase
        db.delete("categories", null, null)
        db.execSQL("UPDATE category_defaults_state SET catalog_version = 2 WHERE id = 1")
        val parents = mutableMapOf<Pair<Int, String>, Long>()
        for (entry in CategoryCatalogV2.entries) {
            val values = ContentValues().apply {
                put("name", entry.name)
                put("type", entry.type)
                put("icon", entry.icon)
                put("sort_order", entry.sortOrder)
                put("ledger_id", 1L)
                entry.parent?.let { put("parent_id", parents.getValue(entry.type to it)) }
            }
            val id = db.insertOrThrow("categories", null, values)
            if (entry.parent == null) parents[entry.type to entry.name] = id
        }
    }

    private fun id(type: Int, parent: String, leaf: String): Long {
        val rows = helper.getAllCategories()
        val root = rows.single { it.type == type && it.parentId == null && it.name == parent }
        return rows.single { it.type == type && it.parentId == root.id && it.name == leaf }.id
    }

    private fun targetId(type: Int, parent: String, leaf: String): Long = id(type, parent, leaf)

    private fun scalar(sql: String): Int = helper.writableDatabase.rawQuery(sql, null).use {
        assertTrue(it.moveToFirst())
        it.getInt(0)
    }

    private fun scalarLong(sql: String): Long = helper.writableDatabase.rawQuery(sql, null).use {
        assertTrue(it.moveToFirst())
        it.getLong(0)
    }
}
