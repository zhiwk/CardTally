package com.example.cardtally.database

import android.content.ContentValues
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import com.example.cardtally.database.DatabaseHelper.AssetEditResult
import com.example.cardtally.model.Asset
import com.example.cardtally.model.AssetBalanceEvent
import com.example.cardtally.util.Money

/** Metadata and lifecycle writes for assets; record-balance transactions remain in DatabaseHelper. */
internal class AssetWriteRepository(
    private val writableDatabase: () -> SQLiteDatabase,
    private val globalAssetLedgerId: () -> Long,
    private val activeAssetScope: () -> String,
    private val isAssetNameReferenced: (SQLiteDatabase, String) -> Boolean,
    private val isArchivedAssetReferenced: (SQLiteDatabase, Long, String) -> Boolean,
    private val clearAvailabilityLinks: (SQLiteDatabase, Long) -> Unit,
    private val throwError: (DatabaseHelper.AssetOperationError) -> Nothing,
    private val columns: Columns
) {
    data class Columns(
        val table: String,
        val id: String,
        val ledgerId: String,
        val name: String,
        val amount: String,
        val type: String,
        val categoryLabel: String,
        val categoryIcon: String,
        val archived: String,
        val archivedAt: String,
        val pinned: String,
        val includeInTotal: String,
        val sortOrder: String
    )

    fun add(asset: Asset): Long {
        val db = writableDatabase()
        val amount = requireNotNull(Money.toMinor(asset.amount))
        db.beginTransaction()
        return try {
            val id = db.insertOrThrow(columns.table, null, assetValues(asset, amount).apply {
                put(columns.ledgerId, globalAssetLedgerId())
                put(columns.sortOrder, nextSortOrder(db))
            })
            AssetHistoryRepository.insertBalanceEvent(db, id, AssetBalanceEvent.INITIAL, 0, amount)
            db.setTransactionSuccessful()
            id
        } catch (_: SQLException) {
            -1L
        } finally {
            db.endTransaction()
        }
    }

    fun archive(id: Long) {
        val db = writableDatabase()
        db.beginTransaction()
        try {
            val archived = db.update(
                columns.table,
                ContentValues().apply {
                    put(columns.archived, 1)
                    put(columns.archivedAt, System.currentTimeMillis())
                    put(columns.pinned, 0)
                },
                "${activeAssetScope()} AND ${columns.id} = ? AND ${columns.archived} = 0",
                arrayOf(id.toString())
            ) == 1
            if (archived) clearAvailabilityLinks(db, id)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun unarchive(id: Long): Boolean {
        val db = writableDatabase()
        db.beginTransaction()
        return try {
            val restored = db.update(
                columns.table,
                ContentValues().apply {
                    put(columns.archived, 0)
                    put(columns.archivedAt, 0L)
                },
                "${activeAssetScope()} AND ${columns.id} = ? AND ${columns.archived} = 1",
                arrayOf(id.toString())
            ) == 1
            if (restored) {
                // A restored asset is treated as new: only each ledger's current future-asset
                // policy decides whether this asset becomes available. Clear any stale per-asset
                // ledger allow/override entries as well as legacy asset-side restrictions.
                clearAvailabilityLinks(db, id)
            }
            db.setTransactionSuccessful()
            restored
        } finally {
            db.endTransaction()
        }
    }

    fun update(asset: Asset): Int = if (update(asset, null) == AssetEditResult.SAVED) 1 else 0

    fun update(asset: Asset, expectedBalanceMinor: Long?): AssetEditResult {
        val db = writableDatabase()
        val amount = requireNotNull(Money.toMinor(asset.amount))
        val selection = "${activeAssetScope()} AND ${columns.id} = ?" +
            if (expectedBalanceMinor != null) " AND ${columns.archived} = 0" else ""
        val args = arrayOf(asset.id.toString())
        db.beginTransaction()
        return try {
            // Read the persisted balance here: editors may already have mutated their Asset instance.
            val before = db.query(columns.table, arrayOf(columns.amount), selection, args, null, null, null).use {
                if (!it.moveToFirst()) return if (expectedBalanceMinor != null) AssetEditResult.CONFLICT else AssetEditResult.FAILED
                it.getLong(0)
            }
            if (expectedBalanceMinor != null && before != expectedBalanceMinor) return AssetEditResult.CONFLICT
            Math.subtractExact(amount, before)
            val values = assetValues(asset, amount)
            if (expectedBalanceMinor != null) {
                values.remove(columns.archived)
                values.remove(columns.pinned)
                if (before == amount) values.remove(columns.amount)
            }
            if (db.update(columns.table, values, selection, args) != 1) return AssetEditResult.FAILED
            if (before != amount) {
                AssetHistoryRepository.insertBalanceEvent(db, asset.id, AssetBalanceEvent.ADJUSTMENT, before, amount)
            }
            db.setTransactionSuccessful()
            AssetEditResult.SAVED
        } catch (_: SQLException) {
            AssetEditResult.FAILED
        } catch (_: ArithmeticException) {
            AssetEditResult.FAILED
        } finally {
            db.endTransaction()
        }
    }

    /** Changes only the current balance and its audit event in the same transaction. */
    fun adjustBalance(id: Long, newAmountMinor: Long): Boolean {
        val db = writableDatabase()
        db.beginTransaction()
        return try {
            val before = db.query(
                columns.table,
                arrayOf(columns.amount),
                "${activeAssetScope()} AND ${columns.id} = ? AND ${columns.archived} = 0",
                arrayOf(id.toString()),
                null, null, null
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else return false }
            val changed = db.update(
                columns.table,
                ContentValues().apply { put(columns.amount, newAmountMinor) },
                "${activeAssetScope()} AND ${columns.id} = ? AND ${columns.archived} = 0",
                arrayOf(id.toString())
            )
            if (changed != 1) return false
            if (before != newAmountMinor) {
                AssetHistoryRepository.insertBalanceEvent(
                    db, id, AssetBalanceEvent.ADJUSTMENT, before, newAmountMinor
                )
            }
            db.setTransactionSuccessful()
            true
        } catch (_: SQLException) {
            false
        } catch (_: ArithmeticException) {
            false
        } finally {
            db.endTransaction()
        }
    }

    private fun assetValues(asset: Asset, amount: Long) = ContentValues().apply {
        put(columns.name, asset.name)
        put(columns.amount, amount)
        put(columns.type, asset.type)
        put(columns.categoryLabel, asset.categoryLabel)
        put(columns.categoryIcon, asset.categoryIconName)
        put(columns.archived, if (asset.isArchived) 1 else 0)
        put(columns.pinned, if (asset.isPinned) 1 else 0)
        put(columns.includeInTotal, if (asset.includeInTotal) 1 else 0)
    }

    fun setPinned(id: Long, pinned: Boolean): Int {
        val db = writableDatabase()
        return db.update(
            columns.table,
            ContentValues().apply {
                put(columns.pinned, if (pinned) 1 else 0)
                put(columns.sortOrder, nextSortOrder(db))
            },
            "${activeAssetScope()} AND ${columns.id} = ? AND ${columns.archived} = 0",
            arrayOf(id.toString())
        ).also { db.close() }
    }

    fun updateSortOrder(assetIds: List<Long>): Boolean {
        if (assetIds.isEmpty() || assetIds.distinct().size != assetIds.size) return false
        val db = writableDatabase()
        db.beginTransaction()
        return try {
            assetIds.forEachIndexed { order, id ->
                val changed = db.update(
                    columns.table,
                    ContentValues().apply { put(columns.sortOrder, order) },
                    "${activeAssetScope()} AND ${columns.id} = ? AND ${columns.archived} = 0",
                    arrayOf(id.toString())
                )
                if (changed != 1) return false
            }
            db.setTransactionSuccessful()
            true
        } finally {
            db.endTransaction()
            db.close()
        }
    }

    fun deleteArchived(id: Long): Boolean {
        val db = writableDatabase()
        db.beginTransaction()
        try {
            val asset = findAsset(db, id) ?: run {
                db.setTransactionSuccessful()
                return false
            }
            if (!asset.second) throwError(DatabaseHelper.AssetOperationError.NOT_ARCHIVED)
            if (isArchivedAssetReferenced(db, id, asset.first)) {
                throwError(DatabaseHelper.AssetOperationError.IN_USE_BY_RECORDS)
            }
            clearAvailabilityLinks(db, id)
            val deleted = db.delete(
                columns.table,
                "${activeAssetScope()} AND ${columns.id} = ?",
                arrayOf(id.toString())
            ) == 1
            db.setTransactionSuccessful()
            return deleted
        } finally {
            db.endTransaction()
        }
    }

    fun delete(id: Long): Boolean {
        val db = writableDatabase()
        db.beginTransaction()
        try {
            val assetName = findAsset(db, id)?.first ?: run {
                db.setTransactionSuccessful()
                return false
            }
            if (isArchivedAssetReferenced(db, id, assetName) || isAssetNameReferenced(db, assetName)) {
                throwError(DatabaseHelper.AssetOperationError.IN_USE_BY_RECORDS)
            }
            clearAvailabilityLinks(db, id)
            val deleted = db.delete(
                columns.table,
                "${activeAssetScope()} AND ${columns.id} = ?",
                arrayOf(id.toString())
            ) == 1
            db.setTransactionSuccessful()
            return deleted
        } finally {
            db.endTransaction()
        }
    }

    private fun findAsset(db: SQLiteDatabase, id: Long): Pair<String, Boolean>? = db.rawQuery(
        "SELECT ${columns.name}, ${columns.archived} FROM ${columns.table} " +
        "WHERE ${activeAssetScope()} AND ${columns.id} = ?",
        arrayOf(id.toString())
    ).use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) to (cursor.getInt(1) == 1) else null
    }

    private fun nextSortOrder(db: SQLiteDatabase): Int = db.rawQuery(
        "SELECT COALESCE(MAX(${columns.sortOrder}), -1) + 1 FROM ${columns.table} " +
            "WHERE ${activeAssetScope()}",
        null
    ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
}
