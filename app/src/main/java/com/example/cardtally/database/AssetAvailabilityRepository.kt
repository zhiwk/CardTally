package com.example.cardtally.database

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

/**
 * Both sides of a ledger/asset relationship are explicit. A missing policy row means "all";
 * mode 1 uses its allow-list, while a ledger mode-0 row can keep future inclusion on and let
 * per-account overrides pin the current active-account selection.
 */
internal class AssetAvailabilityRepository(
    private val readableDatabase: () -> SQLiteDatabase,
    private val writableDatabase: () -> SQLiteDatabase
) {
    enum class BlockReason { LEDGER_SCOPE, ASSET_SCOPE, EXPLICIT_PAIR }

    companion object {
        const val CREATE_TABLE_LEDGER_POLICY =
            "CREATE TABLE IF NOT EXISTS ledger_asset_policy (ledger_id INTEGER PRIMARY KEY, mode INTEGER NOT NULL CHECK(mode IN (0,1)))"
        const val CREATE_TABLE_LEDGER_ALLOW =
            "CREATE TABLE IF NOT EXISTS ledger_asset_allow (ledger_id INTEGER NOT NULL, asset_id INTEGER NOT NULL, PRIMARY KEY(ledger_id, asset_id))"
        const val CREATE_TABLE_ASSET_POLICY =
            "CREATE TABLE IF NOT EXISTS asset_ledger_policy (asset_id INTEGER PRIMARY KEY, mode INTEGER NOT NULL CHECK(mode IN (0,1)))"
        const val CREATE_TABLE_ASSET_ALLOW =
            "CREATE TABLE IF NOT EXISTS asset_ledger_allow (asset_id INTEGER NOT NULL, ledger_id INTEGER NOT NULL, PRIMARY KEY(asset_id, ledger_id))"
        const val CREATE_TABLE_PAIR_OVERRIDE =
            "CREATE TABLE IF NOT EXISTS ledger_asset_override (ledger_id INTEGER NOT NULL, asset_id INTEGER NOT NULL, allowed INTEGER NOT NULL CHECK(allowed IN (0,1)), PRIMARY KEY(ledger_id, asset_id))"

        /** Drops every legacy restriction so both sides fall back to the dynamic "all" default. */
        fun clearAllPolicies(db: SQLiteDatabase) {
            val ownsTransaction = !db.inTransaction()
            if (ownsTransaction) db.beginTransaction()
            try {
                db.delete("ledger_asset_policy", null, null)
                db.delete("ledger_asset_allow", null, null)
                db.delete("asset_ledger_policy", null, null)
                db.delete("asset_ledger_allow", null, null)
                db.delete("ledger_asset_override", null, null)
                if (ownsTransaction) db.setTransactionSuccessful()
            } finally {
                if (ownsTransaction) db.endTransaction()
            }
        }
    }

    fun isAvailable(ledgerId: Long, assetId: Long): Boolean {
        return isAvailable(readableDatabase(), ledgerId, assetId)
    }

    fun isAvailable(db: SQLiteDatabase, ledgerId: Long, assetId: Long): Boolean {
        val activeAsset = db.rawQuery(
            "SELECT is_archived FROM assets WHERE id = ?",
            arrayOf(assetId.toString())
        ).use { it.moveToFirst() && it.getInt(0) == 0 }
        if (!activeAsset) return false
        val explicit = db.rawQuery(
            "SELECT allowed FROM ledger_asset_override WHERE ledger_id = ? AND asset_id = ?",
            arrayOf(ledgerId.toString(), assetId.toString())
        ).use { if (it.moveToFirst()) it.getInt(0) else null }
        if (explicit != null) return explicit == 1
        return isAllowed(db, "ledger_asset_policy", "ledger_asset_allow", "ledger_id", ledgerId, assetId) &&
            isAllowed(db, "asset_ledger_policy", "asset_ledger_allow", "asset_id", assetId, ledgerId)
    }

    fun blockReasons(ledgerId: Long, assetId: Long): Set<BlockReason> =
        blockReasons(readableDatabase(), ledgerId, assetId)

    fun blockReasons(db: SQLiteDatabase, ledgerId: Long, assetId: Long): Set<BlockReason> {
        val explicit = db.rawQuery(
            "SELECT allowed FROM ledger_asset_override WHERE ledger_id = ? AND asset_id = ?",
            arrayOf(ledgerId.toString(), assetId.toString())
        ).use { if (it.moveToFirst()) it.getInt(0) else null }
        if (explicit == 1) return emptySet()
        if (explicit == 0) return setOf(BlockReason.EXPLICIT_PAIR)
        return buildSet {
            if (!isAllowed(db, "ledger_asset_policy", "ledger_asset_allow", "ledger_id", ledgerId, assetId)) {
                add(BlockReason.LEDGER_SCOPE)
            }
            if (!isAllowed(db, "asset_ledger_policy", "asset_ledger_allow", "asset_id", assetId, ledgerId)) {
                add(BlockReason.ASSET_SCOPE)
            }
        }
    }

    /** SQL predicate for the intersection of the two persisted policies. */
    fun sqlPredicate(ledgerId: Long, assetTable: String = "assets"): String {
        val id = "$assetTable.id"
        return """
            ((COALESCE((
                SELECT allowed FROM ledger_asset_override
                WHERE ledger_id = $ledgerId AND asset_id = $id
            ), -1) != 0) AND (
                COALESCE((
                    SELECT allowed FROM ledger_asset_override
                    WHERE ledger_id = $ledgerId AND asset_id = $id
                ), -1) = 1 OR (
                COALESCE((SELECT mode FROM ledger_asset_policy WHERE ledger_id = $ledgerId), 0) = 0
                OR EXISTS (SELECT 1 FROM ledger_asset_allow la WHERE la.ledger_id = $ledgerId AND la.asset_id = $id)
            ) AND (
                COALESCE((SELECT mode FROM asset_ledger_policy ap WHERE ap.asset_id = $id), 0) = 0
                OR EXISTS (SELECT 1 FROM asset_ledger_allow aa WHERE aa.asset_id = $id AND aa.ledger_id = $ledgerId)
            )))
        """.trimIndent().replace("\n", " ")
    }

    fun updateLedgerPolicy(
        ledgerId: Long,
        allAssets: Boolean,
        assetIds: Set<Long>,
        allKnownAssetIds: Set<Long>,
        includeFuture: Boolean = allAssets
    ) {
        val db = writableDatabase()
        db.beginTransaction()
        try {
            if (!db.rawQuery(
                    "SELECT 1 FROM ledgers WHERE id = ? AND archived_at IS NULL",
                    arrayOf(ledgerId.toString())
                ).use { it.moveToFirst() }
            ) return
            writeLedgerPolicy(db, ledgerId, allAssets, assetIds, allKnownAssetIds, includeFuture)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun ledgerIncludesFutureAssets(ledgerId: Long): Boolean =
        readableDatabase().rawQuery(
            "SELECT mode FROM ledger_asset_policy WHERE ledger_id = ?",
            arrayOf(ledgerId.toString())
        ).use { !it.moveToFirst() || it.getInt(0) == 0 }

    fun newLedgerDefaultAssetIds(): Set<Long> {
        val db = readableDatabase()
        return readIds(db, "SELECT id FROM assets WHERE is_archived = 0").filterTo(mutableSetOf()) { assetId ->
            // A future ledger is not silently added to an explicitly limited asset-side allow-list.
            isAllowed(db, "asset_ledger_policy", "asset_ledger_allow", "asset_id", assetId, -1L)
        }
    }

    fun previewLedgerScope(
        ledgerId: Long,
        assetIds: Set<Long>,
        includeFuture: Boolean
    ): DatabaseHelper.AssetAvailabilityChangePreview {
        val db = readableDatabase()
        db.beginTransactionNonExclusive()
        return try {
            val assets = readNamedRows(db, "assets", "is_archived = 0")
            val knownIds = assets.mapTo(mutableSetOf()) { it.first }
            val selected = assetIds.intersect(knownIds)
            val before = knownIds.filterTo(mutableSetOf()) { isAvailable(db, ledgerId, it) }
            val overrides = readLedgerOverrides(db, ledgerId)
            val names = assets.toMap()
            val targetAll = selected.containsAll(knownIds)
            val preview = DatabaseHelper.AssetAvailabilityChangePreview(
                ledgerId = ledgerId,
                assetId = null,
                targetAll = targetAll,
                addedNames = (selected - before).mapNotNull(names::get),
                removedNames = (before - selected).mapNotNull(names::get),
                explicitOverrideNames = overrides.keys.mapNotNull(names::get),
                explicitOverrideAllowedNames = overrides.filterValues { it }.keys.mapNotNull(names::get),
                explicitOverrideDeniedNames = overrides.filterValues { !it }.keys.mapNotNull(names::get),
                hasChanges = selected != before || ledgerIncludesFutureAssets(db, ledgerId) != includeFuture,
                selectedIds = selected,
                expectedRevision = policyRevision(db),
                targetIncludeFuture = includeFuture,
                forceExplicitRange = true
            )
            db.setTransactionSuccessful()
            preview
        } finally {
            db.endTransaction()
        }
    }

    fun previewNewLedgerScope(
        assetIds: Set<Long>,
        includeFuture: Boolean
    ): DatabaseHelper.NewLedgerAvailabilityPreview {
        val db = readableDatabase()
        db.beginTransactionNonExclusive()
        return try {
            val assets = readNamedRows(db, "assets", "is_archived = 0")
            val defaults = assets.filterTo(mutableListOf()) { (id, _) ->
                isAllowed(db, "asset_ledger_policy", "asset_ledger_allow", "asset_id", id, -1L)
            }
            val defaultIds = defaults.mapTo(mutableSetOf()) { it.first }
            val selected = assetIds.intersect(assets.mapTo(mutableSetOf()) { it.first })
            val names = assets.toMap()
            DatabaseHelper.NewLedgerAvailabilityPreview(
                addedNames = (selected - defaultIds).mapNotNull(names::get),
                removedNames = (defaultIds - selected).mapNotNull(names::get),
                includeFuture = includeFuture,
                hasChanges = selected != defaultIds || !includeFuture,
                selectedIds = selected,
                expectedRevision = policyRevision(db)
            ).also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    fun revisionMatches(db: SQLiteDatabase, expectedRevision: String): Boolean =
        policyRevision(db) == expectedRevision

    fun applyLedgerSettings(
        db: SQLiteDatabase,
        preview: DatabaseHelper.AssetAvailabilityChangePreview
    ): Boolean {
        val ledgerId = preview.ledgerId ?: return false
        if (preview.assetId != null) return false
        if (!db.rawQuery(
                "SELECT 1 FROM ledgers WHERE id = ? AND archived_at IS NULL",
                arrayOf(ledgerId.toString())
            ).use { it.moveToFirst() }
        ) {
            return false
        }
        if (preview.hasChanges) {
            val allIds = readIds(db, "SELECT id FROM assets")
            writeLedgerPolicy(
                db, ledgerId, preview.targetAll, preview.selectedIds, allIds,
                preview.targetIncludeFuture, preview.forceExplicitRange
            )
        }
        return true
    }

    fun applyNewLedgerScope(
        db: SQLiteDatabase,
        ledgerId: Long,
        assetIds: Set<Long>,
        includeFuture: Boolean
    ) {
        val allIds = readIds(db, "SELECT id FROM assets")
        val activeIds = readIds(db, "SELECT id FROM assets WHERE is_archived = 0")
        writeLedgerPolicy(
            db, ledgerId, assetIds.containsAll(activeIds), assetIds, allIds,
            includeFuture, forceExplicitRange = true
        )
    }

    fun updateAssetPolicy(
        assetId: Long,
        allLedgers: Boolean,
        ledgerIds: Set<Long>,
        allKnownLedgerIds: Set<Long>
    ) {
        val db = writableDatabase()
        db.beginTransaction()
        try {
            writeAssetPolicy(db, assetId, allLedgers, ledgerIds, allKnownLedgerIds)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun previewLedgerChange(
        ledgerId: Long,
        allAssets: Boolean,
        assetIds: Set<Long>
    ): DatabaseHelper.AssetAvailabilityChangePreview {
        val db = readableDatabase()
        db.beginTransactionNonExclusive()
        return try {
            val assets = readNamedRows(db, "assets")
            val knownIds = assets.mapTo(mutableSetOf()) { it.first }
            val selected = assetIds.intersect(knownIds)
            val before = knownIds.filterTo(mutableSetOf()) { isAvailable(db, ledgerId, it) }
            val after = if (allAssets) {
                knownIds.filterTo(mutableSetOf()) {
                    isAllowed(db, "asset_ledger_policy", "asset_ledger_allow", "asset_id", it, ledgerId)
                }
            } else selected
            val overrides = db.rawQuery(
                "SELECT asset_id, allowed FROM ledger_asset_override WHERE ledger_id = ? ORDER BY asset_id",
                arrayOf(ledgerId.toString())
            ).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getLong(0) to (cursor.getInt(1) == 1)) }
            }
            val names = assets.toMap()
            val allowedNames = overrides.filter { it.second }.mapNotNull { names[it.first] }
            val deniedNames = overrides.filterNot { it.second }.mapNotNull { names[it.first] }
            val modeChanged = isLedgerScopeAll(db, ledgerId) != allAssets
            val currentIds = if (allAssets) emptySet() else readLongSet(
                db, "SELECT asset_id FROM ledger_asset_allow WHERE ledger_id = ?", ledgerId
            )
            val policyChanged = modeChanged || (!allAssets && currentIds != selected)
            val added = after - before
            val removed = before - after
            val preview = DatabaseHelper.AssetAvailabilityChangePreview(
                ledgerId = ledgerId,
                assetId = null,
                targetAll = allAssets,
                addedNames = added.mapNotNull(names::get),
                removedNames = removed.mapNotNull(names::get),
                explicitOverrideNames = overrides.mapNotNull { names[it.first] },
                explicitOverrideAllowedNames = allowedNames,
                explicitOverrideDeniedNames = deniedNames,
                hasChanges = policyChanged || added.isNotEmpty() || removed.isNotEmpty() || overrides.isNotEmpty(),
                selectedIds = selected,
                expectedRevision = policyRevision(db)
            )
            db.setTransactionSuccessful()
            preview
        } finally {
            db.endTransaction()
        }
    }

    fun previewAssetChange(
        assetId: Long,
        allLedgers: Boolean,
        ledgerIds: Set<Long>,
        includeFuture: Boolean? = null
    ): DatabaseHelper.AssetAvailabilityChangePreview {
        val db = readableDatabase()
        db.beginTransactionNonExclusive()
        return try {
            val ledgers = readNamedRows(db, "ledgers")
            val knownIds = ledgers.mapTo(mutableSetOf()) { it.first }
            val selected = ledgerIds.intersect(knownIds)
            val before = knownIds.filterTo(mutableSetOf()) { isAvailable(db, it, assetId) }
            if (includeFuture != null) {
                // A checked ledger can override a restriction on the ledger side, and vice versa.
                val defaults = knownIds.filterTo(mutableSetOf()) {
                    isAllowed(db, "ledger_asset_policy", "ledger_asset_allow", "ledger_id", it, assetId)
                }
                val names = ledgers.toMap()
                val allowed = selected - defaults
                val denied = if (includeFuture) defaults - selected else emptySet()
                val preview = DatabaseHelper.AssetAvailabilityChangePreview(
                    ledgerId = null, assetId = assetId, targetAll = selected == knownIds,
                    addedNames = (selected - before).mapNotNull(names::get),
                    removedNames = (before - selected).mapNotNull(names::get),
                    explicitOverrideNames = (allowed + denied).mapNotNull(names::get),
                    explicitOverrideAllowedNames = allowed.mapNotNull(names::get),
                    explicitOverrideDeniedNames = denied.mapNotNull(names::get),
                    hasChanges = selected != before || includeFuture != isAssetScopeAll(db, assetId),
                    selectedIds = selected, expectedRevision = policyRevision(db),
                    targetIncludeFuture = includeFuture, forceExplicitRange = true
                )
                db.setTransactionSuccessful()
                return preview
            }
            val after = if (allLedgers) {
                knownIds.filterTo(mutableSetOf()) {
                    isAllowed(db, "ledger_asset_policy", "ledger_asset_allow", "ledger_id", it, assetId)
                }
            } else selected
            val overrides = db.rawQuery(
                "SELECT ledger_id, allowed FROM ledger_asset_override WHERE asset_id = ? ORDER BY ledger_id",
                arrayOf(assetId.toString())
            ).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getLong(0) to (cursor.getInt(1) == 1)) }
            }
            val names = ledgers.toMap()
            val allowedNames = overrides.filter { it.second }.mapNotNull { names[it.first] }
            val deniedNames = overrides.filterNot { it.second }.mapNotNull { names[it.first] }
            val modeChanged = isAssetScopeAll(db, assetId) != allLedgers
            val currentIds = if (allLedgers) emptySet() else readLongSet(
                db, "SELECT ledger_id FROM asset_ledger_allow WHERE asset_id = ?", assetId
            )
            val policyChanged = modeChanged || (!allLedgers && currentIds != selected)
            val added = after - before
            val removed = before - after
            val preview = DatabaseHelper.AssetAvailabilityChangePreview(
                ledgerId = null,
                assetId = assetId,
                targetAll = allLedgers,
                addedNames = added.mapNotNull(names::get),
                removedNames = removed.mapNotNull(names::get),
                explicitOverrideNames = overrides.mapNotNull { names[it.first] },
                explicitOverrideAllowedNames = allowedNames,
                explicitOverrideDeniedNames = deniedNames,
                hasChanges = policyChanged || added.isNotEmpty() || removed.isNotEmpty() || overrides.isNotEmpty(),
                selectedIds = selected,
                expectedRevision = policyRevision(db)
            )
            db.setTransactionSuccessful()
            preview
        } finally {
            db.endTransaction()
        }
    }

    fun applyChange(preview: DatabaseHelper.AssetAvailabilityChangePreview): Boolean {
        if (!preview.hasChanges) return true
        val db = writableDatabase()
        db.beginTransaction()
        return try {
            if (policyRevision(db) != preview.expectedRevision) return false
            if (preview.ledgerId != null) {
                if (!db.rawQuery(
                        "SELECT 1 FROM ledgers WHERE id = ? AND archived_at IS NULL",
                        arrayOf(preview.ledgerId.toString())
                    ).use { it.moveToFirst() }
                ) return false
                val knownIds = readIds(db, "SELECT id FROM assets")
                writeLedgerPolicy(
                    db, preview.ledgerId, preview.targetAll, preview.selectedIds, knownIds,
                    preview.targetIncludeFuture, preview.forceExplicitRange
                )
            } else {
                val assetId = requireNotNull(preview.assetId)
                val knownIds = readIds(db, "SELECT id FROM ledgers")
                if (preview.forceExplicitRange) {
                    if (!db.rawQuery("SELECT 1 FROM assets WHERE id = ? AND is_archived = 0",
                            arrayOf(assetId.toString())).use { it.moveToFirst() }) return false
                    writeAssetPolicy(db, assetId, preview.targetIncludeFuture, preview.selectedIds, knownIds,
                        forceExplicitRange = true)
                } else {
                    writeAssetPolicy(db, assetId, preview.targetAll, preview.selectedIds, knownIds)
                }
            }
            db.setTransactionSuccessful()
            true
        } finally {
            db.endTransaction()
        }
    }

    private fun writeLedgerPolicy(
        db: SQLiteDatabase,
        ledgerId: Long,
        allAssets: Boolean,
        assetIds: Set<Long>,
        allKnownAssetIds: Set<Long>,
        includeFuture: Boolean = allAssets,
        forceExplicitRange: Boolean = false
    ) {
        val activeIds = readIds(db, "SELECT id FROM assets WHERE is_archived = 0").intersect(allKnownAssetIds)
        val selected = assetIds.intersect(activeIds)
        val useDynamicAll = includeFuture && allAssets && !forceExplicitRange
        if (useDynamicAll) {
            db.delete("ledger_asset_policy", "ledger_id = ?", arrayOf(ledgerId.toString()))
        } else if (includeFuture) {
            db.insertWithOnConflict(
                "ledger_asset_policy", null,
                ContentValues().apply { put("ledger_id", ledgerId); put("mode", 0) },
                SQLiteDatabase.CONFLICT_REPLACE
            )
        } else {
            db.insertWithOnConflict(
                "ledger_asset_policy", null,
                ContentValues().apply { put("ledger_id", ledgerId); put("mode", 1) },
                SQLiteDatabase.CONFLICT_REPLACE
            )
        }
        db.delete("ledger_asset_allow", "ledger_id = ?", arrayOf(ledgerId.toString()))
        if (!includeFuture) selected.forEach { id ->
            db.insertWithOnConflict(
                "ledger_asset_allow", null,
                ContentValues().apply { put("ledger_id", ledgerId); put("asset_id", id) },
                SQLiteDatabase.CONFLICT_IGNORE
            )
        }
        if (useDynamicAll) {
            activeIds.forEach { id ->
                db.delete(
                    "ledger_asset_override",
                    "ledger_id = ? AND asset_id = ?",
                    arrayOf(ledgerId.toString(), id.toString())
                )
            }
        } else {
            activeIds.forEach { id ->
                val desired = id in selected
                if (isAvailable(db, ledgerId, id) != desired) {
                    db.insertWithOnConflict(
                        "ledger_asset_override", null,
                        ContentValues().apply {
                            put("ledger_id", ledgerId)
                            put("asset_id", id)
                            put("allowed", if (desired) 1 else 0)
                        },
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                }
            }
        }
    }

    private fun writeAssetPolicy(
        db: SQLiteDatabase,
        assetId: Long,
        allLedgers: Boolean,
        ledgerIds: Set<Long>,
        allKnownLedgerIds: Set<Long>,
        forceExplicitRange: Boolean = false
    ) {
        if (allLedgers) {
            db.delete("asset_ledger_policy", "asset_id = ?", arrayOf(assetId.toString()))
        } else {
            db.insertWithOnConflict(
                "asset_ledger_policy", null,
                ContentValues().apply { put("asset_id", assetId); put("mode", 1) },
                SQLiteDatabase.CONFLICT_REPLACE
            )
        }
        db.delete("asset_ledger_allow", "asset_id = ?", arrayOf(assetId.toString()))
        db.delete("ledger_asset_override", "asset_id = ?", arrayOf(assetId.toString()))
        if (!allLedgers) ledgerIds.forEach { id ->
            db.insertWithOnConflict(
                "asset_ledger_allow", null,
                ContentValues().apply { put("asset_id", assetId); put("ledger_id", id) },
                SQLiteDatabase.CONFLICT_IGNORE
            )
        }
        if (!allLedgers || forceExplicitRange) allKnownLedgerIds.forEach { id ->
            if (forceExplicitRange && isAvailable(db, id, assetId) == (id in ledgerIds)) return@forEach
            db.insertWithOnConflict(
                "ledger_asset_override", null,
                ContentValues().apply {
                    put("ledger_id", id)
                    put("asset_id", assetId)
                    put("allowed", if (id in ledgerIds) 1 else 0)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
        }
    }

    private fun isLedgerScopeAll(db: SQLiteDatabase, ledgerId: Long): Boolean {
        val activeOverrides = db.rawQuery(
            "SELECT 1 FROM ledger_asset_override o JOIN assets a ON a.id = o.asset_id " +
                "WHERE o.ledger_id = ? AND a.is_archived = 0 LIMIT 1",
            arrayOf(ledgerId.toString())
        ).use { it.moveToFirst() }
        return !activeOverrides && ledgerIncludesFutureAssets(db, ledgerId)
    }

    private fun ledgerIncludesFutureAssets(db: SQLiteDatabase, ledgerId: Long): Boolean =
        db.rawQuery(
            "SELECT mode FROM ledger_asset_policy WHERE ledger_id = ?",
            arrayOf(ledgerId.toString())
        ).use { !it.moveToFirst() || it.getInt(0) == 0 }

    private fun isAssetScopeAll(db: SQLiteDatabase, assetId: Long): Boolean =
        db.rawQuery(
            "SELECT mode FROM asset_ledger_policy WHERE asset_id = ?",
            arrayOf(assetId.toString())
        ).use { !it.moveToFirst() || it.getInt(0) == 0 }

    private fun readLongSet(db: SQLiteDatabase, sql: String, id: Long): Set<Long> =
        db.rawQuery(sql, arrayOf(id.toString())).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getLong(0)) }
        }

    private fun readIds(db: SQLiteDatabase, sql: String): Set<Long> =
        db.rawQuery(sql, null).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getLong(0)) }
        }

    private fun readNamedRows(db: SQLiteDatabase, table: String, where: String? = null): List<Pair<Long, String>> =
        db.rawQuery("SELECT id, name FROM $table${where?.let { " WHERE $it" }.orEmpty()} ORDER BY id", null).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getLong(0) to cursor.getString(1)) }
        }

    private fun readLedgerOverrides(db: SQLiteDatabase, ledgerId: Long): Map<Long, Boolean> =
        db.rawQuery(
            "SELECT asset_id, allowed FROM ledger_asset_override WHERE ledger_id = ?",
            arrayOf(ledgerId.toString())
        ).use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getLong(0), cursor.getInt(1) == 1) }
        }

    private fun policyRevision(db: SQLiteDatabase): String {
        val queries = listOf(
            "SELECT id, name, is_archived FROM assets ORDER BY id",
            "SELECT id, name FROM ledgers ORDER BY id",
            "SELECT ledger_id, mode FROM ledger_asset_policy ORDER BY ledger_id",
            "SELECT ledger_id, asset_id FROM ledger_asset_allow ORDER BY ledger_id, asset_id",
            "SELECT asset_id, mode FROM asset_ledger_policy ORDER BY asset_id",
            "SELECT asset_id, ledger_id FROM asset_ledger_allow ORDER BY asset_id, ledger_id",
            "SELECT ledger_id, asset_id, allowed FROM ledger_asset_override ORDER BY ledger_id, asset_id"
        )
        val state = buildString {
            queries.forEach { sql ->
                append(sql).append('|')
                db.rawQuery(sql, null).use { cursor ->
                    while (cursor.moveToNext()) {
                        for (index in 0 until cursor.columnCount) {
                            append(if (cursor.isNull(index)) "<null>" else cursor.getString(index))
                                .append('\u0000')
                        }
                        append('\u0001')
                    }
                }
            }
        }
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(state.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun getLedgerAllowList(ledgerId: Long): Set<Long>? {
        val db = readableDatabase()
        val policy = db.rawQuery(
            "SELECT 1 FROM ledger_asset_policy WHERE ledger_id = ?",
            arrayOf(ledgerId.toString())
        ).use { it.moveToFirst() }
        val overrides = db.rawQuery(
            "SELECT 1 FROM ledger_asset_override WHERE ledger_id = ? LIMIT 1",
            arrayOf(ledgerId.toString())
        ).use { it.moveToFirst() }
        if (!policy && !overrides) return null
        return db.rawQuery("SELECT id FROM assets ORDER BY id", null).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) {
                    val assetId = cursor.getLong(0)
                    if (isAvailable(db, ledgerId, assetId)) add(assetId)
                }
            }
        }
    }

    fun isLedgerScopeAll(ledgerId: Long): Boolean =
        isLedgerScopeAll(readableDatabase(), ledgerId)

    fun getAssetAllowList(assetId: Long): Set<Long>? {
        val db = readableDatabase()
        val policy = db.rawQuery(
            "SELECT 1 FROM asset_ledger_policy WHERE asset_id = ?",
            arrayOf(assetId.toString())
        ).use { it.moveToFirst() }
        val overrides = db.rawQuery(
            "SELECT 1 FROM ledger_asset_override WHERE asset_id = ? LIMIT 1",
            arrayOf(assetId.toString())
        ).use { it.moveToFirst() }
        if (!policy && !overrides) return null
        return db.rawQuery("SELECT id FROM ledgers ORDER BY id", null).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) {
                    val ledgerId = cursor.getLong(0)
                    if (isAvailable(db, ledgerId, assetId)) add(ledgerId)
                }
            }
        }
    }

    fun isAssetScopeAll(assetId: Long): Boolean =
        readableDatabase().rawQuery(
            "SELECT mode FROM asset_ledger_policy WHERE asset_id = ?",
            arrayOf(assetId.toString())
        ).use { !it.moveToFirst() || it.getInt(0) == 0 }

    private fun isAllowed(
        db: SQLiteDatabase,
        policyTable: String,
        allowTable: String,
        policyKeyColumn: String,
        policyKey: Long,
        allowedId: Long
    ): Boolean {
        val mode = db.rawQuery(
            "SELECT mode FROM $policyTable WHERE $policyKeyColumn = ?",
            arrayOf(policyKey.toString())
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        if (mode == 0) return true
        val allowKeyColumn = if (policyTable == "ledger_asset_policy") "ledger_id" else "asset_id"
        val allowValueColumn = if (policyTable == "ledger_asset_policy") "asset_id" else "ledger_id"
        return db.rawQuery(
            "SELECT 1 FROM $allowTable WHERE $allowKeyColumn = ? AND $allowValueColumn = ?",
            arrayOf(policyKey.toString(), allowedId.toString())
        ).use { it.moveToFirst() }
    }
}
