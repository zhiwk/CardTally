package com.example.cardtally.ai

import com.example.cardtally.model.AiClarificationCard
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordClarificationTest {

    @Test
    fun parsesOnlyExplicitUniqueBlockAndHidesMarkerWithoutTrustingAuthorization() {
        val raw = "```cardtally-clarification\n" +
            """{"version":1,"action":"create_record","type":0,"date":"2026-12-24","category_id":3,"description":" 买药 ","amount":"6","amount_approximate":true,"payment_hint":" 支付宝 ","question":" 请确认 "}""" +
            "\n```"
        val parsed = RecordClarificationProtocol.parse(raw)
        assertTrue(parsed.hadMarker)
        assertFalse(parsed.malformed)
        assertEquals("", parsed.visibleText)
        val draft = parsed.draft
        assertNotNull(draft)
        assertEquals(0, draft!!.type ?: -1)
        assertEquals("2026-12-24", draft.date)
        assertEquals(3L, draft.categoryId ?: -1L)
        assertEquals("买药", draft.description)
        assertNull("approximate amount must remain a hint", draft.amount)
        assertEquals("6.00", draft.amountHint)
        assertEquals("支付宝", draft.paymentHint)
        assertEquals("请确认", draft.question)
    }

    @Test
    fun plainLegacyFollowupIsUnchangedAndMalformedExplicitMarkerIsSafe() {
        val plain = "请问是用哪个账户支付的？"
        val old = RecordClarificationProtocol.parse(plain)
        assertFalse(old.hadMarker)
        assertEquals(plain, old.visibleText)
        assertNull(old.draft)

        val malformed = RecordClarificationProtocol.parse(
            "```cardtally-clarification\n{\"version\":1,\"action\":\"create_record\",\n```"
        )
        assertTrue(malformed.hadMarker)
        assertTrue(malformed.malformed)
        assertFalse(malformed.visibleText.contains("cardtally-clarification"))

        val wrongAction = RecordClarificationProtocol.parse(
            "```cardtally-clarification\n{\"version\":1,\"action\":\"update_record\"}\n```"
        )
        assertTrue(wrongAction.hadMarker)
        assertTrue(wrongAction.malformed)
        assertNull(wrongAction.draft)

        val preface = RecordClarificationProtocol.parse(
            "需要补充两项。\n```cardtally-clarification\n{\"version\":1,\"action\":\"create_record\"}\n```"
        )
        assertTrue(preface.hadMarker)
        assertFalse(preface.malformed)
        assertEquals("需要补充两项。", preface.visibleText)
        assertNotNull(preface.draft)
    }

    @Test
    fun genericJsonRawJsonExamplesAndOtherFencesAreNeverInterpreted() {
        val body = """{"version":1,"action":"create_record","type":1,"amount":"12.50"}"""
        val fenced = "preface\n```json\n$body\n```"
        val generic = RecordClarificationProtocol.parse(fenced)
        assertFalse(generic.hadMarker)
        assertFalse(generic.malformed)
        assertEquals(fenced, generic.visibleText)
        assertNull(generic.draft)

        val raw = RecordClarificationProtocol.parse(body)
        assertFalse(raw.hadMarker)
        assertFalse(raw.malformed)
        assertEquals(body, raw.visibleText)
        assertNull(raw.draft)

        val malformedGeneric = "```json\n{\"action\":\"create_record\",\"amount\":\n```"
        val malformed = RecordClarificationProtocol.parse(malformedGeneric)
        assertFalse(malformed.hadMarker)
        assertEquals(malformedGeneric, malformed.visibleText)

        assertNull(RecordClarificationProtocol.stripExplicitMarkerIfPresent(fenced))
        assertEquals(fenced, RecordClarificationProtocol.stripForDisplay(fenced))
        val explicit = "先说明\n```cardtally-clarification\n$body\n```\n后说明"
        assertEquals("先说明\n后说明", RecordClarificationProtocol.stripExplicitMarkerIfPresent(explicit))
        assertEquals("先说明\n后说明", RecordClarificationProtocol.stripForDisplay(explicit))
    }

    @Test
    fun invalidOrNeverProvidedFeeIsRejectedInsteadOfDefaultingToZero() {
        val missingFee = RecordClarificationProtocol.parse(
            "```cardtally-clarification\n{\"version\":1,\"action\":\"create_record\",\"type\":2,\"amount\":\"6.00\"}\n```"
        )
        assertFalse(missingFee.malformed)
        assertNull("absent fee still comes from protocol default only after parse", missingFee.draft?.fee)

        listOf("\"abc\"", "\"-1\"", "\"1.234\"", "12.345", "true", "null").forEach { fee ->
            val parsed = RecordClarificationProtocol.parse(
                "```cardtally-clarification\n{\"version\":1,\"action\":\"create_record\",\"type\":2,\"fee\":$fee}\n```"
            )
            assertTrue("invalid fee $fee must reject the structured block", parsed.hadMarker)
            assertTrue(parsed.malformed)
            assertNull(parsed.draft)
        }
        val valid = RecordClarificationProtocol.parse(
            "```cardtally-clarification\n{\"version\":1,\"action\":\"create_record\",\"type\":2,\"fee\":\"2\"}\n```"
        )
        assertFalse(valid.malformed)
        assertEquals("2.00", valid.draft?.fee)

        val invalidStoredFee = AiClarificationCard(
            id = "c", ledgerId = 1, sessionId = 1, createdAtMillis = 1,
            type = 2, date = "2026-12-24", amount = "10.00",
            assetId = 1, destinationAssetId = 2, fee = "bad"
        )
        assertNull("stored invalid fee must not be coerced to 0", AiRecordClarificationFactory.buildCreateCall(invalidStoredFee))
    }

    @Test
    fun intentApproximationAndPaymentChannelDetectionAreLocalAndConservative() {
        assertTrue(RecordClarificationProtocol.isSingleCreateIntent("我今天用支付宝买了一个药，大概6块钱吧。"))
        assertTrue(RecordClarificationProtocol.isSingleCreateIntent("今天买药大概6元"))
        assertTrue(RecordClarificationProtocol.isSingleCreateIntent("帮我记一笔午餐"))
        assertTrue(RecordClarificationProtocol.isSingleCreateIntent("午餐 30元"))
        assertTrue(RecordClarificationProtocol.isSingleCreateIntent("I bought medicine for about 6 yuan"))

        listOf(
            "查询上个月账单", "我上个月花了多少？", "分析一下我的消费", "什么是支付宝记账",
            "解释一下记账", "示例：买药6元", "如果我用支付宝买药会怎样",
            "修改昨天的午餐", "删除这笔记录", "把金额改成8元",
            "What did I spend last month?", "Show me my expenses", "example: bought coffee"
        ).forEach { assertFalse("must not be a single create intent: $it", RecordClarificationProtocol.isSingleCreateIntent(it)) }

        assertTrue(RecordClarificationProtocol.hasApproximateWording("大概6元"))
        assertTrue(RecordClarificationProtocol.hasApproximateWording("about 6 yuan"))
        assertFalse(RecordClarificationProtocol.hasApproximateWording("午餐 6 元"))

        assertEquals("支付宝", RecordClarificationProtocol.paymentChannelHint("我今天用支付宝买药"))
        assertEquals("Alipay", RecordClarificationProtocol.paymentChannelHint("paid with alipay"))
        assertNull(RecordClarificationProtocol.paymentChannelHint("今天买药6元"))
    }

    @Test
    fun clearSupplementDetectorStaysConservativeForQueriesChatAndCancellation() {
        listOf(
            "用支付宝零钱", "大概6元", "6", "今天", "不关联账户", "医疗", "支出",
            "about 6", "alipay"
        ).forEach {
            assertTrue("should be a clear supplement: $it",
                RecordClarificationProtocol.isClearClarificationSupplement(it))
        }
        listOf(
            "查询上个月账单", "我上个月花了多少？", "你好", "谢谢", "取消支付宝", "算了",
            "今天天气不错", "修改为餐饮", "分析一下消费", "确认", "", "普通聊天内容",
            "查看记录 1"
        ).forEach {
            assertFalse("must remain a normal new turn: $it",
                RecordClarificationProtocol.isClearClarificationSupplement(it))
        }
    }

    @Test
    fun draftFromCreateArgumentsValidatesFieldsWithoutFilteringSourceIdsYet() {
        val valid = JSONObject()
            .put("date", "2026-12-24")
            .put("amount", "6")
            .put("type", 0)
            .put("category_id", 3)
            .put("asset_id", 7)
            .put("description", " 买药 ")
        val draft = RecordClarificationProtocol.draftFromCreateArguments(valid)
        assertNotNull(draft)
        assertEquals(0, draft!!.type ?: -1)
        assertEquals("2026-12-24", draft.date)
        assertEquals("6.00", draft.amount)
        assertEquals(3L, draft.categoryId ?: -1L)
        assertEquals(7L, draft.assetId ?: -1L)
        assertEquals("买药", draft.description)

        val transfer = JSONObject()
            .put("date", "2026-12-24")
            .put("amount", "6.00")
            .put("type", 2)
            .put("asset_id", 7)
            .put("destination_asset_id", 8)
            .put("fee", "2")
        val transferDraft = RecordClarificationProtocol.draftFromCreateArguments(transfer)
        assertNotNull(transferDraft)
        assertEquals("2.00", transferDraft!!.fee)
        assertNull(transferDraft.categoryId)

        val nullAsset = JSONObject(valid.toString()).put("asset_id", JSONObject.NULL)
        assertNull(RecordClarificationProtocol.draftFromCreateArguments(nullAsset)?.assetId)

        listOf(
            JSONObject(valid.toString()).put("unknown", true),
            JSONObject(valid.toString()).put("type", 3),
            JSONObject(valid.toString()).put("date", "2026-02-30"),
            JSONObject(valid.toString()).put("amount", 6.0),
            JSONObject(valid.toString()).put("amount", "0"),
            JSONObject(valid.toString()).put("fee", "bad"),
            JSONObject(valid.toString()).put("fee", "1"),
            JSONObject(valid.toString()).put("destination_asset_id", 8),
            JSONObject(valid.toString()).put("description", "x".repeat(2001)),
            JSONObject(transfer.toString()).put("category_id", 3)
        ).forEach { invalid ->
            assertNull("invalid create arguments must not become a card draft: $invalid",
                RecordClarificationProtocol.draftFromCreateArguments(invalid))
        }
    }

    @Test
    fun amountNormalizationFollowsProjectPrecisionAndRangeRules() {
        assertEquals("6.00", RecordClarificationProtocol.normalizeMoney("6"))
        assertEquals("6.00", RecordClarificationProtocol.normalizeMoney(6))
        assertEquals("12.50", RecordClarificationProtocol.normalizeMoney(" 12.5 "))
        assertEquals("0.00", RecordClarificationProtocol.normalizeMoneyAllowZero("0"))
        assertNull(RecordClarificationProtocol.normalizeMoney("0"))
        assertNull(RecordClarificationProtocol.normalizeMoney("-1"))
        assertNull(RecordClarificationProtocol.normalizeMoney("1.234"))
        assertNull(RecordClarificationProtocol.normalizeMoney("abc"))
        assertNull(RecordClarificationProtocol.normalizeMoney(""))
    }
}
