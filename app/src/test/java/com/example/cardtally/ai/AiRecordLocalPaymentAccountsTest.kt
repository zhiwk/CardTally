package com.example.cardtally.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AiRecordLocalPaymentAccountsTest {
    private val creditAsset = AiRecordLocalPaymentAccounts.Account(
        id = 41L,
        name = "招行信用",
        categoryLabel = "信用卡",
        bankIconName = "ic_bank_cmb"
    )

    @Test
    fun exactCurrentUserAssetNameCanFillExplicitSingleExpenseWithoutCardSuffix() {
        val userText = "对的，就是刚才那笔支出，它的资产是招行信用。"
        assertEquals(true, RecordClarificationProtocol.isSingleCreateIntent(userText))
        assertEquals(true, RecordClarificationProtocol.isSafeClarificationFollowUp(userText))
        val result = AiRecordLocalPaymentAccounts.resolve(
            userText,
            listOf(creditAsset),
            type = 0
        )

        assertEquals(41L, result.assetId)
        assertEquals(true, result.explicitMention)
    }

    @Test
    fun exactNameNeedsExpenseDirectionAndCannotUseChannelOrModelLikeWordingAlone() {
        listOf(
            "资产是招行信用。",
            "用信用卡支付。",
            "我刚才查了招行信用。"
        ).forEach { text ->
            assertNull(
                text,
                AiRecordLocalPaymentAccounts.resolve(text, listOf(creditAsset), type = 0).assetId
            )
        }
    }

    @Test
    fun exactNameDoesNotBindNegatedTransferOrAmbiguousDuplicate() {
        val duplicate = creditAsset.copy(id = 42L)
        listOf(
            listOf(creditAsset) to "不是用招行信用。",
            listOf(creditAsset) to "从招行信用转出。",
            listOf(creditAsset, duplicate) to "这笔支出资产是招行信用。"
        ).forEach { (assets, text) ->
            val result = AiRecordLocalPaymentAccounts.resolve(text, assets, type = 0)
            assertNull(text, result.assetId)
            assertEquals(true, result.explicitMention)
        }
    }

    @Test
    fun exactNameCannotResolveIncomeOrTransferType() {
        assertNull(
            AiRecordLocalPaymentAccounts.resolve(
                "这笔支出资产是招行信用。", listOf(creditAsset), type = 1
            ).assetId
        )
        assertNull(
            AiRecordLocalPaymentAccounts.resolve(
                "这笔支出资产是招行信用。", listOf(creditAsset), type = 2
            ).assetId
        )
    }
}
