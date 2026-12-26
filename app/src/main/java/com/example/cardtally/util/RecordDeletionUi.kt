package com.example.cardtally.util

import android.content.Context
import com.example.cardtally.R
import com.example.cardtally.database.DatabaseHelper

internal val DatabaseHelper.RecordDeletionResult.isSuccessfulDeletion: Boolean
    get() = this is DatabaseHelper.RecordDeletionResult.Undoable ||
        this is DatabaseHelper.RecordDeletionResult.Deleted

internal fun Context.recordDeletionBlockedMessage(reason: DatabaseHelper.RecordDeletionBlockReason): String =
    when (reason) {
        DatabaseHelper.RecordDeletionBlockReason.ARCHIVED_LEDGER ->
            getString(R.string.record_delete_archived_ledger)
        DatabaseHelper.RecordDeletionBlockReason.ARCHIVED_ASSET ->
            getString(R.string.record_delete_archived_asset)
        DatabaseHelper.RecordDeletionBlockReason.UNAVAILABLE_ASSET ->
            getString(R.string.record_delete_asset_unavailable)
    }

internal fun Context.recordDeletionFailureMessage(result: DatabaseHelper.RecordDeletionResult): String =
    when (result) {
        is DatabaseHelper.RecordDeletionResult.Undoable,
        is DatabaseHelper.RecordDeletionResult.Deleted ->
            error("Successful deletion has no failure message")
        is DatabaseHelper.RecordDeletionResult.Blocked ->
            recordDeletionBlockedMessage(result.reason)
        DatabaseHelper.RecordDeletionResult.NotFound,
        DatabaseHelper.RecordDeletionResult.Failed ->
            getString(R.string.record_detail_delete_failed)
    }

internal fun DatabaseHelper.deleteRecordSafely(recordId: Long): DatabaseHelper.RecordDeletionResult =
    try {
        deleteRecord(recordId)
    } catch (_: Exception) {
        DatabaseHelper.RecordDeletionResult.Failed
    }
