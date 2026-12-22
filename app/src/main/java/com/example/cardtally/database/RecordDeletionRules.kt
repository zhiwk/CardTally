package com.example.cardtally.database

import com.example.cardtally.model.Record

internal enum class AssetAvailability {
    ACTIVE,
    ARCHIVED,
    UNAVAILABLE
}

/** Shared deletion guard: a record linked to an archived or unavailable account cannot be safely reversed. */
internal object RecordDeletionRules {
    fun blockReason(
        record: Record,
        availability: (Long) -> AssetAvailability
    ): DatabaseHelper.RecordDeletionBlockReason? {
        val requiredAssetIds = when (record.type) {
            2 -> listOf(
                record.assetId ?: return DatabaseHelper.RecordDeletionBlockReason.UNAVAILABLE_ASSET,
                record.destinationAssetId ?: return DatabaseHelper.RecordDeletionBlockReason.UNAVAILABLE_ASSET
            )
            else -> listOfNotNull(record.assetId)
        }
        val states = requiredAssetIds.map(availability)
        return when {
            states.any { it == AssetAvailability.UNAVAILABLE } ->
                DatabaseHelper.RecordDeletionBlockReason.UNAVAILABLE_ASSET
            states.any { it == AssetAvailability.ARCHIVED } ->
                DatabaseHelper.RecordDeletionBlockReason.ARCHIVED_ASSET
            else -> null
        }
    }
}
