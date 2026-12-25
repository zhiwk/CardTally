package com.example.cardtally.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRecordAnalysisTest {
    private fun request(
        operation: String = "highest",
        measure: String = "amount",
        recordType: Int? = 0,
        extra: String = ""
    ): JSONObject = JSONObject()
        .put("operation", operation)
        .put("measure", measure)
        .put("start_date", "2026-12-01")
        .put("end_date", "2026-12-24")
        .apply {
            recordType?.let { put("record_type", it) }
            if (extra.isNotBlank()) {
                val extras = JSONObject("{" + extra.removePrefix(",") + "}")
                extras.keys().forEach { key -> put(key, extras.get(key)) }
            }
        }

    @Test fun parse_acceptsFenSafeLeafScopesAndInclusiveDates() {
        val parsed = AiRecordAnalysis.parse(
            request(extra = ",\"category_ids\":[4,8],\"amount_min\":\"0.01\",\"amount_max\":\"99.99\"")
        )
        assertEquals(listOf(4L, 8L), parsed.categoryIds)
        assertEquals(1L, parsed.minAmountMinor)
        assertEquals(9_999L, parsed.maxAmountMinor)
        assertEquals("2026-12-01", parsed.startDate)
        assertEquals("2026-12-24", parsed.endDate)
    }

    @Test fun parse_requiresTypeForAmountAndConstrainFeesToTransfers() {
        assertThrows(IllegalArgumentException::class.java) {
            AiRecordAnalysis.parse(request(recordType = null))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AiRecordAnalysis.parse(request(measure = "transfer_fee", recordType = 0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AiRecordAnalysis.parse(request(measure = "spending_total", recordType = 1))
        }
    }

    @Test fun parse_rejectsInvalidDatesIntervalsAndMoneyBounds() {
        assertThrows(IllegalArgumentException::class.java) {
            AiRecordAnalysis.parse(JSONObject(
                """{"operation":"sum","measure":"amount","record_type":0,"start_date":"2026-02-29","end_date":"2026-03-01"}"""
            ))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AiRecordAnalysis.parse(request(extra = ",\"amount_min\":\"1.001\""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AiRecordAnalysis.parse(request(extra = ",\"amount_min\":\"5.00\",\"amount_max\":\"4.99\""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AiRecordAnalysis.parse(request(extra = ",\"extra_sql\":\"select 1\""))
        }
    }

    @Test fun parse_requiresTwoBoundedPeriodsAndLimitsRankingResults() {
        assertThrows(IllegalArgumentException::class.java) {
            AiRecordAnalysis.parse(request(operation = "compare_periods"))
        }
        val compare = JSONObject(
            """{"operation":"compare_periods","measure":"spending_total","start_date":"2026-12-01","end_date":"2026-12-24","compare_start_date":"2026-11-01","compare_end_date":"2026-11-30"}"""
        )
        assertEquals("2026-11-01", AiRecordAnalysis.parse(compare).compareStartDate)
        assertThrows(IllegalArgumentException::class.java) {
            AiRecordAnalysis.parse(request(operation = "top_n", extra = ",\"limit\":101"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AiRecordAnalysis.parse(request(extra = ",\"category_ids\":[0]"))
        }
    }

    @Test fun localIntentPinsCommonEnglishChineseMetricPeriodAndTopCount() {
        val meal = AiRecordAnalysis.deriveUserIntent("这个月吃得最贵的一顿饭", "2026-12-24")
        assertEquals("highest", meal?.operation)
        assertEquals("amount", meal?.measure)
        assertEquals(0, meal?.recordType)
        assertEquals("2026-12-01", meal?.startDate)
        assertEquals("2026-12-24", meal?.endDate)

        val priciest = AiRecordAnalysis.deriveUserIntent("priciest lunch this month", "2026-12-24")
        assertEquals("highest", priciest?.operation)
        assertEquals("amount", priciest?.measure)
        assertEquals(0, priciest?.recordType)

        val top = AiRecordAnalysis.deriveUserIntent("top 5 expenses last month", "2026-12-24")
        assertEquals("top_n", top?.operation)
        assertEquals(5, top?.limit)
        assertEquals("2026-11-01", top?.startDate)
        assertEquals("2026-11-30", top?.endDate)

        val total = AiRecordAnalysis.deriveUserIntent("total spending this month", "2026-12-24")
        assertEquals("sum", total?.operation)
        assertEquals("spending_total", total?.measure)
        assertEquals("2026-12-01", total?.startDate)
        assertEquals("2026-12-24", total?.endDate)
        assertEquals(null, AiRecordAnalysis.deriveUserIntent("average spending this month", "2026-12-24"))
        assertEquals("average_per_record", AiRecordAnalysis.deriveUserIntent(
            "average per transaction this month", "2026-12-24"
        )?.operation)
        assertEquals("average_per_calendar_day", AiRecordAnalysis.deriveUserIntent(
            "daily average spending this month", "2026-12-24"
        )?.operation)
        assertEquals("2026-12-23", AiRecordAnalysis.deriveUserIntent(
            "biggest spend yesterday", "2026-12-24"
        )?.startDate)
        assertEquals(null, AiRecordAnalysis.deriveUserIntent(
            "most expensive of all time", "2026-12-24"
        ))
    }

    @Test fun localIntentComparisonPeriodsAndAmbiguousRequest_areConstrainedOrRejected() {
        val comparison = AiRecordAnalysis.deriveUserIntent(
            "比较本月和上月支出", "2026-12-24"
        )
        assertEquals("compare_periods", comparison?.operation)
        assertEquals("2026-12-01", comparison?.startDate)
        assertEquals("2026-11-01", comparison?.compareStartDate)
        assertEquals("2026-11-24", comparison?.compareEndDate)
        assertEquals(null, AiRecordAnalysis.deriveUserIntent("compare some periods", "2026-12-24"))
        assertEquals(null, AiRecordAnalysis.deriveUserIntent("top 500 expenses", "2026-12-24"))
    }

    @Test fun rankingQuestionSynonymsShareTheStructuredGateAndMissingPeriodClarifies() {
        val missingPeriodRankings = listOf(
            "Which bill was the biggest?",
            "Which transaction was the smallest?",
            "哪张账单花费最多？",
            "哪笔交易金额最小？"
        )
        missingPeriodRankings.forEach { request ->
            assertTrue("$request uses the structured tool gate",
                AiRecordAdvice.requiresStructuredQuery(request))
            assertNull("$request must clarify instead of paging rows",
                AiRecordAnalysis.deriveUserIntent(request, "2026-12-24"))
        }
        assertEquals(
            "highest",
            AiRecordAnalysis.deriveUserIntent(
                "Which bill was the biggest this month?", "2026-12-24"
            )?.operation
        )
        assertEquals(
            "highest",
            AiRecordAnalysis.deriveUserIntent(
                "本月哪张账单花费最多？", "2026-12-24"
            )?.operation
        )
        assertEquals(
            "lowest",
            AiRecordAnalysis.deriveUserIntent(
                "Which transaction was the smallest last month?", "2026-12-24"
            )?.operation
        )
        assertEquals(
            "lowest",
            AiRecordAnalysis.deriveUserIntent(
                "上月哪笔交易金额最小？", "2026-12-24"
            )?.operation
        )
        assertFalse(AiRecordAdvice.requiresStructuredQuery("列出最近 5 笔账单明细"))
    }

    @Test fun mealCategoryScopeUsesEveryLocalLeafAndOnlyAddsDrinksOrSnacksWhenAsked() {
        val completePaths = mapOf(
            2L to "Food / Dining",
            3L to "Food / Beverages",
            4L to "Food / Snacks",
            5L to "Transport / Bus"
        )
        val meal = AiRecordAnalysis.resolveMealCategoryScope(
            completePaths, "priciest lunch this month"
        )
        assertEquals(listOf(2L), meal.ids)
        assertEquals(listOf("Food / Dining"), meal.paths)
        val merchantSuggestion = AiRecordAnalysis.localCategoryRecommendationScope(
            completePaths, "今天在沙县小吃买药"
        )
        assertEquals("only the actual local dining leaf is suggested for the merchant",
            listOf(2L), merchantSuggestion.ids)

        val mealAndSnacks = AiRecordAnalysis.resolveMealCategoryScope(
            completePaths, "最贵的一顿饭，饮料和零食也算"
        )
        assertEquals(listOf(2L, 3L, 4L), mealAndSnacks.ids)
        val mealExcludingSnacks = AiRecordAnalysis.resolveMealCategoryScope(
            completePaths, "最贵的一顿饭，不包括饮料和零食"
        )
        assertEquals(listOf(2L), mealExcludingSnacks.ids)

        val drinksOnly = AiRecordAnalysis.resolveMealCategoryScope(
            completePaths, "本月饮料花费最多的一次"
        )
        assertEquals(listOf(3L), drinksOnly.ids)
        val merchant = AiRecordAnalysis.localCategoryRecommendationScope(
            completePaths, "今天在沙县小吃买药"
        )
        assertEquals(listOf(2L), merchant.ids)
        val merchantDrink = AiRecordAnalysis.localCategoryRecommendationScope(
            completePaths, "今天在沙县小吃买瓶饮料"
        )
        assertEquals("the explicit product category outranks the restaurant merchant",
            listOf(3L), merchantDrink.ids)
        assertEquals("an explicit snack purchase outranks the merchant label", listOf(4L),
            AiRecordAnalysis.localCategoryRecommendationScope(
                completePaths, "今天在沙县小吃买零食"
            ).ids)
        assertEquals("小吃 in the merchant name is not a snack purchase", listOf(2L),
            AiRecordAnalysis.localCategoryRecommendationScope(
                completePaths, "今天在沙县小吃消费"
            ).ids)
        assertTrue("a negated product category must not fall back to the merchant meal category",
            AiRecordAnalysis.localCategoryRecommendationScope(
                completePaths, "今天在沙县小吃买饮料，但不要算饮料"
            ).ids.isEmpty())
        assertEquals("multiple explicit product categories remain candidates, not one choice",
            listOf(3L, 4L),
            AiRecordAnalysis.localCategoryRecommendationScope(
                completePaths, "今天在沙县小吃买饮料和零食"
            ).ids)
        val diningAndDinner = AiRecordAnalysis.localCategoryRecommendationScope(
            completePaths + (7L to "Food / Dinner"), "今天在沙县小吃买药"
        )
        assertEquals("merchant semantics keep every reasonable local meal leaf ambiguous",
            listOf(2L, 7L), diningAndDinner.ids)
        assertTrue(AiRecordAnalysis.localCategoryRecommendationScope(
            mapOf(8L to "Food / 外卖"), "今天在沙县小吃买药"
        ).ids.isEmpty())
        val ambiguousMerchant = AiRecordAnalysis.localCategoryRecommendationScope(
            completePaths + (6L to "Food / Restaurant"), "today at 沙县小吃 bought medicine"
        )
        assertEquals(listOf(2L, 6L), ambiguousMerchant.ids)
    }

    @Test fun visionCategoryHintsRankLocalRetailLeavesWithoutDefaultDiningOrExternalIds() {
        val paths = mapOf(
            1L to "日用购物/日用百货",
            2L to "购物/食品",
            3L to "餐饮食品/餐饮",
            4L to "交通出行/公交"
        )
        val rice = AiRecordAnalysis.localVisionCategoryRecommendationScope(
            paths, "包装大米", "餐饮美食"
        )
        assertTrue("retail food should rank local shopping/daily leaves",
            rice.ids.containsAll(listOf(1L, 2L)))
        assertFalse("packaged rice must not default to dining", 3L in rice.ids)
        assertFalse(4L in rice.ids)
        assertTrue(rice.ids.first() in listOf(1L, 2L))
        listOf(
            "袋装饼干", "瓶装饮料", "超市买的速冻食品", "粮油调味",
            "bagged rice", "supermarket snacks"
        ).forEach { product ->
            val scope = AiRecordAnalysis.localVisionCategoryRecommendationScope(
                paths, product, "餐饮美食"
            )
            assertTrue("$product should match local shopping leaves",
                scope.ids.containsAll(listOf(1L, 2L)))
            assertFalse("$product must not promote dining from a platform hint",
                3L in scope.ids)
        }
        assertTrue("cooked food can tend toward dining",
            3L in AiRecordAnalysis.localVisionCategoryRecommendationScope(
                paths, "熟食", "餐饮美食"
            ).ids)
        val cookedWithWrongPlatformHint = AiRecordAnalysis.localVisionCategoryRecommendationScope(
            paths, "熟食", "购物"
        )
        assertTrue("cooked food description stays dining even with a shopping hint",
            3L in cookedWithWrongPlatformHint.ids)
        assertFalse("platform default shopping hint must not add retail for cooked food",
            cookedWithWrongPlatformHint.ids.any { it in listOf(1L, 2L) })
        assertTrue("no local retail match must not fall back to dining",
            AiRecordAnalysis.localVisionCategoryRecommendationScope(
                mapOf(3L to "餐饮食品/餐饮"), "包装大米", "餐饮美食"
            ).ids.isEmpty())
        assertTrue("other generic hints only return actual local paths",
            4L in AiRecordAnalysis.localVisionCategoryRecommendationScope(
                paths, "", "交通出行"
            ).ids)
        val customFoodLeaves = mapOf(
            11L to "食品/方便面",
            12L to "食品/牛奶",
            13L to "食品/薯片",
            14L to "食品/速食",
            15L to "食品/麦片",
            16L to "食品/坚果",
            3L to "餐饮食品/餐饮"
        )
        listOf(
            11L to "方便面", 12L to "牛奶", 13L to "薯片",
            14L to "速食", 15L to "麦片", 16L to "坚果"
        ).forEach { (expectedId, product) ->
            val scope = AiRecordAnalysis.localVisionCategoryRecommendationScope(
                customFoodLeaves, product, "餐饮美食"
            )
            assertEquals("direct local leaf match for $product",
                listOf(expectedId), scope.ids)
            assertFalse(3L in scope.ids)
        }
        assertTrue("generic packaged description must not fabricate an unrelated custom leaf",
            AiRecordAnalysis.localVisionCategoryRecommendationScope(
                mapOf(11L to "食品/方便面"), "包装大米", "餐饮美食"
            ).ids.isEmpty())
    }

    @Test fun v3MealAndPaperKeywordsResolveOnlyToLocalCurrentOrLegacyLeaves() {
        val paths = mapOf(
            1L to "餐饮食品/正餐",
            2L to "日用购物/日用百货",
            3L to "日用购物/纸品",
            4L to "餐饮食品/零食饮品"
        )
        assertEquals(listOf(1L), AiRecordAnalysis.resolveMealCategoryScope(paths, "本月正餐花了多少").ids)
        val paper = AiRecordAnalysis.localVisionCategoryRecommendationScope(paths, "买了纸巾", null)
        assertEquals(listOf(2L, 3L), paper.ids.sorted())
        assertFalse(1L in paper.ids)
        assertFalse(4L in paper.ids)
    }

    @Test fun coreMealExclusionsAreClarifiedInsteadOfInvertedIntoMealOnlyScope() {
        assertNull(AiRecordAnalysis.deriveUserIntent(
            "本月餐饮以外支出总额", "2026-12-24"
        ))
        assertNull(AiRecordAnalysis.deriveUserIntent(
            "total expenses this month without dining", "2026-12-24"
        ))
        assertNull(AiRecordAnalysis.deriveUserIntent(
            "expenses this month excluding dining", "2026-12-24"
        ))
        assertNull(AiRecordAnalysis.deriveUserIntent(
            "本月除餐饮外支出总额", "2026-12-24"
        ))
        assertThrows(IllegalArgumentException::class.java) {
            AiRecordAnalysis.resolveMealCategoryScope(
                mapOf(1L to "Food / Dining", 2L to "Transport / Bus"),
                "本月餐饮以外支出总额"
            )
        }
        assertTrue(
            AiRecordAnalysis.localCategoryRecommendationScope(
                mapOf(1L to "Food / Dining"), "我在沙县小吃消费，但不含餐饮"
            ).ids.isEmpty()
        )
    }
}
