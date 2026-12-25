package com.example.cardtally.database

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.example.cardtally.model.Category

data class CategoryMergePreview(val plan: CategoryMergePlanner.Plan, val records: Long, val recurring: Long, val undo: Long)

data class LegacyCategoryMergeItem(
    val sourceId: Long,
    val source: CategoryPath,
    val target: CategoryPath,
    val existingTargetId: Long?,
    val sourceVersion: Int,
    val records: Long,
    val recurring: Long,
    val undo: Long
)

data class LegacyCategoryMergePreview(
    val sourceVersions: List<Int>,
    val targetVersion: Int,
    val items: List<LegacyCategoryMergeItem>,
    val skippedConflicts: Int,
    val records: Long,
    val recurring: Long,
    val undo: Long
)

/** No record save/delete business calls: a merge must never replay balance effects. */
internal class CategoryMergeRepository(private val database: () -> SQLiteDatabase, private val maxDepth: () -> Int) {
    private fun rows(db: SQLiteDatabase): List<Category> = db.rawQuery("SELECT * FROM categories ORDER BY id", null).use { c ->
        fun index(name: String) = c.getColumnIndexOrThrow(name)
        buildList {
            while (c.moveToNext()) add(Category(c.getLong(index("id")), c.getString(index("name")), c.getInt(index("type")),
                c.getString(index("icon")), c.getString(index("color")),
                if (c.isNull(index("parent_id"))) null else c.getLong(index("parent_id")), c.getInt(index("sort_order"))))
        }
    }

    private fun preview(db: SQLiteDatabase, source: Long, target: Long): CategoryMergePreview {
        val plan = CategoryMergePlanner.prepare(rows(db), source, target, maxDepth())
        fun count(table: String, ids: Set<Long>): Long = ids.sumOf { id ->
            db.rawQuery("SELECT COUNT(*) FROM $table WHERE category_id = ?", arrayOf(id.toString())).use { it.moveToFirst(); it.getLong(0) }
        }
        val groups = plan.sourceNodes - plan.affectedLeaves
        if (listOf("records", "recurring_records", "record_deletion_undo").any { count(it, groups) > 0 })
            throw CategoryMergeException(CategoryMergeException.Reason.INVALID_REFERENCES)
        return CategoryMergePreview(plan, count("records", plan.affectedLeaves), count("recurring_records", plan.affectedLeaves),
            count("record_deletion_undo", plan.affectedLeaves))
    }

    private data class ExactPathRows(val roots: List<Category>, val leaves: List<Category>)

    private fun pathRows(rows: List<Category>, path: CategoryPath): ExactPathRows {
        val roots = rows.filter { it.type == path.type && it.parentId == null && it.name == path.parentName }
        val leaves = roots.flatMap { root ->
            rows.filter { it.type == path.type && it.parentId == root.id && it.name == path.leafName }
        }
        return ExactPathRows(roots, leaves)
    }

    private fun hasChildren(db: SQLiteDatabase, id: Long): Boolean =
        db.rawQuery("SELECT 1 FROM categories WHERE parent_id = ? LIMIT 1", arrayOf(id.toString())).use { it.moveToFirst() }

    private fun countFor(db: SQLiteDatabase, table: String, id: Long): Long =
        db.rawQuery("SELECT COUNT(*) FROM $table WHERE category_id = ?", arrayOf(id.toString())).use {
            it.moveToFirst(); it.getLong(0)
        }

