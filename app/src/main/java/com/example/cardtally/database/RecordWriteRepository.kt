package com.example.cardtally.database

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import com.example.cardtally.model.Record
import java.util.UUID

/** Transaction coordinator for record insert/update/delete/undo operations. */
internal class RecordWriteRepository(
    private val writableDatabase: () -> SQLiteDatabase,
    private val currentLedgerId: () -> Long,
    private val validateRecord: (SQLiteDatabase, Record, Set<Long>) -> Unit,
    private val findRecord: (SQLiteDatabase, Long) -> Record?,
    private val findRecordForDeletion: (SQLiteDatabase, Long) -> Record?,
    private val recordFromCursor: (android.database.Cursor) -> Record,
    private val recordValues: (Record) -> ContentValues,
    private val undoValues: (Record, DatabaseHelper.RecordDeletionToken, Double) -> ContentValues,
    private val applyAssetEffect: (SQLiteDatabase, Record, Boolean) -> Unit,
    private val adjustAssetBalance: (SQLiteDatabase, Long, String?, Double, Boolean) -> Boolean,
    private val assetAvailability: (SQLiteDatabase, Long) -> AssetAvailability,
    private val deleteRecordPhotos: (SQLiteDatabase, Record, Long) -> Boolean,
    private val columns: Columns
) {
    data class Columns(
        val recordsTable: String,
        val recordId: String,
        val recordLedgerId: String,
        val ledgersTable: String,
        val ledgerPrimaryKey: String,
        val ledgerArchivedAt: String,
        val recordDate: String,
        val recordSortOrder: String,
        val categoryNameSnapshot: String,
        val categoryPathSnapshot: String,
        val undoTable: String,
        val undoToken: String,
        val undoExpiresAt: String,
        val undoBalanceDelta: String
    )

    fun add(record: Record): Long {
        val db = writableDatabase()
        db.beginTransaction()
        return try {
            validateRecord(db, record, emptySet())
            val maxSortOrder = db.rawQuery(
                "SELECT COALESCE(MAX(${columns.recordSortOrder}), 0) FROM ${columns.recordsTable} " +
                    "WHERE ${columns.recordLedgerId} = ? AND ${columns.recordDate} = ?",
                arrayOf(currentLedgerId().toString(), record.date)
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
            val id = db.insertOrThrow(
                columns.recordsTable,
                null,
                recordValues(record).apply { put(columns.recordSortOrder, maxSortOrder + 1) }
            )
            applyAssetEffect(db, record, false)
            db.setTransactionSuccessful()
            id
        } catch (_: IllegalArgumentException) {
            -1L
        } finally {
            db.endTransaction()
        }
    }

    fun update(record: Record): Int {
        val db = writableDatabase()
        db.beginTransaction()
        return try {
            val oldRecord = findRecord(db, record.id) ?: return 0
            val preserved = if (record.type == oldRecord.type && record.type != 2 &&
                record.assetId == oldRecord.assetId
            ) listOfNotNull(oldRecord.assetId).toSet() else emptySet()
            validateRecord(db, record, preserved)
            applyAssetEffect(db, oldRecord, true)
            val rowsAffected = db.update(
                columns.recordsTable,
                recordValues(record),
                "${columns.recordId} = ? AND ${columns.recordLedgerId} = ?",
                arrayOf(record.id.toString(), currentLedgerId().toString())
            )
            if (rowsAffected != 1) return 0
            applyAssetEffect(db, record, false)
            db.setTransactionSuccessful()
            rowsAffected
        } catch (_: RecordAssetBalanceRepository.AssetUnavailableException) {
            // Reversing an old effect can fail even if all assets in the proposed record are active.
            0
        } catch (_: IllegalArgumentException) {
            0
        } catch (_: SQLiteException) {
            0
        } finally {
            db.endTransaction()
        }
    }

    fun delete(
        id: Long,
        deletedAtEpochMs: Long,
        undoWindowMs: Long,
        expectedLedgerId: Long? = null
    ): DatabaseHelper.RecordDeletionResult {
        val db = writableDatabase()
        var cleanupExpiredUndoAfterCommit = false
        db.beginTransaction()
        try {
            val record = findRecordForDeletion(db, id)
                ?: run {
                    db.setTransactionSuccessful()
                    return DatabaseHelper.RecordDeletionResult.NotFound
                }
            if (expectedLedgerId != null && record.ledgerId != expectedLedgerId) {
                db.setTransactionSuccessful()
                return DatabaseHelper.RecordDeletionResult.NotFound
            }
            if (!isLedgerActive(db, record.ledgerId)) {
                return DatabaseHelper.RecordDeletionResult.Blocked(
                    DatabaseHelper.RecordDeletionBlockReason.ARCHIVED_LEDGER
                )
            }
            RecordDeletionRules.blockReason(record) { assetId -> assetAvailability(db, assetId) }
                ?.let { reason ->
                    return DatabaseHelper.RecordDeletionResult.Blocked(reason)
                }
            if (record.type == 2) {
                applyAssetEffect(db, record, true)
                check(
                    db.delete(
                        columns.recordsTable,
                        "${columns.recordId} = ? AND ${columns.recordLedgerId} = ?",
                        arrayOf(id.toString(), requireNotNull(record.ledgerId).toString())
                    ) == 1
                )
                queueImmediatePhotoCleanup(db, record, deletedAtEpochMs)
                db.setTransactionSuccessful()
                cleanupExpiredUndoAfterCommit = true
                return DatabaseHelper.RecordDeletionResult.Deleted
            }

            val requestedBalanceDelta = if (record.type == 1) -record.amount else record.amount
            val assetId = record.assetId
            val appliedBalanceDelta = if (assetId == null) {
                0.0
            } else if (adjustAssetBalance(db, assetId, record.assetSource, requestedBalanceDelta, true)) {
                requestedBalanceDelta
            } else {
                return DatabaseHelper.RecordDeletionResult.Failed
            }
            val token = DatabaseHelper.RecordDeletionToken(
                value = UUID.randomUUID().toString(),
                expiresAtEpochMs = deletedAtEpochMs + undoWindowMs
            )
            check(db.insertOrThrow(columns.undoTable, null, undoValues(record, token, appliedBalanceDelta)) != -1L)
            check(
                db.delete(
                    columns.recordsTable,
                    "${columns.recordId} = ? AND ${columns.recordLedgerId} = ?",
                    arrayOf(id.toString(), requireNotNull(record.ledgerId).toString())
                ) == 1
            )
            db.setTransactionSuccessful()
            cleanupExpiredUndoAfterCommit = true
            return DatabaseHelper.RecordDeletionResult.Undoable(token)
        } catch (_: RecordAssetBalanceRepository.AssetUnavailableException) {
            return DatabaseHelper.RecordDeletionResult.Failed
        } catch (_: IllegalArgumentException) {
            return DatabaseHelper.RecordDeletionResult.Failed
        } catch (_: IllegalStateException) {
            return DatabaseHelper.RecordDeletionResult.Failed
        } catch (_: SQLiteException) {
            return DatabaseHelper.RecordDeletionResult.Failed
        } finally {
            db.endTransaction()
            if (cleanupExpiredUndoAfterCommit && !db.inTransaction()) {
                runCatching { cleanupExpiredUndoAttachments(db, deletedAtEpochMs) }
            }
        }
    }

    fun undoDeletion(token: DatabaseHelper.RecordDeletionToken, nowEpochMs: Long): Boolean {
        val db = writableDatabase()
        var cleanupExpiredUndoAfterCommit = false
        db.beginTransaction()
        try {
            val undoEntry = db.rawQuery(
                "SELECT * FROM ${columns.undoTable} WHERE ${columns.undoToken} = ?",
                arrayOf(token.value)
            ).use { cursor ->
                if (!cursor.moveToFirst()) null else UndoEntry(
                    record = recordFromCursor(cursor),
                    expiresAtEpochMs = cursor.getLong(cursor.getColumnIndexOrThrow(columns.undoExpiresAt)),
                    balanceDelta = com.example.cardtally.util.Money.toMajorDouble(
                        cursor.getLong(cursor.getColumnIndexOrThrow(columns.undoBalanceDelta))
                    )
                )
            }
            if (undoEntry == null) {
                db.setTransactionSuccessful()
                return false
            }
            if (!isLedgerActive(db, undoEntry.record.ledgerId)) return false
            if (nowEpochMs >= undoEntry.expiresAtEpochMs) {
                cleanupExpiredUndoAfterCommit = true
                return false
            }

            val record = undoEntry.record
            val values = recordValues(record).apply {
                put(columns.recordLedgerId, requireNotNull(record.ledgerId))
                put(columns.recordId, record.id)
                put(columns.recordSortOrder, record.sortOrder)
                putNullable(columns.categoryNameSnapshot, record.categoryNameSnapshot)
                putNullable(columns.categoryPathSnapshot, record.categoryPathSnapshot)
            }
            db.insertOrThrow(columns.recordsTable, null, values)
            if (record.assetId != null && undoEntry.balanceDelta != 0.0) {
                check(adjustAssetBalance(db, record.assetId!!, record.assetSource, -undoEntry.balanceDelta, false))
            }
            check(db.delete(columns.undoTable, "${columns.undoToken} = ?", arrayOf(token.value)) == 1)
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
            if (cleanupExpiredUndoAfterCommit && !db.inTransaction()) {
                runCatching { cleanupExpiredUndoAttachments(db, nowEpochMs) }
            }
        }
    }

    /**
     * Expired undo rows are durable attachment-cleanup work. Keeping them until a committed
     * cleanup pass makes process death and nested transaction rollback safe.
     */
    fun cleanupExpiredUndoAttachments(db: SQLiteDatabase, nowEpochMs: Long) {
        if (db.isReadOnly || db.inTransaction()) return

        db.beginTransaction()
        try {
            val expiredEntries = mutableListOf<Pair<String, Record>>()
            db.rawQuery(
                "SELECT undo.* FROM ${columns.undoTable} AS undo " +
                    "WHERE undo.${columns.undoExpiresAt} <= ? AND undo.${columns.recordLedgerId} IN " +
                    "(SELECT ${columns.ledgerPrimaryKey} FROM ${columns.ledgersTable} " +
                    "WHERE ${columns.ledgerArchivedAt} IS NULL)",
                arrayOf(nowEpochMs.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    expiredEntries += cursor.getString(cursor.getColumnIndexOrThrow(columns.undoToken)) to
                        recordFromCursor(cursor)
                }
            }
            val completedTokens = expiredEntries.mapNotNull { (token, record) ->
                token.takeIf { deleteRecordPhotos(db, record, nowEpochMs) }
            }
            completedTokens.forEach { token ->
                db.delete(
                    columns.undoTable,
                    "${columns.undoToken} = ? AND ${columns.undoExpiresAt} <= ? AND " +
                        "${columns.recordLedgerId} IN (SELECT ${columns.ledgerPrimaryKey} " +
                        "FROM ${columns.ledgersTable} WHERE ${columns.ledgerArchivedAt} IS NULL)",
                    arrayOf(token, nowEpochMs.toString())
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun queueImmediatePhotoCleanup(db: SQLiteDatabase, record: Record, nowEpochMs: Long) {
        if (record.photoUri.isNullOrBlank() && record.photoUris.isEmpty()) return
        val token = DatabaseHelper.RecordDeletionToken(UUID.randomUUID().toString(), nowEpochMs)
        check(db.insertOrThrow(columns.undoTable, null, undoValues(record, token, 0.0)) != -1L)
    }

    private data class UndoEntry(
        val record: Record,
        val expiresAtEpochMs: Long,
        val balanceDelta: Double
    )

    private fun isLedgerActive(db: SQLiteDatabase, ledgerId: Long?): Boolean {
        if (ledgerId == null || ledgerId <= 0L) return false
        return db.rawQuery(
            "SELECT 1 FROM ${columns.ledgersTable} WHERE ${columns.ledgerPrimaryKey} = ? " +
                "AND ${columns.ledgerArchivedAt} IS NULL LIMIT 1",
            arrayOf(ledgerId.toString())
        ).use { it.moveToFirst() }
    }

    private fun ContentValues.putNullable(column: String, value: String?) {
        if (value == null) putNull(column) else put(column, value)
    }
}
