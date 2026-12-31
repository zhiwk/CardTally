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

internal fun Context.postCommitRestoreText(result: BackupArchiveManager.MergeResult): String =
    result.postCommitFailures.map { it.stage }.distinct().joinToString("\n") { stage ->
        getString(when (stage) {
            BackupArchiveManager.PostCommitStage.PREFERENCES -> R.string.backup_restore_preferences_partial
            BackupArchiveManager.PostCommitStage.WALLPAPER -> R.string.backup_restore_wallpaper_partial
            BackupArchiveManager.PostCommitStage.PHOTO_CLEANUP -> R.string.backup_restore_photo_cleanup_partial
        })
    }

private fun Context.overwriteNotice(count: Int): String =
    if (count > 0) "\n" + resources.getQuantityString(R.plurals.backup_overwrite_notice, count, count)
    else ""
