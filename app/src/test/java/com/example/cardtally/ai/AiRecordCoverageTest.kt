package com.example.cardtally.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRecordCoverageTest {
    private fun scope(
        start: String? = null, end: String? = null, keyword: String? = null,
        categoryId: Long? = null, after: String? = null
    ) = AiRecordCoverage.Scope(start, end, keyword, categoryId, after)

    private fun page(scope: AiRecordCoverage.Scope, next: AiRecordCoverage.Scope? = null) =
        AiRecordCoverage.Page(scope, next)

    @Test
    fun explicitPeriodNeedsAllPagesOfAnUnfilteredFullRangeQuery() {
        val period = AiRecordCoverage.Period("2026-12-01", "2026-12-15")
        val root = scope("2026-12-01", "2026-12-15")
        val second = root.copy(after = "2026-12-10|0|20")

        assertTrue(AiRecordCoverage.assess(period, listOf(page(root, second))).partial)
        assertFalse(AiRecordCoverage.assess(period, listOf(page(root, second), page(second))).partial)
    }

    @Test
    fun finishingNarrowOrFilteredQueryDoesNotCoverExplicitPeriod() {
        val period = AiRecordCoverage.Period("2026-12-01", "2026-12-15")
        listOf(
            scope("2026-12-01", "2026-12-10"),
            scope("2026-12-01", "2026-12-15", categoryId = 7),
            scope("2026-12-01", "2026-12-15", keyword = "咖啡"),
            scope("2026-12-01", "2026-12-15", keyword = "咖啡", categoryId = 7)
        ).forEach { narrower ->
            val assessment = AiRecordCoverage.assess(period, listOf(page(narrower)))
            assertTrue("$narrower should be partial", assessment.partial)
            assertTrue(assessment.chainsComplete)
            assertFalse(assessment.coversRequested)
        }
    }

    @Test
    fun contiguousCompleteDateSlicesCanCoverPeriodButGapsCannot() {
        val period = AiRecordCoverage.Period("2026-12-01", "2026-12-15")
        val first = scope("2026-12-01", "2026-12-10")
        val second = scope("2026-12-11", "2026-12-15")
        assertFalse(AiRecordCoverage.assess(period, listOf(page(first), page(second))).partial)

        val gap = scope("2026-12-12", "2026-12-15")
        assertTrue(AiRecordCoverage.assess(period, listOf(page(first), page(gap))).partial)
    }

    @Test
    fun ownQueryCompletionIsDistinctFromRequestedPeriodCoverage() {
        val category = scope("2026-12-01", "2026-12-10", categoryId = 7)
        val next = category.copy(after = "cursor")
        assertFalse(AiRecordCoverage.assess(null, listOf(page(category, next), page(next))).partial)
        assertTrue(AiRecordCoverage.assess(null, listOf(page(category, next))).partial)
    }

    @Test
    fun changedCategoryFilterOrLostCursorOnLaterPageCannotComplete() {
        val root = scope("2026-12-01", "2026-12-15", categoryId = 7)
        val next = root.copy(after = "cursor")
        val droppedCategory = next.copy(categoryId = null)
        val droppedKeywordRoot = scope("2026-12-01", "2026-12-15", keyword = "咖啡")
        val expectedNext = droppedKeywordRoot.copy(after = "cursor")
        val actualNext = expectedNext.copy(keyword = null)
        assertTrue(AiRecordCoverage.assess(null, listOf(page(root, next), page(droppedCategory))).partial)
        assertTrue(AiRecordCoverage.assess(null, listOf(page(droppedKeywordRoot, expectedNext),
            page(actualNext))).partial)
        assertTrue(AiRecordCoverage.assess(null, listOf(page(next))).partial)
    }

    @Test
    fun requestedPeriodReadsDeterministicChineseAndEnglishPhrases() {
        val today = "2026-12-15"
        assertEquals(AiRecordCoverage.Period("2026-12-01", "2026-12-15"),
            AiRecordCoverage.requestedPeriod("帮我分析本月消费，给出建议", today))
        assertEquals(AiRecordCoverage.Period("2026-12-01", "2026-12-15"),
            AiRecordCoverage.requestedPeriod("本月花得有点多，能帮我省点钱吗", today))
        assertEquals(AiRecordCoverage.Period("2026-11-01", "2026-11-30"),
            AiRecordCoverage.requestedPeriod("Review last month spending and give advice", today))
        assertEquals(AiRecordCoverage.Period("2026-12-01", "2026-12-10"),
            AiRecordCoverage.requestedPeriod("看看 2026-12-01 到 2026-12-10 的消费并给建议", today))
        assertEquals(AiRecordCoverage.Period("2026-12-01", "2026-12-31"),
            AiRecordCoverage.requestedPeriod("分析 2026-12 的消费", today))
        assertNull(AiRecordCoverage.requestedPeriod("分析消费", today))
        assertNull(AiRecordCoverage.requestedPeriod("对比本月和上个月消费", today))
        assertNull(AiRecordCoverage.requestedPeriod("分析 2026-12-15 消费", today))
    }

    @Test
    fun relativeYearMonthAndTodayBasesResolveBeforeWholeYear() {
        val today = "2026-12-15"
        assertEquals(listOf(AiRecordCoverage.Period("2025-12-01", "2025-12-31")),
            AiRecordCoverage.requestedPeriods("分析去年12月的消费", today))
        assertEquals(listOf(AiRecordCoverage.Period("2026-12-01", "2026-12-31")),
            AiRecordCoverage.requestedPeriods("分析今年12月的消费", today))
        assertEquals(listOf(AiRecordCoverage.Period("2025-12-01", "2025-12-31")),
            AiRecordCoverage.requestedPeriods("Review December last year spending", today))
        assertEquals(listOf(AiRecordCoverage.Period("2026-12-01", "2026-12-31")),
            AiRecordCoverage.requestedPeriods("Review December this year spending", today))
        assertEquals(listOf(AiRecordCoverage.Period("2025-01-01", "2025-12-31")),
            AiRecordCoverage.requestedPeriods("分析去年消费", today))
        assertEquals(listOf(AiRecordCoverage.Period("2026-01-01", "2026-12-15")),
            AiRecordCoverage.requestedPeriods("分析本年消费", today))
        assertEquals(listOf(AiRecordCoverage.Period(today, today)),
            AiRecordCoverage.requestedPeriods("看看今天消费并给出建议", today))
    }

    @Test
    fun multipleExplicitPeriodsAreAllReturnedAndMustAllBeCovered() {
        val today = "2026-12-15"
        val periods = AiRecordCoverage.requestedPeriods("对比2026-11和2026-12的消费，给点建议", today)
        assertEquals(listOf(
            AiRecordCoverage.Period("2026-11-01", "2026-11-30"),
            AiRecordCoverage.Period("2026-12-01", "2026-12-31")
        ), periods)
        val novemberOnly = AiRecordCoverage.assess(periods, listOf(page(scope("2026-11-01", "2026-11-30"))))
        assertTrue(novemberOnly.partial)
        assertFalse(novemberOnly.coversRequested)
        assertTrue(AiRecordCoverage.assess(periods, listOf(page(scope("2026-12-01", "2026-12-31")))).partial)
        assertFalse(AiRecordCoverage.assess(periods, listOf(page(scope("2026-11-01", "2026-12-31")))).partial)
        assertFalse(AiRecordCoverage.assess(periods, listOf(
            page(scope("2026-11-01", "2026-11-30")),
            page(scope("2026-12-01", "2026-12-31"))
        )).partial)
        assertEquals(periods, AiRecordCoverage.requestedPeriods("对比2026年11月和12月的消费", today))
        assertEquals(periods, AiRecordCoverage.requestedPeriods("Compare November and December 2026 spending", today))
        assertEquals(listOf(
            AiRecordCoverage.Period("2025-11-01", "2025-11-30"),
            AiRecordCoverage.Period("2026-01-01", "2026-01-31")
        ), AiRecordCoverage.requestedPeriods("Compare November 2025 and January 2026 spending", today))
    }

    @Test
    fun explicitDateRangesAcceptHyphenAndCrossYearAndRelativeYearDayRanges() {
        val today = "2026-12-15"
        assertEquals(listOf(AiRecordCoverage.Period("2026-12-01", "2026-12-15")),
            AiRecordCoverage.requestedPeriods("看看2026-12-01 - 2026-12-15的消费并给建议", today))
        assertEquals(listOf(AiRecordCoverage.Period("2026-12-01", "2026-12-15")),
            AiRecordCoverage.requestedPeriods("analyze 2026-12-01-2026-12-15 spending", today))
        assertEquals(listOf(AiRecordCoverage.Period("2025-11-01", "2026-01-31")),
            AiRecordCoverage.requestedPeriods("分析2025年11月至2026年1月消费", today))
        assertEquals(listOf(AiRecordCoverage.Period("2025-11-01", "2026-01-31")),
            AiRecordCoverage.requestedPeriods("分析2025-11至2026-01消费", today))
        assertEquals(listOf(AiRecordCoverage.Period("2025-12-01", "2025-12-15")),
            AiRecordCoverage.requestedPeriods("分析去年12月1日到12月15日消费", today))
        assertEquals(listOf(AiRecordCoverage.Period("2026-01-15", "2026-02-05")),
            AiRecordCoverage.requestedPeriods("分析今年1月15日到2月5日消费", today))
        assertEquals(listOf(AiRecordCoverage.Period("2025-12-01", "2025-12-15")),
            AiRecordCoverage.requestedPeriods("December 1-15 last year spending review", today))
    }

    @Test
    fun amountsSingleDaysAndTimestampsAreNotIntervals() {
        val today = "2026-12-15"
        listOf(
            "这笔100-200元的消费怎么样",
            "分析2026-12-15消费",
            "分析2026年12月15日消费",
            "分析2025年12月1日消费",
            "分析12月15日消费",
            "2026-12-15 12:30:45 这笔消费怎么样",
            "2026-12-15T12:30:00Z this spending review",
            "December 15, 2026 spending review",
            "分析昨天花了100到200元"
        ).forEach { request ->
            assertTrue(request, AiRecordCoverage.requestedPeriods(request, today).isEmpty())
        }
    }
}
