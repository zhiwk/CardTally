package com.example.cardtally.util

import android.content.Context
import com.example.cardtally.R

internal fun Context.backupPreviewText(result: BackupArchiveManager.MergeResult): String =
    getString(R.string.backup_merge_estimate,
        result.ledgers, result.categories, result.assets, result.records, result.recurring,
        result.sessions, result.messages, result.skipped, result.different) + "\n" +
        getString(R.string.settings_backup_balance_events, result.balanceEvents) +
        overwriteNotice(result.balanceConflicts)

internal fun Context.cloudRestoreText(result: BackupArchiveManager.MergeResult): String =
    getString(R.string.cloud_merge_confirmation) + overwriteNotice(result.balanceConflicts)

private fun Context.overwriteNotice(count: Int): String =
    if (count > 0) "\n" + resources.getQuantityString(R.plurals.backup_overwrite_notice, count, count)
    else ""
