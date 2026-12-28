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

    @Test
    fun visibleCardSuffixAloneDoesNotMatchCompleteLocalAssetName() {
        val account = Asset(id = 96L, name = "青松银行信用卡 [尾号 1234]", type = 1)
        val directory = AiRecordLocalDirectory(
            categoriesByToken = emptyMap(),
            assetsByToken = mapOf(1_234_567_890_125L to account),
            categoryPaths = emptyMap()
        )

        assertNull(
            "payment hint and matching suffix alone are not complete asset-name evidence",
            directory.resolveVisionAccount(
                "a_1234567890125", 0, "银行信用卡尾号 1234 支付成功"
            )
        )
        assertEquals(
            account.id,
            directory.resolveVisionAccount(
                "a_1234567890125", 0,
                "青松银行信用卡 [尾号 1234] 作为付款卡支付成功"
            )
        )
    }

    @Test
    fun bankCardEvidenceAcceptsOnlyTheUniqueLocalBankAndCardType() {
        val credit = Asset(
            id = 91L, name = "青松银行", type = 1, categoryLabel = "信用卡"
        )
        val savings = Asset(
            id = 92L, name = "青松银行余额", type = 1, categoryLabel = "储蓄卡"
        )
        val otherCredit = Asset(
            id = 93L, name = "白鹭银行", type = 1, categoryLabel = "信用卡"
        )
        val directory = AiRecordLocalDirectory(
            categoriesByToken = emptyMap(),
            assetsByToken = mapOf(
                1_234_567_890_121L to credit,
                1_234_567_890_122L to savings,
                1_234_567_890_123L to otherCredit
            ),
            categoryPaths = emptyMap()
        )

        assertTrue(
            directory.validExpenseOrIncomeAccountEvidence(
                "用青松银行信用卡吃了一顿饭", credit, 0
            )
        )
        assertFalse(
            "the same bank's savings card must not be accepted for credit-card wording",
            directory.validExpenseOrIncomeAccountEvidence(
                "用青松银行信用卡吃了一顿饭", savings, 0
            )
        )
        assertFalse(
            "another bank's credit card must not be substituted",
            directory.validExpenseOrIncomeAccountEvidence(
                "用青松银行信用卡吃了一顿饭", otherCredit, 0
            )
        )
        assertTrue(
            directory.validExpenseOrIncomeAccountEvidence(
                "用青松银行储蓄卡吃了一顿饭", savings, 0
            )
        )
        assertFalse(
            "repayment wording is not payment evidence",
            directory.validExpenseOrIncomeAccountEvidence(
                "用青松银行信用卡还款", credit, 0
            )
        )
    }

    @Test
    fun bankCardEvidenceKeepsSameBankSameTypeProductSuffixCardsAmbiguous() {
        val other = "ic_bank_other"
        val primary = Asset(
            id = 91L, name = "青松银行", type = 1,
            categoryLabel = "信用卡", categoryIconName = other
        )
        val platinum = Asset(
            id = 94L, name = "青松银行白金卡", type = 1,
            categoryLabel = "信用卡", categoryIconName = other
        )
        val otherBank = Asset(
            id = 93L, name = "白鹭银行", type = 1,
            categoryLabel = "信用卡", categoryIconName = other
        )
        val directory = AiRecordLocalDirectory(
            categoriesByToken = emptyMap(),
            assetsByToken = mapOf(
                1_234_567_890_121L to primary,
                1_234_567_890_122L to platinum,
                1_234_567_890_123L to otherBank
            ),
            categoryPaths = emptyMap()
        )

        assertFalse(
            "same-bank product-suffix credit cards must stay unresolved",
            directory.validExpenseOrIncomeAccountEvidence(
                "用青松银行信用卡吃了一顿饭", primary, 0
            )
        )
        assertFalse(
            "the product-suffix sibling must stay unresolved too",
            directory.validExpenseOrIncomeAccountEvidence(
                "用青松银行信用卡吃了一顿饭", platinum, 0
            )
        )
        assertTrue(
            "the generic other-bank icon must not merge a different bank into the ambiguity",
            directory.validExpenseOrIncomeAccountEvidence(
                "用白鹭银行信用卡吃了一顿饭", otherBank, 0
            )
        )
        assertFalse(
            "a different-bank card must not be accepted for the ambiguous bank wording",
            directory.validExpenseOrIncomeAccountEvidence(
                "用青松银行信用卡吃了一顿饭", otherBank, 0
            )
        )
    }

    @Test
    fun bankCardEvidencePrefersUniqueDedicatedNameAndIgnoresGenericBankWord() {
        val specific = "ic_bank_icbc"
        val backup = Asset(
            id = 95L, name = "我的备用卡", type = 1,
            categoryLabel = "信用卡", categoryIconName = specific
        )
        val bank = Asset(
            id = 96L, name = "青松银行", type = 1,
            categoryLabel = "信用卡", categoryIconName = specific
        )
        val sameBankDirectory = AiRecordLocalDirectory(
            categoriesByToken = emptyMap(),
            assetsByToken = mapOf(
                1_234_567_890_124L to backup,
                1_234_567_890_125L to bank
            ),
            categoryPaths = emptyMap()
        )
        assertTrue(
            sameBankDirectory.validExpenseOrIncomeAccountEvidence(
                "用我的备用卡信用卡吃了一顿饭", backup, 0
            )
        )
        assertFalse(
            "same-bank sibling must not be accepted for the dedicated account wording",
            sameBankDirectory.validExpenseOrIncomeAccountEvidence(
                "用我的备用卡信用卡吃了一顿饭", bank, 0
            )
        )
        assertFalse(
            "pure bank name must keep same-bank ambiguity",
            sameBankDirectory.validExpenseOrIncomeAccountEvidence(
                "用青松银行信用卡吃了一顿饭", bank, 0
            )
        )

        val other = "ic_bank_other"
        val bofa = Asset(
            id = 97L, name = "Bank of America", type = 1,
            categoryLabel = "信用卡", categoryIconName = other
        )
        val boc = Asset(
            id = 98L, name = "Bank of China", type = 1,
            categoryLabel = "信用卡", categoryIconName = other
        )
        val englishDirectory = AiRecordLocalDirectory(
            categoriesByToken = emptyMap(),
            assetsByToken = mapOf(
                1_234_567_890_126L to bofa,
                1_234_567_890_127L to boc
            ),
            categoryPaths = emptyMap()
        )
        assertTrue(
            englishDirectory.validExpenseOrIncomeAccountEvidence(
                "Paid with Bank of America credit card for lunch", bofa, 0
            )
        )
        assertFalse(
            englishDirectory.validExpenseOrIncomeAccountEvidence(
                "Paid with Bank of America credit card for lunch", boc, 0
            )
        )
        assertFalse(
            "generic bank word must not select a card",
            englishDirectory.validExpenseOrIncomeAccountEvidence(
                "Paid with bank credit card for lunch", bofa, 0
            )
        )
    }
}
