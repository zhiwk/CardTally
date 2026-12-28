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
    fun visionSuggestion_requiresOneClosedFenceAndOnlyWhitelistedIncomeOrExpenseFields() {
        fun fenced(json: String, outside: String = "") =
            "$outside```cardtally-clarification\n$json\n```\n"
        val valid = RecordClarificationProtocol.parseVisionSuggestion(
            fenced(
                """{"version":1,"action":"create_record","type":0,"date":"2026-12-24","category_hint":"Dining","description":"Coffee","amount":"4.50","amount_hint":null,"amount_approximate":false,"payment_hint":"Visa"}"""
            )
        )
        assertNotNull(valid)
        assertEquals(0, valid?.type)
        assertEquals("Dining", valid?.categoryHint)
        assertEquals("4.50", valid?.amount)
        assertNull("amount_hint:null must not turn a clear amount into a hint", valid?.amountHint)

        listOf(
            fenced("""{"version":1,"action":"create_record","type":2,"amount":"4.50"}"""),
            fenced("""{"version":1,"action":"create_record","type":-1,"amount":"4.50"}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"asset_id":12}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"category_id":12}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"fee":"1.00"}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"question":"secret OCR"}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"discount":"-4.00","amount":"4.50"}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"original_amount":"8.50","amount":"4.50"}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"records":[{"amount":"2.00"},{"amount":"3.00"}]}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"category_hint":"${"x".repeat(65)}"}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"amount":4.5}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"amount":"-4.50"}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"amount":"¥4.50"}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"amount":"4.505"}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"amount":"4.50","amount_hint":"invalid"}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"date":"2026/12/24","amount":"4.50"}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"amount":"4.50","amount_hint":"5.00","amount_approximate":true}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"amount":"4.50","amount_hint":"4.50","amount_approximate":false}"""),
            fenced("""{"version":1,"action":"create_record","type":0,"amount":""}""", outside = "raw OCR outside fence\n"),
            fenced("""{"version":1,"action":"create_record","type":0,"amount":""}""") +
                "```cardtally-clarification\n{\"version\":1,\"action\":\"create_record\",\"type\":1}\n```",
            fenced("{\"version\":1,\"action\":\"create_record\",\"type\":0,\"amount\":"),
            """```cardtally-clarification
{"version":1,"action":"create_record","type":0,"amount":"4.50"}
""",
            fenced("""{"action":"create_record","type":0,"amount":"4.50"}"""),
            fenced("""{"version":1,"type":0,"amount":"4.50"}"""),
            fenced("""{"version":1,"action":"create_record","amount":"4.50"}""")
        ).forEach { assertNull(RecordClarificationProtocol.parseVisionSuggestion(it)) }
    }

    @Test
    fun visionSuggestionAcceptsNormalizedSignedExpenseScreenshotWithoutGuessingPaymentAsset() {
        val suggestion = RecordClarificationProtocol.parseVisionSuggestion(
            """
            ```cardtally-clarification
            {"version":1,"action":"create_record","type":0,"date":"2026-12-27","category_hint":"餐饮","description":"虚构示例餐馆","amount":"38.60","amount_hint":null,"amount_approximate":false,"payment_hint":"虚构银行信用卡 1234"}
            ```
            """.trimIndent()
        )

        assertNotNull(suggestion)
        assertEquals(0, suggestion?.type)
        assertEquals("2026-12-27", suggestion?.date)
        assertEquals("38.60", suggestion?.amount)
        assertEquals("餐饮", suggestion?.categoryHint)
        assertEquals("虚构银行信用卡 1234", suggestion?.paymentHint)
        assertNull("Payment wording alone must not bind an account", suggestion?.assetId)
    }

    @Test
    fun visionSuggestionReportsOnlyFixedFailureCategoriesWithoutEchoingResponse() {
        fun failure(response: String) =
            RecordClarificationProtocol.parseVisionSuggestionResult(response)
                as RecordClarificationProtocol.VisionSuggestionResult.Failure

        assertEquals(
            RecordClarificationProtocol.VisionSuggestionFailure.NO_RESPONSE,
            failure("  ").reason
        )
        assertEquals(
            RecordClarificationProtocol.VisionSuggestionFailure.FENCE,
            failure("```cardtally-clarification\n{}\n``` extra").reason
        )
        assertEquals(
            RecordClarificationProtocol.VisionSuggestionFailure.JSON,
            failure("```cardtally-clarification\n{not-json}\n```").reason
        )
        assertEquals(
            RecordClarificationProtocol.VisionSuggestionFailure.FIELDS,
            failure("```cardtally-clarification\n{\"version\":1,\"action\":\"create_record\",\"type\":0,\"extra\":\"synthetic\"}\n```").reason
        )
        assertEquals(
            RecordClarificationProtocol.VisionSuggestionFailure.FIELDS,
            failure("```cardtally-clarification\n{\"version\":1,\"action\":\"create_record\",\"type\":0,\"category_choice\":\"c_123\"}\n```").reason
        )
        assertEquals(
            RecordClarificationProtocol.VisionSuggestionFailure.AMOUNT,
            failure("```cardtally-clarification\n{\"version\":1,\"action\":\"create_record\",\"type\":0,\"amount\":\"-38.60\"}\n```").reason
        )
        assertEquals(
            RecordClarificationProtocol.VisionSuggestionFailure.AMOUNT,
            failure("```cardtally-clarification\n{\"version\":1,\"action\":\"create_record\",\"type\":0,\"amount\":38.60}\n```").reason
        )
        assertEquals(
            RecordClarificationProtocol.VisionSuggestionFailure.DATE,
            failure("```cardtally-clarification\n{\"version\":1,\"action\":\"create_record\",\"type\":0,\"date\":\"2026-12-27T12:34:56\"}\n```").reason
        )
        assertEquals(
            RecordClarificationProtocol.VisionSuggestionFailure.DATE,
            failure("```cardtally-clarification\n{\"version\":1,\"action\":\"create_record\",\"type\":0,\"date\":20261227}\n```").reason
        )
    }

    @Test
    fun visionSuggestionHandlesEmptyStringsApproximateHintsAndConflictsConservatively() {
        fun fenced(json: String) = "```cardtally-clarification\n$json\n```\n"
        val emptyOptional = RecordClarificationProtocol.parseVisionSuggestion(
            fenced(
                """{"version":1,"action":"create_record","type":0,"date":"","category_hint":"","description":"","amount":"4.50","amount_hint":"","amount_approximate":false,"payment_hint":""}"""
            )
        )
        assertNotNull("empty optional strings are treated as unfilled", emptyOptional)
        assertEquals("4.50", emptyOptional?.amount)
        assertNull(emptyOptional?.amountHint)
        assertNull(emptyOptional?.date)
        assertNull(emptyOptional?.categoryHint)
        assertNull(emptyOptional?.description)
        assertNull(emptyOptional?.paymentHint)

        val normalizedExact = RecordClarificationProtocol.parseVisionSuggestion(
            fenced(
                """{"version":1,"action":"create_record","type":0,"amount":"4.5","amount_hint":null,"amount_approximate":false}"""
            )
        )
        assertNotNull(normalizedExact)
        assertEquals("4.50", normalizedExact?.amount)
        assertNull(normalizedExact?.amountHint)

        val emptyAmount = RecordClarificationProtocol.parseVisionSuggestion(
            fenced(
                """{"version":1,"action":"create_record","type":0,"amount":"","amount_hint":""}"""
            )
        )
        assertNotNull("empty amount strings are unfilled rather than malformed", emptyAmount)
        assertNull(emptyAmount?.amount)
        assertNull(emptyAmount?.amountHint)

        val realHint = RecordClarificationProtocol.parseVisionSuggestion(
            fenced(
                """{"version":1,"action":"create_record","type":0,"amount":null,"amount_hint":"4.5","amount_approximate":true}"""
            )
        )
        assertNotNull(realHint)
        assertNull("a real hint must never become a confirmed amount", realHint?.amount)
        assertEquals("4.50", realHint?.amountHint)

        val approximateWithAmount = RecordClarificationProtocol.parseVisionSuggestion(
            fenced(
                """{"version":1,"action":"create_record","type":0,"amount":"4.50","amount_hint":null,"amount_approximate":true}"""
            )
        )
        assertNotNull("explicit approximate=true stays a candidate even with a clear amount")
        assertNull("explicit approximate=true must not become a confirmed amount",
            approximateWithAmount?.amount)
        assertEquals("4.50", approximateWithAmount?.amountHint)

        assertNull(
            "a valid non-empty hint conflicts with an explicit false flag",
            RecordClarificationProtocol.parseVisionSuggestion(
                fenced(
                    """{"version":1,"action":"create_record","type":0,"amount":null,"amount_hint":"4.50","amount_approximate":false}"""
                )
            )
        )
        assertNull(
            "different amount and hint values are a conflict",
            RecordClarificationProtocol.parseVisionSuggestion(
                fenced(
                    """{"version":1,"action":"create_record","type":0,"amount":"4.50","amount_hint":"5.00","amount_approximate":true}"""
                )
            )
        )
    }

    @Test
    fun visionDirectoryChoicesAreOpaqueScopedByTypeAndRequireExplicitAccountEvidence() {
        val reply = """```cardtally-clarification
{"version":1,"action":"create_record","type":0,"amount":"12.00","category_choice":"c_123","account_choice":"a_456","account_evidence":"The statement shows Main card charged 12.00"}
```"""
        val parsed = RecordClarificationProtocol.parseVisionSuggestion(
            reply,
            { choice, type -> if (choice == "c_123" && type == 0) 71L else null }
        ) { choice, type, evidence ->
            if (choice == "a_456" && type == 0 &&
                evidence?.contains("Main card charged", ignoreCase = true) == true
            ) 82L else null
        }
        assertEquals(71L, parsed?.categoryId)
        assertEquals(82L, parsed?.assetId)

        val wrongType = RecordClarificationProtocol.parseVisionSuggestion(
            reply.replace("\"type\":0", "\"type\":1"),
            resolveCategoryChoice = { _, _ -> null },
            resolveAccountChoice = { _, _, _ -> null }
        )
        assertNull(wrongType?.categoryId)
        assertNull(wrongType?.assetId)

        val noEvidence = RecordClarificationProtocol.parseVisionSuggestion(
            reply.replace(",\"account_evidence\":\"The statement shows Main card charged 12.00\"", ""),
            resolveCategoryChoice = { _, _ -> 71L },
            resolveAccountChoice = { _, _, _ -> null }
        )
        assertEquals(71L, noEvidence?.categoryId)
        assertNull(noEvidence?.assetId)
    }

    @Test
    fun genericClarificationSharesMoneyHintValidationWithVision() {
        fun block(json: String) = RecordClarificationProtocol.parse(
            "```cardtally-clarification\n$json\n```"
        )
        listOf(
            """{"version":1,"action":"create_record","type":0,"amount":"4.50","amount_hint":null}""",
            """{"version":1,"action":"create_record","type":0,"amount":"4.50","amount_hint":""}""",
            """{"version":1,"action":"create_record","type":0,"amount":"4.50","amount_hint":"   "}"""
        ).forEach { json ->
            val parsed = block(json)
            assertFalse(parsed.malformed)
            assertNotNull(parsed.draft)
            assertEquals("4.50", parsed.draft?.amount)
            assertNull(parsed.draft?.amountHint)
        }

        val missingAmount = block("""{"version":1,"action":"create_record","type":0}""")
        assertFalse(missingAmount.malformed)
        assertNotNull("a reasonable missing amount must remain incomplete, not malformed",
            missingAmount.draft)
        assertNull(missingAmount.draft?.amount)
        assertNull(missingAmount.draft?.amountHint)

        val whitespaceAmount = block(
            """{"version":1,"action":"create_record","type":0,"amount":"   ","amount_hint":null}"""
        )
        assertFalse(whitespaceAmount.malformed)
        assertNotNull(whitespaceAmount.draft)
        assertNull(whitespaceAmount.draft?.amount)
        assertNull(whitespaceAmount.draft?.amountHint)

        val hintOnly = block(
            """{"version":1,"action":"create_record","type":0,"amount":null,"amount_hint":"4.5"}"""
        )
        assertFalse(hintOnly.malformed)
        assertNotNull(hintOnly.draft)
        assertNull("hint-only remains an unconfirmed candidate", hintOnly.draft?.amount)
        assertEquals("4.50", hintOnly.draft?.amountHint)

        val approximateSame = block(
            """{"version":1,"action":"create_record","type":0,"amount":"4.5","amount_hint":"4.50","amount_approximate":true}"""
        )
        assertFalse(approximateSame.malformed)
        assertNotNull(approximateSame.draft)
        assertNull("approximate must never keep the amount confirmed", approximateSame.draft?.amount)
        assertEquals("4.50", approximateSame.draft?.amountHint)

        listOf(
            """{"version":1,"action":"create_record","type":0,"amount":"4.50","amount_hint":"invalid"}""",
            """{"version":1,"action":"create_record","type":0,"amount":"4.50","amount_hint":"4.50","amount_approximate":false}""",
            """{"version":1,"action":"create_record","type":0,"amount":null,"amount_hint":"4.50","amount_approximate":false}""",
            """{"version":1,"action":"create_record","type":0,"amount":"4.50","amount_hint":"5.00"}""",
            """{"version":1,"action":"create_record","type":0,"amount":"4.50","amount_hint":"5.00","amount_approximate":true}""",
            """{"version":1,"action":"create_record","type":0,"amount":"-4.50"}""",
            """{"version":1,"action":"create_record","type":0,"amount":"invalid"}"""
        ).forEach { json ->
            val parsed = block(json)
            assertTrue("shared invalid money block must be malformed: $json", parsed.hadMarker)
            assertTrue(parsed.malformed)
            assertNull(parsed.draft)
        }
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
    fun localDiningCategoryRecommendationUsesOriginalInputAndProtectsExplicitTypesAndCategories() {
        assertTrue(AiRecordLocalCategoryRecommendation.isEligible(
            0, "今天在沙县小吃买药，大概6块钱"
        ))
        assertTrue("when type is not known, only candidates can be gathered after a clear expense cue",
            AiRecordLocalCategoryRecommendation.isEligible(null, "今天在沙县小吃买药"))
        assertTrue(AiRecordLocalCategoryRecommendation.isEligible(0, "今天在麦当劳买午餐"))

        listOf(
            1 to "今天在沙县小吃报销收入",
            2 to "今天在沙县小吃转账",
            0 to "今天在沙县小吃买药，明确归到交通分类",
            0 to "今天在沙县小吃买药，但不要归到餐饮",
            0 to "查询沙县小吃消费",
            0 to "今天买药6元"
        ).forEach { (type, request) ->
            assertFalse(
                "must not override type, explicit category, negation, query, or no-category context: $request",
                AiRecordLocalCategoryRecommendation.isEligible(type, request)
            )
        }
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
    fun localTransferAccountsResolveOnlyUniqueExplicitCurrentLedgerMatches() {
        assertTrue(RecordClarificationProtocol.isSingleCreateIntent(
            "今天，从青松钱包往白鹭账户转 140 元。"
        ))
        assertTrue(RecordClarificationProtocol.isClearClarificationSupplement(
            "青松钱包和白鹭账户，就是账户。"
        ))
        val accounts = listOf(
            AiRecordLocalTransferAccounts.Account(1, "青松"),
            AiRecordLocalTransferAccounts.Account(2, "青松钱包"),
            AiRecordLocalTransferAccounts.Account(3, "白鹭账户"),
            AiRecordLocalTransferAccounts.Account(4, "远山储蓄")
        )
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(2, 3),
            AiRecordLocalTransferAccounts.resolve("今天，从青松钱包往白鹭账户转 140 元。", null, accounts)
        )
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(2, 3),
            AiRecordLocalTransferAccounts.resolve("从青松钱包向白鹭账户转 140 元", null, accounts)
        )
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(2, 3),
            AiRecordLocalTransferAccounts.resolve("从青松钱包转到白鹭账户 140 元", null, accounts)
        )
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(2, 3),
            AiRecordLocalTransferAccounts.resolve("青松钱包转到白鹭账户 140 元", null, accounts)
        )
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(1, 3),
            AiRecordLocalTransferAccounts.resolve("从青松往白鹭账户转 10 元", null, accounts)
        )
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(2, 3),
            AiRecordLocalTransferAccounts.resolve("从我的青松钱包转到白鹭账户", null, accounts)
        )
        assertEquals(
            "a longer unknown account name must not fall back to its shorter account",
            AiRecordLocalTransferAccounts.Matched(null, 3),
            AiRecordLocalTransferAccounts.resolve(
                "从青松钱包往白鹭账户转 10 元", null,
                listOf(
                    AiRecordLocalTransferAccounts.Account(1, "青松"),
                    AiRecordLocalTransferAccounts.Account(3, "白鹭账户")
                )
            )
        )
    }

    @Test
    fun localTransferAccountsKeepPartialMatchesAndRejectDuplicatesSameAccountAndPayees() {
        val accounts = listOf(
            AiRecordLocalTransferAccounts.Account(1, "青松"),
            AiRecordLocalTransferAccounts.Account(2, "现金"),
            AiRecordLocalTransferAccounts.Account(3, "现金"),
            AiRecordLocalTransferAccounts.Account(4, "白鹭账户"),
            AiRecordLocalTransferAccounts.Account(5, "张三")
        )
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(1, null),
            AiRecordLocalTransferAccounts.resolve("从青松往现金转 10 元", null, accounts)
        )
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(null, 4),
            AiRecordLocalTransferAccounts.resolve("从现金往白鹭账户转 10 元", null, accounts)
        )
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(1, null),
            AiRecordLocalTransferAccounts.resolve("从青松转出 20 元", null, accounts)
        )
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(null, 4),
            AiRecordLocalTransferAccounts.resolve("转 20 元到白鹭账户", null, accounts)
        )
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(null, null),
            AiRecordLocalTransferAccounts.resolve("从青松往青松转 10 元", null, accounts)
        )
        assertEquals(
            "a payee after 转给 is not a destination account",
            AiRecordLocalTransferAccounts.Matched(1, null),
            AiRecordLocalTransferAccounts.resolve("从青松转给张三 20 元", null, accounts)
        )
        assertEquals(
            "a bare channel or brand is never mapped to an account",
            AiRecordLocalTransferAccounts.Matched(null, null),
            AiRecordLocalTransferAccounts.resolve(
                "用白鹭账户转账 20 元", null,
                listOf(AiRecordLocalTransferAccounts.Account(1, "白鹭账户"))
            )
        )
    }

    @Test
    fun clarificationConfirmationUsesOnlyValidPriorDirectionAndPreservesExistingChoice() {
        val accounts = listOf(
            AiRecordLocalTransferAccounts.Account(1, "青松钱包"),
            AiRecordLocalTransferAccounts.Account(2, "白鹭账户"),
            AiRecordLocalTransferAccounts.Account(3, "远山储蓄")
        )
        val prior = "今天，从青松钱包往白鹭账户转 140 元。"
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(1, 2),
            AiRecordLocalTransferAccounts.resolve(
                "青松钱包和白鹭账户，就是账户。", prior, accounts
            )
        )
        assertEquals(
            "the follow-up list order must not reverse the explicit prior direction",
            AiRecordLocalTransferAccounts.Matched(1, 2),
            AiRecordLocalTransferAccounts.resolve(
                "白鹭账户和青松钱包就是账户。", prior, accounts
            )
        )
        assertEquals(
            "two accounts without any explicit direction must not be assigned by order",
            AiRecordLocalTransferAccounts.Matched(null, null),
            AiRecordLocalTransferAccounts.resolve(
                "青松钱包和白鹭账户就是账户。",
                "今天转账 140 元，青松钱包和白鹭账户。",
                accounts
            )
        )
        assertEquals(
            "only the missing side is matched while an existing hand-picked side is preserved",
            AiRecordLocalTransferAccounts.Matched(3, 2),
            AiRecordLocalTransferAccounts.resolve(
                "青松钱包和白鹭账户就是账户。", prior, accounts,
                existingSourceId = 3
            )
        )
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(1, 2),
            AiRecordLocalTransferAccounts.resolve(
                "白鹭账户就是账户。", "从青松钱包转出 140 元。", accounts,
                existingSourceId = 1
            )
        )
        assertEquals(
            "ambiguous duplicate mentions do not assign the other side by elimination",
            AiRecordLocalTransferAccounts.Matched(1, null),
            AiRecordLocalTransferAccounts.resolve(
                "白鹭账户和现金就是账户。", "从青松钱包转出 140 元。",
                accounts + listOf(
                    AiRecordLocalTransferAccounts.Account(4, "现金"),
                    AiRecordLocalTransferAccounts.Account(5, "现金")
                ),
                existingSourceId = 1
            )
        )
        assertEquals(
            "a longer unknown name in the follow-up does not fall back to a shorter account",
            AiRecordLocalTransferAccounts.Matched(null, 2),
            AiRecordLocalTransferAccounts.resolve(
                "青松钱包和白鹭账户就是账户。", prior,
                listOf(
                    AiRecordLocalTransferAccounts.Account(1, "青松"),
                    AiRecordLocalTransferAccounts.Account(2, "白鹭账户")
                )
            )
        )
    }

    @Test
    fun localTransferAccountsPreferExplicitTextOverModelDraftAndAcceptLongNames() {
        val longName = "青松转出转入基金账户" + "很".repeat(45)
        val accounts = listOf(
            AiRecordLocalTransferAccounts.Account(1, "青松钱包"),
            AiRecordLocalTransferAccounts.Account(2, "白鹭账户"),
            AiRecordLocalTransferAccounts.Account(3, "转出基金"),
            AiRecordLocalTransferAccounts.Account(4, "转入基金"),
            AiRecordLocalTransferAccounts.Account(5, longName)
        )
        assertEquals(
            "explicit A to B must override a reversed model draft",
            AiRecordLocalTransferAccounts.Matched(1, 2),
            AiRecordLocalTransferAccounts.resolve(
                "从青松钱包往白鹭账户转 140 元", null, accounts,
                draftSourceId = 2, draftDestinationId = 1
            )
        )
        assertEquals(
            "a conflicting single model side must not reverse the explicit source",
            AiRecordLocalTransferAccounts.Matched(1, null),
            AiRecordLocalTransferAccounts.resolve(
                "从青松钱包转出 140 元", null, accounts,
                draftSourceId = 2, draftDestinationId = 1
            )
        )
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(1, 2),
            AiRecordLocalTransferAccounts.resolve(
                "从青松钱包转到白鹭账户 140 元", null, accounts,
                draftSourceId = 2, draftDestinationId = 1
            )
        )
        assertEquals(
            "a model proposal is only a fallback when the text names no account side",
            AiRecordLocalTransferAccounts.Matched(1, 2),
            AiRecordLocalTransferAccounts.resolve(
                "今天转账 140 元", null, accounts,
                draftSourceId = 1, draftDestinationId = 2
            )
        )
        assertEquals(
            "an account list without explicit direction must not use model draft order either",
            AiRecordLocalTransferAccounts.Matched(null, null),
            AiRecordLocalTransferAccounts.resolve(
                "青松钱包和白鹭账户就是账户。", null, accounts,
                draftSourceId = 1, draftDestinationId = 2
            )
        )
        assertEquals(
            "ambiguous explicit text blocks model fallback for that side",
            AiRecordLocalTransferAccounts.Matched(null, 2),
            AiRecordLocalTransferAccounts.resolve(
                "从现金转到白鹭账户 140 元", null,
                accounts + listOf(
                    AiRecordLocalTransferAccounts.Account(6, "现金"),
                    AiRecordLocalTransferAccounts.Account(7, "现金")
                ),
                draftSourceId = 1, draftDestinationId = 2
            )
        )
        assertEquals(
            "long names and direction characters inside names are matched as complete local names",
            AiRecordLocalTransferAccounts.Matched(5, 2),
            AiRecordLocalTransferAccounts.resolve(
                "从${longName}往白鹭账户转 140 元", null, accounts
            )
        )
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(3, 4),
            AiRecordLocalTransferAccounts.resolve(
                "从转出基金往转入基金转 140 元", null, accounts
            )
        )
    }

    @Test
    fun localTransferAccountsSupportFromTransferInSourceAndLeaveBareTransferInAmbiguous() {
        val accounts = listOf(
            AiRecordLocalTransferAccounts.Account(1, "青松钱包"),
            AiRecordLocalTransferAccounts.Account(2, "白鹭账户")
        )
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(1, null),
            AiRecordLocalTransferAccounts.resolve(
                "从青松钱包转入 37 元", null, accounts
            )
        )
        assertEquals(
            "a bare B转入 has no explicit direction and must stay unselected",
            AiRecordLocalTransferAccounts.Matched(null, null),
            AiRecordLocalTransferAccounts.resolve("白鹭账户转入 37 元", null, accounts)
        )
        assertEquals(
            AiRecordLocalTransferAccounts.Matched(null, null),
            AiRecordLocalTransferAccounts.resolve("白鹭账户转入", null, accounts)
        )
    }

    @Test
    fun safeClarificationFollowUpAcceptsFieldSupplementsButNotNewRecords() {
        listOf(
            "对的，就是刚才那笔支出，它的资产是招行信用。",
            "青松钱包是转出账户，白鹭账户是转入账户",
            "从青松钱包转出",
            "37元",
            "大概6元",
            "用支付宝零钱",
            "支出",
            "医疗",
            "今天",
            "从青松钱包转入 37 元"
        ).forEach {
            assertTrue("should safely continue an incomplete card: $it",
                RecordClarificationProtocol.isSafeClarificationFollowUp(it))
        }
        listOf(
            "今天买药6元",
            "买药6元",
            "从青松钱包往白鹭账户转 140 元",
            "从青松钱包转到白鹭账户 140 元",
            "从青松钱包往白鹭账户转账",
            "午饭30元",
            "查询上个月账单",
            "你好",
            "取消支付宝"
        ).forEach {
            assertFalse("must not swallow a new request or chat: $it",
                RecordClarificationProtocol.isSafeClarificationFollowUp(it))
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
    fun localBankCardMatchingResolvesOnlyUniqueExplicitPaymentEvidence() {
        val accounts = listOf(
            AiRecordLocalPaymentAccounts.Account(1L, "青松银行", "信用卡"),
            AiRecordLocalPaymentAccounts.Account(2L, "青松银行余额", "储蓄卡"),
            AiRecordLocalPaymentAccounts.Account(3L, "白鹭银行", "信用卡")
        )
        assertEquals(
            AiRecordLocalPaymentAccounts.Matched(1L, true),
            AiRecordLocalPaymentAccounts.resolve(
                "我今天用青松银行信用卡吃了一顿饭，12块钱。", accounts, 0
            )
        )
        assertEquals(
            "savings card resolves through its bank identity even when its name has a suffix",
            AiRecordLocalPaymentAccounts.Matched(2L, true),
            AiRecordLocalPaymentAccounts.resolve("我用青松银行储蓄卡买了一瓶水", accounts, 0)
        )
        assertEquals(
            AiRecordLocalPaymentAccounts.Matched(3L, true),
            AiRecordLocalPaymentAccounts.resolve("用白鹭银行信用卡吃了一顿饭", accounts, 0)
        )
        assertEquals(
            "a bare channel without a bank/account name must not map any account",
            AiRecordLocalPaymentAccounts.Matched(null, false),
            AiRecordLocalPaymentAccounts.resolve("用信用卡吃了一顿饭", accounts, 0)
        )
        assertEquals(
            "transfers keep their own path",
            AiRecordLocalPaymentAccounts.Matched(),
            AiRecordLocalPaymentAccounts.resolve("从青松银行信用卡转出 12 元", accounts, 2)
        )
        assertEquals(
            "non-expense records are not resolved from payment wording",
            AiRecordLocalPaymentAccounts.Matched(),
            AiRecordLocalPaymentAccounts.resolve("用青松银行储蓄卡收到工资", accounts, 1)
        )
    }

    @Test
    fun localBankCardMatchingKeepsAmbiguityConflictNegationAndNonPaymentBoundaries() {
        val credit = AiRecordLocalPaymentAccounts.Account(1L, "青松银行", "信用卡")
        val savings = AiRecordLocalPaymentAccounts.Account(2L, "青松银行余额", "储蓄卡")
        val otherCredit = AiRecordLocalPaymentAccounts.Account(3L, "白鹭银行", "信用卡")
        assertEquals(
            "multiple credit cards at the same bank stay unresolved",
            AiRecordLocalPaymentAccounts.Matched(null, true),
            AiRecordLocalPaymentAccounts.resolve(
                "用青松银行信用卡吃了一顿饭",
                listOf(credit, savings, AiRecordLocalPaymentAccounts.Account(4L, "青松银行余额", "信用卡")),
                0
            )
        )
        assertEquals(
            "mentioning a card type that does not match any local card never falls back to another card",
            AiRecordLocalPaymentAccounts.Matched(null, true),
            AiRecordLocalPaymentAccounts.resolve(
                "用青松银行信用卡吃了一顿饭", listOf(savings), 0
            )
        )
        assertEquals(
            "an account in another/unavailable set is not guessed",
            AiRecordLocalPaymentAccounts.Matched(null, true),
            AiRecordLocalPaymentAccounts.resolve(
                "用青松银行信用卡吃了一顿饭", listOf(otherCredit), 0
            )
        )
        assertEquals(
            "two explicit bank cards in one request are ambiguous",
            AiRecordLocalPaymentAccounts.Matched(null, true),
            AiRecordLocalPaymentAccounts.resolve(
                "用青松银行信用卡和白鹭银行信用卡各吃一顿", listOf(credit, savings, otherCredit), 0
            )
        )
        listOf(
            "不是用青松银行信用卡吃饭",
            "别用青松银行信用卡消费",
            "用青松银行信用卡还款",
            "青松银行信用卡年费 12 元",
            "查一下青松银行信用卡消费",
            "用青松银行信用卡转账 12 元"
        ).forEach { text ->
            assertEquals(
                "must not bind for negation/non-payment: $text",
                AiRecordLocalPaymentAccounts.Matched(null, true),
                AiRecordLocalPaymentAccounts.resolve(text, listOf(credit, savings), 0)
            )
        }
    }

    @Test
    fun localBankCardMatchingKeepsSameBankSameTypeProductSuffixCardsUnresolved() {
        val other = "ic_bank_other"
        val primary = AiRecordLocalPaymentAccounts.Account(1L, "青松银行", "信用卡", other)
        val platinum = AiRecordLocalPaymentAccounts.Account(
            2L, "青松银行白金卡", "信用卡", other
        )
        val savings = AiRecordLocalPaymentAccounts.Account(3L, "青松银行余额", "储蓄卡", other)
        val request = "我今天用青松银行信用卡吃了一顿饭，12块钱。"

        assertEquals(
            "a product-suffix card at the same bank and card type keeps the choice unresolved",
            AiRecordLocalPaymentAccounts.Matched(null, true),
            AiRecordLocalPaymentAccounts.resolve(request, listOf(primary, platinum, savings), 0)
        )
        assertEquals(
            "the original unique card-type scenario stays resolved",
            AiRecordLocalPaymentAccounts.Matched(1L, true),
            AiRecordLocalPaymentAccounts.resolve(request, listOf(primary, savings), 0)
        )
        assertEquals(
            "a lone product-suffix card at that bank and card type is still a unique match",
            AiRecordLocalPaymentAccounts.Matched(2L, true),
            AiRecordLocalPaymentAccounts.resolve(request, listOf(platinum, savings), 0)
        )
    }

    @Test
    fun localBankCardMatchingUsesOnlySpecificBankIconsForSameBankGrouping() {
        val other = "ic_bank_other"
        assertEquals(
            "generic other-bank icons must not group different banks as the same bank",
            AiRecordLocalPaymentAccounts.Matched(1L, true),
            AiRecordLocalPaymentAccounts.resolve(
                "用青松银行信用卡吃了一顿饭",
                listOf(
                    AiRecordLocalPaymentAccounts.Account(1L, "青松银行", "信用卡", other),
                    AiRecordLocalPaymentAccounts.Account(2L, "白鹭银行", "信用卡", other)
                ),
                0
            )
        )
        val specific = "ic_bank_icbc"
        assertEquals(
            "one specific bank identity groups another same-bank card as ambiguous",
            AiRecordLocalPaymentAccounts.Matched(null, true),
            AiRecordLocalPaymentAccounts.resolve(
                "用青松银行信用卡吃了一顿饭",
                listOf(
                    AiRecordLocalPaymentAccounts.Account(1L, "青松银行", "信用卡", specific),
                    AiRecordLocalPaymentAccounts.Account(2L, "我的备用卡", "信用卡", specific)
                ),
                0
            )
        )
    }

    @Test
    fun localBankCardMatchingPrefersUniqueDedicatedNameAndRejectsBankOnlyAliases() {
        val specific = "ic_bank_icbc"
        val backup = AiRecordLocalPaymentAccounts.Account(
            1L, "我的备用卡", "信用卡", specific
        )
        val bank = AiRecordLocalPaymentAccounts.Account(2L, "青松银行", "信用卡", specific)
        assertEquals(
            "a unique full account-specific name wins over same-bank expansion",
            AiRecordLocalPaymentAccounts.Matched(1L, true),
            AiRecordLocalPaymentAccounts.resolve(
                "我今天用我的备用卡信用卡吃了一顿饭，12块钱。",
                listOf(backup, bank),
                0
            )
        )
        assertEquals(
            "a pure bank name must not bypass same-bank multi-card protection",
            AiRecordLocalPaymentAccounts.Matched(null, true),
            AiRecordLocalPaymentAccounts.resolve(
                "用青松银行信用卡吃了一顿饭", listOf(backup, bank), 0
            )
        )
        val abbreviation = AiRecordLocalPaymentAccounts.Account(
            3L, "招行", "信用卡", specific
        )
        assertEquals(
            "a bank abbreviation must not bypass same-bank multi-card protection",
            AiRecordLocalPaymentAccounts.Matched(null, true),
            AiRecordLocalPaymentAccounts.resolve(
                "用招行信用卡吃了一顿饭", listOf(abbreviation, bank), 0
            )
        )
    }

    @Test
    fun localBankCardMatchingNeverUsesGenericBankWordAsRootOrSelection() {
        val other = "ic_bank_other"
        val bofa = AiRecordLocalPaymentAccounts.Account(
            1L, "Bank of America", "信用卡", other
        )
        val boc = AiRecordLocalPaymentAccounts.Account(
            2L, "Bank of China", "信用卡", other
        )
        assertEquals(
            AiRecordLocalPaymentAccounts.Matched(1L, true),
            AiRecordLocalPaymentAccounts.resolve(
                "Paid with Bank of America credit card for lunch", listOf(bofa, boc), 0
            )
        )
        assertEquals(
            AiRecordLocalPaymentAccounts.Matched(2L, true),
            AiRecordLocalPaymentAccounts.resolve(
                "Paid with Bank of China credit card for lunch", listOf(bofa, boc), 0
            )
        )
        assertEquals(
            "the generic English word bank must not merge or select a card",
            AiRecordLocalPaymentAccounts.Matched(null, true),
            AiRecordLocalPaymentAccounts.resolve(
                "Paid with bank credit card for lunch", listOf(bofa, boc), 0
            )
        )
        assertEquals(
            "a lone card must not be selected by the generic word bank",
            AiRecordLocalPaymentAccounts.Matched(null, true),
            AiRecordLocalPaymentAccounts.resolve(
                "Paid with bank credit card for lunch", listOf(bofa), 0
            )
        )
        assertEquals(
            "the generic Chinese word 银行 must not select a card",
            AiRecordLocalPaymentAccounts.Matched(null, true),
            AiRecordLocalPaymentAccounts.resolve(
                "用银行信用卡吃了一顿饭",
                listOf(AiRecordLocalPaymentAccounts.Account(3L, "青松银行", "信用卡", other)),
                0
            )
        )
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
