package com.example.cardtally.util

import com.example.cardtally.model.Record
import java.security.MessageDigest

/** Canonical raw-row identity used to reject deleted, edited or ID-reused receipt targets. */
object AiRecordAnchor {
    fun of(record: Record): String {
        val amount = Money.toMinor(record.amount)?.toString() ?: "raw:${record.amount}"
        val fee = Money.toMinor(record.fee)?.toString() ?: "raw:${record.fee}"
        val payload = listOf(
            record.id.toString(),
            (record.ledgerId ?: 0L).toString(),
            record.date,
            amount,
            record.type.toString(),
            record.categoryId?.toString().orEmpty(),
            record.category.orEmpty(),
            record.categoryNameSnapshot.orEmpty(),
            record.categoryPathSnapshot.orEmpty(),
            record.description.orEmpty(),
            fee,
            record.assetId?.toString().orEmpty(),
            record.assetSource.orEmpty(),
            record.destinationAssetId?.toString().orEmpty(),
            record.destinationAssetSource.orEmpty(),
            record.photoUri.orEmpty(),
            record.photoUris.joinToString("\u001f"),
            record.sortOrder.toString()
        ).joinToString("\u001e")
        return MessageDigest.getInstance("SHA-256")
            .digest(payload.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
