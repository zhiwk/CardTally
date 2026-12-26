package com.example.cardtally

import android.content.Context
import androidx.appcompat.app.AlertDialog
import android.widget.Toast
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.util.AppDialogs

/** Presents the current global reference guard before an archived asset deletion. */
internal object AssetDeletionImpactDialog {
    fun show(
        context: Context,
        database: DatabaseHelper,
        assetId: Long,
        assetName: String,
        onDeleted: () -> Unit
    ): AlertDialog {
        val summary = database.getAssetReferenceSummary(assetId)
        val defaultLedgerCount =
            (summary.defaultExpenseLedgerIds + summary.defaultIncomeLedgerIds).size
        val impactLedgerIds = summary.historicalLedgerIds +
            summary.defaultExpenseLedgerIds + summary.defaultIncomeLedgerIds
        val relatedLedgerNames = database.getLedgersIncludingArchived()
            .filter { it.id in impactLedgerIds }
            .map { it.name }
        val details = buildString {
            append(context.getString(
                R.string.asset_delete_impact_counts,
                summary.billReferenceCount,
                summary.validUndoReferenceCount,
                summary.recurringReferenceCount,
                defaultLedgerCount
            ))
            if (relatedLedgerNames.isNotEmpty()) {
                append("\n")
                append(context.getString(R.string.asset_delete_impact_ledgers, relatedLedgerNames.joinToString("、")))
            }
            summary.deletionBlockReason?.let { reason ->
                append("\n\n")
                append(context.getString(reason.messageResource()))
            }
        }
        val builder = AppDialogs.alertBuilder(context, dangerous = summary.canDelete && summary.archived)
            .setTitle(context.getString(R.string.asset_dialog_delete_title) + " · " + assetName)
            .setMessage(details)
            .setNegativeButton(R.string.dialog_cancel, null)
        if (summary.canDelete && summary.archived) {
            builder.setPositiveButton(R.string.asset_delete_confirm) { _, _ ->
                try {
                    if (database.deleteArchivedAsset(assetId)) {
                        Toast.makeText(context, R.string.toast_asset_deleted, Toast.LENGTH_SHORT).show()
                        onDeleted()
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
        } else {
            builder.setPositiveButton(android.R.string.ok, null)
        }
        return builder.show()
    }

    private fun DatabaseHelper.AssetDeletionBlockReason.messageResource(): Int = when (this) {
        DatabaseHelper.AssetDeletionBlockReason.MISSING -> R.string.asset_delete_block_missing
        DatabaseHelper.AssetDeletionBlockReason.NOT_ARCHIVED -> R.string.asset_delete_block_not_archived
        DatabaseHelper.AssetDeletionBlockReason.REFERENCED_BY_BILLS -> R.string.asset_delete_block_bills
        DatabaseHelper.AssetDeletionBlockReason.REFERENCED_BY_UNDO -> R.string.asset_delete_block_undo
        DatabaseHelper.AssetDeletionBlockReason.REFERENCED_BY_RECURRING -> R.string.asset_delete_block_recurring
        DatabaseHelper.AssetDeletionBlockReason.USED_AS_DEFAULT -> R.string.asset_delete_block_default
    }
}
