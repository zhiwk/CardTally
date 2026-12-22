package com.example.cardtally.util

import com.example.cardtally.model.Record

/** Actual effect of a bill on the asset whose history is being viewed. */
sealed class AssetFlowChange {
    data class Expense(val principalMinor: Long) : AssetFlowChange()
    data class Income(val principalMinor: Long) : AssetFlowChange()
    data class TransferOut(val principalMinor: Long, val feeMinor: Long) : AssetFlowChange() {
        val totalDebitMinor: Long
            get() = try {
                Math.addExact(principalMinor, feeMinor)
            } catch (_: ArithmeticException) {
                if (principalMinor >= 0 && feeMinor >= 0) Long.MAX_VALUE else Long.MIN_VALUE
            }
    }
    data class TransferIn(val principalMinor: Long, val feeMinor: Long) : AssetFlowChange()
    data class Unknown(
        val principalMinor: Long,
        val feeMinor: Long = 0L
    ) : AssetFlowChange()
}

object AssetFlowDisplay {
    /** Resolves direction from stable IDs only; legacy name-only matches stay neutral. */
    fun resolve(record: Record, currentAssetId: Long?): AssetFlowChange {
        val principalMinor = Money.toMinor(record.amount)?.coerceAtLeast(0L) ?: 0L
        val feeMinor = if (record.type == 2) {
            Money.toMinor(record.fee)?.coerceAtLeast(0L) ?: 0L
        } else {
            0L
        }
        val currentId = currentAssetId?.takeIf { it > 0L }
        return when (record.type) {
            2 -> {
                if (currentId == null) {
                    AssetFlowChange.Unknown(principalMinor, feeMinor)
                } else {
                    val fromMatches = record.assetId == currentId
                    val toMatches = record.destinationAssetId == currentId
                    when {
                        fromMatches && !toMatches -> AssetFlowChange.TransferOut(principalMinor, feeMinor)
                        toMatches && !fromMatches -> AssetFlowChange.TransferIn(principalMinor, feeMinor)
                        else -> AssetFlowChange.Unknown(principalMinor, feeMinor)
                    }
                }
            }
            0 -> if (currentId != null && record.assetId != currentId) {
                AssetFlowChange.Unknown(principalMinor)
            } else {
                AssetFlowChange.Expense(principalMinor)
            }
            1 -> if (currentId != null && record.assetId != currentId) {
                AssetFlowChange.Unknown(principalMinor)
            } else {
                AssetFlowChange.Income(principalMinor)
            }
            else -> AssetFlowChange.Unknown(principalMinor)
        }
    }
}
