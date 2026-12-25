package com.example.cardtally.util

import android.content.Context
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.example.cardtally.R
import com.example.cardtally.database.DatabaseHelper

/** Keeps the archive list and account detail on the same guarded write paths. */
internal object ArchivedAssetActions {
    fun restore(context: Context, database: DatabaseHelper, assetId: Long, onSuccess: () -> Unit) {
        val restored = database.unarchiveAsset(assetId)
        val message = if (restored) R.string.toast_asset_unarchived else R.string.toast_asset_unarchive_failed
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        if (restored) onSuccess()
    }

    fun confirmDelete(
        context: Context,
        database: DatabaseHelper,
        assetId: Long,
        assetName: String,
        onSuccess: () -> Unit
    ): AlertDialog = AppDialogs.alertBuilder(context, dangerous = true)
        .setTitle(R.string.asset_dialog_delete_title)
        .setMessage(context.getString(R.string.asset_dialog_delete_archived_message, assetName))
        .setNegativeButton(R.string.dialog_cancel, null)
        .setPositiveButton(R.string.asset_dialog_delete_confirm) { _, _ ->
            try {
                if (database.deleteArchivedAsset(assetId)) {
                    Toast.makeText(context, R.string.toast_asset_deleted, Toast.LENGTH_SHORT).show()
                    onSuccess()
                } else {
                    Toast.makeText(context, R.string.toast_asset_delete_failed, Toast.LENGTH_SHORT).show()
                }
            } catch (error: DatabaseHelper.AssetOperationException) {
                val message = when (error.error) {
                    DatabaseHelper.AssetOperationError.IN_USE_BY_RECORDS -> R.string.error_archived_asset_in_use
                    DatabaseHelper.AssetOperationError.NOT_ARCHIVED -> R.string.error_asset_not_archived
                }
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
        .show()
}
