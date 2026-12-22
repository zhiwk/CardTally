package com.example.cardtally.util

import com.example.cardtally.model.Record
import org.junit.Assert.assertEquals
import org.junit.Test

class AssetFlowDisplayTest {
    @Test
    fun outgoingTransferDebitsPrincipalAndFee() {
        val record = transfer(sourceId = 1, destinationId = 2, amount = 20.0, fee = 2.0)
        val change = AssetFlowDisplay.resolve(record, currentAssetId = 1L)
        assertEquals(AssetFlowChange.TransferOut(20_00, 2_00), change)
        assertEquals(22_00, (change as AssetFlowChange.TransferOut).totalDebitMinor)
    }

    @Test
    fun incomingTransferCreditsOnlyPrincipalAndKeepsFeeForSource() {
        val record = transfer(sourceId = 1, destinationId = 2, amount = 20.0, fee = 2.0)
        val change = AssetFlowDisplay.resolve(record, currentAssetId = 2L) as AssetFlowChange.TransferIn
        assertEquals(20_00, change.principalMinor)
        assertEquals(2_00, change.feeMinor)
    }

    @Test
    fun transferDirectionNeverInfersFromLegacyNamesOrMissingIds() {
        val legacy = transfer(sourceId = null, destinationId = null, amount = 20.0, fee = 2.0).copy(
            assetSource = "同名账户",
            destinationAssetSource = "同名账户"
        )
        assertEquals(
            AssetFlowChange.Unknown(20_00, 2_00),
            AssetFlowDisplay.resolve(legacy, currentAssetId = 1L)
        )
        assertEquals(
            AssetFlowChange.Unknown(20_00, 2_00),
            AssetFlowDisplay.resolve(legacy.copy(assetId = 1, destinationAssetId = 2), currentAssetId = 0L)
        )
        assertEquals(
            AssetFlowChange.Unknown(20_00, 2_00),
            AssetFlowDisplay.resolve(legacy.copy(assetId = 1, destinationAssetId = 1), currentAssetId = 1L)
        )
        assertEquals(
            AssetFlowChange.Unknown(20_00, 2_00),
            AssetFlowDisplay.resolve(legacy.copy(assetId = 1, destinationAssetId = 2), currentAssetId = 99L)
        )
    }

    @Test
    fun expenseAndIncomeUseCurrentAssetIdForSignedChange() {
        val expense = Record(type = 0, amount = 12.30, assetId = 1, assetSource = "旧账户")
        val income = Record(type = 1, amount = 8.0, assetId = 1, assetSource = "旧账户")
        assertEquals(AssetFlowChange.Expense(12_30), AssetFlowDisplay.resolve(expense, currentAssetId = 1L))
        assertEquals(AssetFlowChange.Income(8_00), AssetFlowDisplay.resolve(income, currentAssetId = 1L))
        assertEquals(AssetFlowChange.Unknown(12_30), AssetFlowDisplay.resolve(expense, currentAssetId = 2L))
        assertEquals(AssetFlowChange.Unknown(8_00), AssetFlowDisplay.resolve(income.copy(assetId = null), currentAssetId = 1L))
    }

    @Test
    fun legacyNameScopedExpenseKeepsItsSignedEffectWithoutTransferDirection() {
        val expense = Record(type = 0, amount = 12.30, assetId = null, assetSource = "历史账户")
        val transfer = Record(type = 2, amount = 20.0, fee = 0.0,
            assetId = null, destinationAssetId = null, assetSource = "历史账户")
        assertEquals(AssetFlowChange.Expense(12_30), AssetFlowDisplay.resolve(expense, currentAssetId = null))
        assertEquals(AssetFlowChange.Unknown(20_00, 0L), AssetFlowDisplay.resolve(transfer, currentAssetId = null))
    }

    private fun transfer(
        sourceId: Long?,
        destinationId: Long?,
        amount: Double,
        fee: Double
    ) = Record(
        id = 5,
        type = 2,
        amount = amount,
        fee = fee,
        assetId = sourceId,
        destinationAssetId = destinationId,
        assetSource = "转出旧名称",
        destinationAssetSource = "转入旧名称"
    )
}
