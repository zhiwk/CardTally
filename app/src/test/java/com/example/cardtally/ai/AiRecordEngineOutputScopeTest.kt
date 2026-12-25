package com.example.cardtally.ai

import com.example.cardtally.model.Record
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRecordEngineOutputScopeTest {
    @Test
    fun historicalTransferOutputOmitsUnavailableAccountIdsAndSnapshots() {
        val record = Record(
            id = 31L,
            type = 2,
            assetId = 701L,
            destinationAssetId = 702L,
            assetSource = "Account unavailable in this ledger",
            destinationAssetSource = "Available account"
        )

        val result = AiRecordEngine.recordJson(record, setOf(702L))

        assertTrue(result.isNull("asset_id"))
        assertEquals("", result.getString("asset"))
        assertEquals(702L, result.getLong("destination_asset_id"))
        assertEquals("Available account", result.getString("destination_asset"))
        assertFalse(result.toString().contains("701"))
        assertFalse(result.toString().contains("Account unavailable in this ledger"))
    }
}