    private fun countsByCategory(db: SQLiteDatabase, table: String): Map<Long, Long> =
        db.rawQuery("SELECT category_id, COUNT(*) FROM $table GROUP BY category_id", null).use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getLong(0), cursor.getLong(1)) }
        }

    /** Returns only exact, unique v2 leaf paths with an unambiguous v3 destination. */
    private fun legacyPreview(db: SQLiteDatabase, mappings: List<LegacyCategoryMapping>): LegacyCategoryMergePreview {
        val rows = rows(db)
        val items = mutableListOf<LegacyCategoryMergeItem>()
        val recordCounts = countsByCategory(db, "records")
        val recurringCounts = countsByCategory(db, "recurring_records")
        val undoCounts = countsByCategory(db, "record_deletion_undo")
        val parentsWithChildren = rows.mapNotNull { it.parentId }.toSet()
        var skipped = 0
        for (mapping in mappings.distinctBy { it.source }.sortedWith(
            compareBy<LegacyCategoryMapping>({ it.source.type }, { it.source.parentName }, { it.source.leafName })
        )) {
            if (mapping.source == mapping.target) continue
            val sourceRows = pathRows(rows, mapping.source)
            if (sourceRows.leaves.isEmpty()) continue
            if (sourceRows.roots.size != 1 || sourceRows.leaves.size != 1 ||
                sourceRows.leaves.single().id in parentsWithChildren
            ) {
                skipped++
                continue
            }
            val targetRows = pathRows(rows, mapping.target)
            if (targetRows.roots.size > 1 || targetRows.leaves.size > 1 ||
                (targetRows.roots.size == 1 && targetRows.roots.single().id !in parentsWithChildren) ||
                (targetRows.leaves.singleOrNull()?.id?.let { it in parentsWithChildren } == true)
            ) {
                skipped++
                continue
            }
            val source = sourceRows.leaves.single()
            val existingTargetId = targetRows.leaves.singleOrNull()?.id
            if (existingTargetId == source.id) continue
            items += LegacyCategoryMergeItem(
                source.id, mapping.source, mapping.target, existingTargetId, mapping.sourceVersion,
                recordCounts[source.id] ?: 0L,
                recurringCounts[source.id] ?: 0L,
                undoCounts[source.id] ?: 0L
            )
        }
        return LegacyCategoryMergePreview(
            items.map { it.sourceVersion }.distinct().sorted(), LegacyCategoryMappings.TARGET_VERSION, items, skipped,
            items.sumOf { it.records }, items.sumOf { it.recurring }, items.sumOf { it.undo }
        )
    }

    fun previewLegacyCategoryMerge(
        mappings: List<LegacyCategoryMapping> = LegacyCategoryMappings.allToV3
    ): LegacyCategoryMergePreview {
        val db = database()
        db.beginTransaction()
        try {
            return legacyPreview(db, mappings).also { db.setTransactionSuccessful() }
        } finally { db.endTransaction() }
    }

    fun preview(source: Long, target: Long): CategoryMergePreview {
        val db = database()
        db.beginTransaction()
        try { return preview(db, source, target).also { db.setTransactionSuccessful() } }
        finally { db.endTransaction() }
    }

    fun merge(expected: CategoryMergePreview) {
        val db = database()
        db.beginTransaction()
        try {
            val actual = preview(db, expected.plan.sourceId, expected.plan.targetId)
            if (actual != expected) throw CategoryMergeException(CategoryMergeException.Reason.STALE)
            applyPlan(db, actual.plan)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Revalidates and applies the entire user-confirmed catalog batch in one SQLite transaction. */
    fun mergeLegacyCategories(
        expected: LegacyCategoryMergePreview,
        ensureCurrentCatalog: (SQLiteDatabase) -> Unit,
        mappings: List<LegacyCategoryMapping> = LegacyCategoryMappings.allToV3
    ): Map<Long, Long> {
        val db = database()
        db.beginTransaction()
        try {
            val actual = legacyPreview(db, mappings)
            if (actual != expected) throw CategoryMergeException(CategoryMergeException.Reason.STALE)
            if (actual.items.isEmpty()) throw CategoryMergeException(CategoryMergeException.Reason.STALE)
            ensureCurrentCatalog(db)
            val rowsAfterSeed = rows(db)
            val sourceParentIds = actual.items.mapNotNull { item ->
                rowsAfterSeed.singleOrNull { it.id == item.sourceId }?.parentId
            }.toSet()
            val aliases = linkedMapOf<Long, Long>()
            for (item in actual.items) {
                val currentRows = rows(db)
                val source = currentRows.singleOrNull { it.id == item.sourceId }
                    ?: throw CategoryMergeException(CategoryMergeException.Reason.STALE)
                if (CategoryMergePlanner.path(currentRows, source.id) !=
                    "${item.source.parentName} / ${item.source.leafName}"
                ) throw CategoryMergeException(CategoryMergeException.Reason.STALE)
                val targets = pathRows(currentRows, item.target)
                if (targets.roots.size != 1 || targets.leaves.size != 1 || hasChildren(db, targets.leaves.single().id))
                    throw CategoryMergeException(CategoryMergeException.Reason.STALE)
                val perItem = preview(db, source.id, targets.leaves.single().id)
                if (perItem.records != item.records || perItem.recurring != item.recurring || perItem.undo != item.undo)
                    throw CategoryMergeException(CategoryMergeException.Reason.STALE)
                aliases.putAll(applyPlan(db, perItem.plan))
            }
            aliases.putAll(removeEmptyLegacyParents(db, sourceParentIds))
            normalizeCanonicalSortIfExact(db)
            db.setTransactionSuccessful()
            return aliases
        } finally { db.endTransaction() }
    }

    private fun applyPlan(db: SQLiteDatabase, plan: CategoryMergePlanner.Plan): Map<Long, Long> {
        val remaining = plan.result.associateBy { it.id }
        for (id in plan.affectedLeaves) {
            val targetId = plan.aliases[id] ?: id
            val target = remaining.getValue(targetId)
            val path = CategoryMergePlanner.path(plan.result, targetId)
            for (table in listOf("records", "record_deletion_undo")) {
                db.update(table, ContentValues().apply {
                    put("category_id", targetId); put("category", target.name)
                    put("category_name_snapshot", target.name); put("category_path_snapshot", path)
                }, "category_id = ?", arrayOf(id.toString()))
            }
            db.update("recurring_records", ContentValues().apply {
                put("category_id", targetId); put("category_name", target.name); put("category_path", path)
            }, "category_id = ?", arrayOf(id.toString()))
        }
        for (row in plan.result) if (row != plan.original.first { it.id == row.id }) {
            db.update("categories", ContentValues().apply {
                put("parent_id", row.parentId); put("sort_order", row.sortOrder)
            }, "id = ?", arrayOf(row.id.toString()))
        }
        db.execSQL("CREATE TABLE IF NOT EXISTS ${MergedCategoryMigration.ALIASES} (old_id INTEGER PRIMARY KEY, new_id INTEGER NOT NULL)")
        for ((old, target) in plan.aliases) {
            db.execSQL("UPDATE backup_import_map SET local_row_id = ? WHERE table_name = 'categories' AND local_row_id = ?", arrayOf(target, old))
            db.execSQL("UPDATE ${MergedCategoryMigration.ALIASES} SET new_id = ? WHERE new_id = ?", arrayOf(target, old))
            db.execSQL("INSERT OR REPLACE INTO ${MergedCategoryMigration.ALIASES} VALUES (?, ?)", arrayOf(old, target))
            db.delete("categories", "id = ?", arrayOf(old.toString()))
        }
        return plan.aliases
    }

    private fun removeEmptyLegacyParents(db: SQLiteDatabase, parentIds: Set<Long>): Map<Long, Long> {
        if (parentIds.isEmpty()) return emptyMap()
        val all = rows(db)
        val aliases = linkedMapOf<Long, Long>()
        for (id in parentIds) {
            val parent = all.singleOrNull { it.id == id && it.parentId == null } ?: continue
            if (all.any { it.parentId == id }) continue
            if (listOf("records", "recurring_records", "record_deletion_undo").any { countFor(db, it, id) != 0L }) continue
            val targetName = LegacyCategoryMappings.rootTarget(parent.type, parent.name) ?: continue
            val target = all.singleOrNull { it.type == parent.type && it.parentId == null && it.name == targetName && it.id != id }
                ?: continue
            db.execSQL("CREATE TABLE IF NOT EXISTS ${MergedCategoryMigration.ALIASES} (old_id INTEGER PRIMARY KEY, new_id INTEGER NOT NULL)")
            db.execSQL("UPDATE backup_import_map SET local_row_id = ? WHERE table_name = 'categories' AND local_row_id = ?", arrayOf(target.id, id))
            db.execSQL("UPDATE ${MergedCategoryMigration.ALIASES} SET new_id = ? WHERE new_id = ?", arrayOf(target.id, id))
            db.execSQL("INSERT OR REPLACE INTO ${MergedCategoryMigration.ALIASES} VALUES (?, ?)", arrayOf(id, target.id))
            db.delete("categories", "id = ?", arrayOf(id.toString()))
            aliases[id] = target.id
        }
        return aliases
    }

    private fun normalizeCanonicalSortIfExact(db: SQLiteDatabase) {
        val rows = rows(db)
        val keyed = rows.associateBy { row ->
            val parentName = row.parentId?.let { id -> rows.singleOrNull { it.id == id }?.name }.orEmpty()
            "${row.type}|$parentName|${row.name}"
        }
        if (rows.size != DefaultCategoryCatalog.entries.size ||
            DefaultCategoryCatalog.entries.any { it.pathKey !in keyed }
        ) return
        for (entry in DefaultCategoryCatalog.entries) {
            val row = keyed.getValue(entry.pathKey)
            if (row.sortOrder != entry.sortOrder) {
                db.update("categories", ContentValues().apply { put("sort_order", entry.sortOrder) },
                    "id = ?", arrayOf(row.id.toString()))
            }
        }
    }
}
