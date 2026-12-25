package com.example.cardtally.ai

import com.example.cardtally.model.Asset
import com.example.cardtally.model.Category
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRecordLocalDirectoryTest {
    @Test
    fun payloadUsesOnlyOpaqueIdsCompletePathsAndMaskedAccountNames() {
        val directory = AiRecordLocalDirectory(
            categoriesByToken = mapOf(
                1_234_567_890_123L to Category(
                    id = 7L, name = "Lunch", type = 0, parentId = 3L
                )
            ),
            assetsByToken = mapOf(
                1_234_567_890_124L to Asset(id = 91L, name = "Bank 4111 2222 3333 4444", type = 1)
            ),
            categoryPaths = mapOf(7L to "Food / Lunch")
        )

        val payload = directory.payload()
        assertTrue(payload.contains("Food / Lunch"))
        assertTrue(payload.contains("[card number hidden]"))
        assertFalse(payload.contains("4111 2222 3333 4444"))
        assertFalse(payload.contains("\"id\":7"))
        assertFalse(payload.contains("\"id\":91"))
        assertTrue(payload.contains("1234567890123"))
    }

    @Test
    fun modelSelectionsMapOnlyInScopeAndRequireDirectionEvidence() {
        val localAccount = Asset(id = 91L, name = "Main card", type = 1)
        val directory = AiRecordLocalDirectory(
            categoriesByToken = mapOf(
                1_234_567_890_123L to Category(id = 7L, name = "Lunch", type = 0)
            ),
            assetsByToken = mapOf(1_234_567_890_124L to localAccount),
            categoryPaths = mapOf(7L to "Food / Lunch")
        )

        assertEquals(7L, directory.categoryForToken(1_234_567_890_123L, 0)?.id)
        assertNull(directory.categoryForToken(1_234_567_890_123L, 1))
        assertEquals(91L, directory.assetForToken(1_234_567_890_124L)?.id)
        assertEquals(7L, directory.resolveVisionCategory("c_1234567890123", 0))
        assertNull(directory.resolveVisionCategory("c_1234567890123", 1))
        assertEquals(
            91L,
            directory.resolveVisionAccount(
                "a_1234567890124", 0, "The Main card account was charged for this purchase"
            )
        )
        assertNull(
            "a payment brand without account identity is not evidence",
            directory.resolveVisionAccount("a_1234567890124", 0, "Visa paid")
        )
        assertNull(
            "direction must match the bill type",
            directory.resolveVisionAccount(
                "a_1234567890124", 1, "The Main card account was charged"
            )
        )
        assertTrue(
            directory.validExpenseOrIncomeAccountEvidence(
                "从Main card账户扣款", localAccount, 0
            )
        )
        assertFalse(
            "a platform mention cannot select this account",
            directory.validExpenseOrIncomeAccountEvidence(
                "用Alipay支付", localAccount, 0
            )
        )
    }
}
