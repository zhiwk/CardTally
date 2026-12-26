package com.example.cardtally.database

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.example.cardtally.model.Ledger

/** Ledger and asset-pool mutation boundary. All multi-row pool changes remain transactional. */
internal class LedgerWriteRepository(
    private val writableDatabase: () -> SQLiteDatabase,
    private val currentLedgerId: () -> Long,
    private val getLedgers: () -> List<Ledger>,
    private val getDefaultLedgerId: () -> Long,
    private val getSharedSourceLedgerId: (Long) -> Long?,
    private val isAssetAvailable: (SQLiteDatabase, Long, Long) -> Boolean,
    private val columns: Columns
) {
    data class Columns(
        val ledgersTable: String,
        val ledgerId: String,
        val ledgerName: String,
        val ledgerSubtitle: String,
        val ledgerSortOrder: String,
        val ledgerIcon: String,
        val ledgerArchivedAt: String,
        val sharedLedgersTable: String,
        val sharedLedgerId: String,
        val sharedSourceLedgerId: String,
        val sharedAssetsTable: String,
        val sharedAssetId: String,
        val assetsTable: String,
        val assetId: String,
        val assetLedgerId: String,
        val assetName: String,
        val assetAmount: String,
        val assetType: String,
        val assetCategoryLabel: String,
        val assetCategoryIcon: String,
        val assetArchived: String,
        val assetPinned: String,
        val assetIncludeInTotal: String,
        val recordsTable: String,
        val recordLedgerId: String,
        val recurringTable: String,
        val recurringId: String,
        val recurringLedgerId: String,
        val recurringType: String,
        val recurringAssetId: String,
        val recurringEnabled: String,
        val recurringArchiveEnabled: String
    )

    fun addLedger(name: String, subtitle: String = "", iconName: String = "tabler_book"): Long =
        addLedger(writableDatabase(), name, subtitle, iconName)

    fun addLedger(db: SQLiteDatabase, name: String, subtitle: String = "", iconName: String = "tabler_book"): Long =
        db.insertOrThrow(columns.ledgersTable, null, ContentValues().apply {
            put(columns.ledgerName, name)
            put(columns.ledgerSubtitle, subtitle.ifBlank { "${name}账本" })
            put(columns.ledgerSortOrder, nextSortOrder(db))
            put(columns.ledgerIcon, iconName)
        })

    fun addLedgerWithAssetPool(
        name: String,
        sharedSourceLedgerId: Long?,
        copyFromLedgerId: Long?,
        iconName: String
    ): Long {
        val id = addLedger(name, iconName = iconName)
        val db = writableDatabase()
        sharedSourceLedgerId?.let { source ->
            db.insertOrThrow(columns.sharedLedgersTable, null, ContentValues().apply {
                put(columns.sharedLedgerId, id)
                put(columns.sharedSourceLedgerId, source)
            })
        }
        copyFromLedgerId?.let { source ->
            db.query(
                columns.assetsTable,
                arrayOf(columns.assetId),
                "${columns.assetLedgerId} = ?",
                arrayOf(source.toString()),
                null,
                null,
                null
            ).use { cursor -> while (cursor.moveToNext()) copyAsset(db, cursor.getLong(0), id) }
        }
        return id
    }

    fun forkAssetPool(ledgerId: Long): Boolean {
        if (getLedgers().none { it.id == ledgerId }) return false
        val root = poolRoot(ledgerId)
        if (root == ledgerId) return false
        val members = getLedgers().map { it.id }.filter { poolRoot(it) == root }
        val db = writableDatabase()
        db.beginTransaction()
        return try {
            val poolAssetIds = members.flatMapTo(mutableSetOf()) { memberId ->
                db.query(
                    columns.assetsTable,
                    arrayOf(columns.assetId),
                    "${columns.assetLedgerId} = ?",
                    arrayOf(memberId.toString()),
                    null,
                    null,
                    null
                ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) } }
            }
            poolAssetIds.forEach { assetId ->
                if (!assetExists(db, ledgerId, assetId)) copyAsset(db, assetId, ledgerId)
            }
            db.delete(columns.sharedLedgersTable, "${columns.sharedLedgerId} = ?", arrayOf(ledgerId.toString()))
            val remaining = members.filter { it != ledgerId }
            if (remaining.size == 1) {
                val onlyLedger = remaining.single()
                poolAssetIds.forEach { assetId ->
                    if (!assetExists(db, onlyLedger, assetId)) copyAsset(db, assetId, onlyLedger)
                }
                db.delete(columns.sharedLedgersTable, "${columns.sharedLedgerId} = ?", arrayOf(onlyLedger.toString()))
            }
            db.setTransactionSuccessful()
            true
        } finally {
            db.endTransaction()
        }
    }

    fun updateAssetPool(ledgerId: Long, sharedSourceLedgerId: Long?, iconName: String?, name: String?): Boolean {
        if (ledgerId != currentLedgerId() || getLedgers().none { it.id == ledgerId }) return false
        val db = writableDatabase()
        if (iconName != null || name != null) {
            db.update(
                columns.ledgersTable,
                ledgerValues(iconName, name),
                "${columns.ledgerId} = ? AND ${columns.ledgerArchivedAt} IS NULL",
                arrayOf(ledgerId.toString())
            )
        }
        db.delete(columns.sharedLedgersTable, "${columns.sharedLedgerId} = ?", arrayOf(ledgerId.toString()))
        if (sharedSourceLedgerId != null && sharedSourceLedgerId != ledgerId) {
            db.insertOrThrow(columns.sharedLedgersTable, null, ContentValues().apply {
                put(columns.sharedLedgerId, ledgerId)
                put(columns.sharedSourceLedgerId, sharedSourceLedgerId)
            })
        }
        return true
    }

    fun updateLedgerDetails(ledgerId: Long, iconName: String?, name: String?): Boolean {
        if (ledgerId != currentLedgerId()) return false
        return updateLedgerDetails(writableDatabase(), ledgerId, iconName, name)
    }

    fun updateLedgerDetails(db: SQLiteDatabase, ledgerId: Long, iconName: String?, name: String?): Boolean {
        if (activeLedgerIds(db).none { it == ledgerId }) return false
        if (iconName == null && name == null) return true
        return db.update(
            columns.ledgersTable,
            ledgerValues(iconName, name),
            "${columns.ledgerId} = ? AND ${columns.ledgerArchivedAt} IS NULL",
            arrayOf(ledgerId.toString())
        ) > 0
    }

    fun addLedgerWithAssetLinks(name: String, subtitle: String, sharedAssetIds: List<Long>, copiedAssetIds: List<Long>): Long {
        val id = addLedger(name, subtitle)
        val db = writableDatabase()
        sharedAssetIds.distinct().forEach { assetId ->
            db.insertWithOnConflict(columns.sharedAssetsTable, null, ContentValues().apply {
                put(columns.sharedLedgerId, id)
                put(columns.sharedAssetId, assetId)
            }, SQLiteDatabase.CONFLICT_IGNORE)
        }
        copiedAssetIds.distinct().forEach { copyAsset(db, it, id) }
        return id
    }

    fun copyAssetToLedger(assetId: Long, targetLedgerId: Long): Long =
        if (getLedgers().any { it.id == targetLedgerId }) copyAsset(writableDatabase(), assetId, targetLedgerId) else -1L

    fun updateLegacyLedger(ledgerId: Long, name: String, sharedAssetIds: List<Long>): Boolean {
        if (ledgerId != currentLedgerId() || getLedgers().none { it.id == ledgerId }) return false
        val db = writableDatabase()
        db.beginTransaction()
        return try {
            if (activeLedgerIds(db).none { it == ledgerId }) return false
            val updated = db.update(
                columns.ledgersTable,
                ContentValues().apply {
                    put(columns.ledgerName, name)
                    put(columns.ledgerSubtitle, "${name}账本")
                },
                "${columns.ledgerId} = ? AND ${columns.ledgerArchivedAt} IS NULL",
                arrayOf(ledgerId.toString())
            )
            db.delete(columns.sharedAssetsTable, "${columns.sharedLedgerId} = ?", arrayOf(ledgerId.toString()))
            sharedAssetIds.distinct().forEach { assetId ->
                db.insertWithOnConflict(columns.sharedAssetsTable, null, ContentValues().apply {
                    put(columns.sharedLedgerId, ledgerId)
                    put(columns.sharedAssetId, assetId)
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
            db.setTransactionSuccessful()
            updated > 0
        } finally {
            db.endTransaction()
        }
    }

    fun deleteLedgers(ledgerIds: Set<Long>): Boolean {
        if (ledgerIds.isEmpty()) return false
        val db = writableDatabase()
        db.beginTransaction()
        return try {
            val activeIds = activeLedgerIds(db)
            if (ledgerIds.size >= activeIds.size || !ledgerIds.all { it in activeIds }) return false
            ledgerIds.forEach { db.delete(columns.recordsTable, "${columns.recordLedgerId} = ?", arrayOf(it.toString())) }
            deleteSharedLedgers(db, ledgerIds)
            db.delete(
                columns.sharedLedgersTable,
                "${columns.sharedSourceLedgerId} IN (${ledgerIds.joinToString { "?" }})",
                ledgerIds.map(Long::toString).toTypedArray()
            )
            // Assets and their balances are global and survive ledger deletion unchanged.
            ledgerIds.forEach { id ->
                db.update(columns.recurringTable, ContentValues().apply { put("enabled", 0) },
                    "${columns.recurringLedgerId} = ?", arrayOf(id.toString()))
                db.delete("ledger_asset_policy", "ledger_id = ?", arrayOf(id.toString()))
                db.delete("ledger_asset_allow", "ledger_id = ?", arrayOf(id.toString()))
                db.delete("asset_ledger_allow", "ledger_id = ?", arrayOf(id.toString()))
                db.delete("ledger_asset_override", "ledger_id = ?", arrayOf(id.toString()))
            }
            db.update(
                "ai_chat_sessions",
                ContentValues().apply { putNull("ledger_id") },
                "ledger_id IN (${ledgerIds.joinToString { "?" }})",
                ledgerIds.map(Long::toString).toTypedArray()
            )
            db.delete(
                columns.ledgersTable,
                "${columns.ledgerId} IN (${ledgerIds.joinToString { "?" }})",
                ledgerIds.map(Long::toString).toTypedArray()
            )
            db.setTransactionSuccessful()
            true
        } finally {
            db.endTransaction()
        }
    }

    fun archiveLedger(ledgerId: Long, archivedAt: Long = System.currentTimeMillis()): Boolean {
        val db = writableDatabase()
        db.beginTransaction()
        return try {
            val activeIds = activeLedgerIds(db)
            if (ledgerId !in activeIds || activeIds.size <= 1) return false
            val tasks = db.query(
                columns.recurringTable,
                arrayOf(columns.recurringId, columns.recurringEnabled),
                "${columns.recurringLedgerId} = ?",
                arrayOf(ledgerId.toString()),
                null,
                null,
                null
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursor.getLong(0) to cursor.getInt(1))
                }
            }
            tasks.forEach { (id, enabled) ->
                db.update(
                    columns.recurringTable,
                    ContentValues().apply {
                        put(columns.recurringArchiveEnabled, enabled)
                        put(columns.recurringEnabled, 0)
                    },
                    "${columns.recurringId} = ?",
                    arrayOf(id.toString())
                )
            }
            val changed = db.update(
                columns.ledgersTable,
                ContentValues().apply { put(columns.ledgerArchivedAt, archivedAt) },
                "${columns.ledgerId} = ? AND ${columns.ledgerArchivedAt} IS NULL",
                arrayOf(ledgerId.toString())
            ) == 1
            if (!changed) return false
            db.setTransactionSuccessful()
            true
        } finally {
            db.endTransaction()
        }
    }

    fun restoreLedger(ledgerId: Long): Boolean {
        val db = writableDatabase()
        db.beginTransaction()
        return try {
            val restored = db.update(
                columns.ledgersTable,
                ContentValues().apply { putNull(columns.ledgerArchivedAt) },
                "${columns.ledgerId} = ? AND ${columns.ledgerArchivedAt} IS NOT NULL",
                arrayOf(ledgerId.toString())
            ) == 1
            if (!restored) return false
            db.execSQL(
                "UPDATE ${columns.recurringTable} " +
                    "SET ${columns.recurringEnabled} = COALESCE(${columns.recurringArchiveEnabled}, ${columns.recurringEnabled}), " +
                    "${columns.recurringArchiveEnabled} = NULL " +
                    "WHERE ${columns.recurringLedgerId} = ? AND ${columns.recurringArchiveEnabled} IS NOT NULL",
                arrayOf(ledgerId)
            )
            db.setTransactionSuccessful()
            true
        } finally {
            db.endTransaction()
        }
    }

    private fun activeLedgerIds(db: SQLiteDatabase): Set<Long> = db.query(
        columns.ledgersTable,
        arrayOf(columns.ledgerId),
        "${columns.ledgerArchivedAt} IS NULL",
        null,
        null,
        null,
        null
    ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getLong(0)) } }

    private fun nextSortOrder(db: SQLiteDatabase): Int = db.rawQuery(
        "SELECT COALESCE(MAX(${columns.ledgerSortOrder}), -1) + 1 FROM ${columns.ledgersTable}",
        null
    ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun createLedgerInAssetGroup(name: String, sharedSourceLedgerId: Long?, iconName: String): Long? {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) return null
        val resolvedRoot = sharedSourceLedgerId?.let { sourceId ->
            if (getLedgers().none { it.id == sourceId }) return null
            poolRoot(sourceId)
        }
        val db = writableDatabase()
        db.beginTransaction()
        return try {
            val id = db.insertOrThrow(columns.ledgersTable, null, ContentValues().apply {
                put(columns.ledgerName, trimmedName)
                put(columns.ledgerSubtitle, "${trimmedName}账本")
                put(columns.ledgerSortOrder, nextSortOrder(db))
                put(columns.ledgerIcon, iconName)
            })
            if (resolvedRoot != null && resolvedRoot != id) {
                db.insertOrThrow(columns.sharedLedgersTable, null, ContentValues().apply {
                    put(columns.sharedLedgerId, id)
                    put(columns.sharedSourceLedgerId, resolvedRoot)
                })
            }
            db.setTransactionSuccessful()
            id
        } catch (_: Exception) {
            null
        } finally {
            db.endTransaction()
        }
    }

    fun validateMerge(sourceLedgerId: Long, targetLedgerId: Long): DatabaseHelper.LedgerMergeFailure {
        if (sourceLedgerId == targetLedgerId) return DatabaseHelper.LedgerMergeFailure.SAME_LEDGER
        val ids = getLedgers().map { it.id }.toSet()
        if (sourceLedgerId !in ids || targetLedgerId !in ids) return DatabaseHelper.LedgerMergeFailure.MISSING_LEDGER
        return DatabaseHelper.LedgerMergeFailure.NONE
    }

    fun mergeLedgerInto(sourceLedgerId: Long, targetLedgerId: Long): Boolean =
        mergeLedgersInto(setOf(sourceLedgerId), targetLedgerId)

    /** All sources merge in one transaction; no partial batch can be committed. */
    fun mergeLedgersInto(sourceLedgerIds: Set<Long>, targetLedgerId: Long): Boolean {
        val sources = sourceLedgerIds.toSet()
        if (sources.isEmpty() || targetLedgerId in sources) return false
        val db = writableDatabase()
        db.beginTransaction()
        return try {
            if (sources.any { validateMerge(it, targetLedgerId) != DatabaseHelper.LedgerMergeFailure.NONE }) return false
            sources.forEach { sourceLedgerId ->
                db.update(
                    columns.recordsTable,
                    ContentValues().apply { put(columns.recordLedgerId, targetLedgerId) },
                    "${columns.recordLedgerId} = ?",
                    arrayOf(sourceLedgerId.toString())
                )
                moveRecurringTasksSafely(db, sourceLedgerId, targetLedgerId)
                db.delete(columns.sharedLedgersTable, "${columns.sharedLedgerId} = ?", arrayOf(sourceLedgerId.toString()))
                db.delete(
                    columns.sharedLedgersTable,
                    "${columns.sharedSourceLedgerId} = ?",
                    arrayOf(sourceLedgerId.toString())
                )
                // Sessions of the removed source become pending attribution without moving
                // them to the target or expanding their ledger authorization.
                db.update(
                    "ai_chat_sessions",
                    ContentValues().apply { putNull("ledger_id") },
                    "ledger_id = ?",
                    arrayOf(sourceLedgerId.toString())
                )
                db.delete("ledger_asset_policy", "ledger_id = ?", arrayOf(sourceLedgerId.toString()))
                db.delete("ledger_asset_allow", "ledger_id = ?", arrayOf(sourceLedgerId.toString()))
                db.delete("asset_ledger_allow", "ledger_id = ?", arrayOf(sourceLedgerId.toString()))
                db.delete("ledger_asset_override", "ledger_id = ?", arrayOf(sourceLedgerId.toString()))
                db.delete(columns.ledgersTable, "${columns.ledgerId} = ?", arrayOf(sourceLedgerId.toString()))
            }
            db.setTransactionSuccessful()
            true
        } catch (_: Exception) {
            false
        } finally {
            db.endTransaction()
        }
    }

    private fun moveRecurringTasksSafely(db: SQLiteDatabase, sourceLedgerId: Long, targetLedgerId: Long) {
        val incompatible = db.rawQuery(
            "SELECT ${columns.recurringId}, ${columns.recurringAssetId} FROM ${columns.recurringTable} " +
                "WHERE ${columns.recurringLedgerId} = ? AND ${columns.recurringType} != 2 " +
                "AND ${columns.recurringAssetId} IS NOT NULL",
            arrayOf(sourceLedgerId.toString())
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val taskId = cursor.getLong(0)
                    val assetId = cursor.getLong(1)
                    if (!isAssetAvailable(db, targetLedgerId, assetId)) add(taskId)
                }
            }
        }
        db.update(
            columns.recurringTable,
            ContentValues().apply {
                put(columns.recurringLedgerId, targetLedgerId)
            },
            "${columns.recurringLedgerId} = ?",
            arrayOf(sourceLedgerId.toString())
        )
        incompatible.forEach { taskId ->
            db.update(
                columns.recurringTable,
                ContentValues().apply { put("enabled", 0) },
                "${columns.recurringId} = ?",
                arrayOf(taskId.toString())
            )
        }
    }

    private fun poolRoot(ledgerId: Long): Long {
        val visited = mutableSetOf<Long>()
        var root = ledgerId
        while (visited.add(root)) root = getSharedSourceLedgerId(root) ?: break
        return root
    }

    private fun copyAsset(db: SQLiteDatabase, assetId: Long, targetLedgerId: Long): Long {
        db.beginTransaction()
        return try {
            if (activeLedgerIds(db).none { it == targetLedgerId }) return -1L
            val values = db.query(
                columns.assetsTable,
                null,
                "${columns.assetId} = ?",
                arrayOf(assetId.toString()),
                null,
                null,
                null
            ).use { cursor ->
                if (!cursor.moveToFirst()) return -1L
                ContentValues().apply {
                    put(columns.assetLedgerId, getDefaultLedgerId())
                    put(columns.assetName, cursor.getString(cursor.getColumnIndexOrThrow(columns.assetName)))
                    put(columns.assetAmount, cursor.getLong(cursor.getColumnIndexOrThrow(columns.assetAmount)))
                    put(columns.assetType, cursor.getInt(cursor.getColumnIndexOrThrow(columns.assetType)))
                    put(columns.assetCategoryLabel, cursor.getString(cursor.getColumnIndexOrThrow(columns.assetCategoryLabel)))
                    put(columns.assetCategoryIcon, cursor.getString(cursor.getColumnIndexOrThrow(columns.assetCategoryIcon)))
                    put(columns.assetArchived, 0)
                    put(columns.assetPinned, 0)
                    put(columns.assetIncludeInTotal, cursor.getInt(cursor.getColumnIndexOrThrow(columns.assetIncludeInTotal)))
                }
            }
            val id = db.insertOrThrow(columns.assetsTable, null, values)
            AssetHistoryRepository.insertBalanceEvent(db, id, com.example.cardtally.model.AssetBalanceEvent.INITIAL,
                0, values.getAsLong(columns.assetAmount))
            db.setTransactionSuccessful()
            id
        } finally {
            db.endTransaction()
        }
    }

    private fun assetExists(db: SQLiteDatabase, ledgerId: Long, assetId: Long) = db.query(
        columns.assetsTable,
        arrayOf(columns.assetId),
        "${columns.assetLedgerId} = ? AND ${columns.assetId} = ?",
        arrayOf(ledgerId.toString(), assetId.toString()),
        null,
        null,
        null
    ).use { it.moveToFirst() }

    private fun deleteSharedLedgers(db: SQLiteDatabase, ledgerIds: Set<Long>) {
        if (ledgerIds.isEmpty()) return
        db.delete(
            columns.sharedLedgersTable,
            "${columns.sharedLedgerId} IN (${ledgerIds.joinToString { "?" }})",
            ledgerIds.map(Long::toString).toTypedArray()
        )
    }

    private fun repointSharedReferences(db: SQLiteDatabase, members: List<Long>, removedSourceId: Long, keptLedgerId: Long) {
        val survivingIds = getLedgers().map { it.id }.toSet()
        val survivors = members.filter { it != removedSourceId && it in survivingIds }
        if (survivors.isEmpty()) return
        val oldRoot = db.rawQuery(
            "SELECT ${columns.sharedSourceLedgerId} FROM ${columns.sharedLedgersTable} " +
                "WHERE ${columns.sharedLedgerId} = ?",
            arrayOf(keptLedgerId.toString())
        ).use { if (it.moveToFirst()) it.getLong(0) else null }
        val newRoot = if (oldRoot == removedSourceId || oldRoot == null || oldRoot !in survivingIds) keptLedgerId else oldRoot
        deleteSharedLedgers(db, members.toSet())
        survivors.filter { it != newRoot }.forEach { survivor ->
            db.insertOrThrow(columns.sharedLedgersTable, null, ContentValues().apply {
                put(columns.sharedLedgerId, survivor)
                put(columns.sharedSourceLedgerId, newRoot)
            })
        }
    }

    private fun ledgerValues(iconName: String?, name: String?) = ContentValues().apply {
        iconName?.let { put(columns.ledgerIcon, it) }
        name?.let {
            put(columns.ledgerName, it)
            put(columns.ledgerSubtitle, "${it}账本")
        }
    }
}
