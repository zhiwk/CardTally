package com.example.cardtally.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatisticsPeriodSelectionTest {
    @Test
    fun initialRangeStartsAsAllHistoryUnlessEditingCustom() {
        val explicit = LedgerDateRange("2026-04-01", "2026-04-30")
        for (preset in listOf(
            LedgerPeriodPreset.WEEK,
            LedgerPeriodPreset.MONTH,
            LedgerPeriodPreset.YEAR,
            LedgerPeriodPreset.ALL
        )) {
            assertEquals(
                LedgerDateRange(null, null),
                StatisticsPeriodSelection.initialRange(preset, explicit)
            )
        }
        assertEquals(
            explicit,
            StatisticsPeriodSelection.initialRange(LedgerPeriodPreset.CUSTOM, explicit)
        )
    }

    @Test
    fun resetClearsToAllHistoryWhichCanConfirmAsAll() {
        val cleared = StatisticsPeriodSelection.resetRange()
        assertEquals(LedgerDateRange(null, null), cleared)
        assertTrue(StatisticsPeriodSelection.isAllHistory(cleared))
        assertTrue(StatisticsPeriodSelection.canConfirm(cleared))
        assertEquals(LedgerPeriodPreset.ALL, StatisticsPeriodSelection.confirmedPreset(cleared))
    }

    @Test
    fun singleEndpointCannotConfirmButCompleteRangeBecomesCustom() {
        val startOnly = LedgerDateRange("2026-04-01", null)
        val endOnly = LedgerDateRange(null, "2026-04-30")
        val complete = LedgerDateRange("2026-04-01", "2026-04-30")
        assertFalse(StatisticsPeriodSelection.canConfirm(startOnly))
        assertFalse(StatisticsPeriodSelection.canConfirm(endOnly))
        assertFalse(StatisticsPeriodSelection.canConfirm(LedgerDateRange(" ", "2026-04-30")))
        assertTrue(StatisticsPeriodSelection.canConfirm(complete))
        assertEquals(LedgerPeriodPreset.CUSTOM, StatisticsPeriodSelection.confirmedPreset(complete))
    }

    @Test
    fun selectingDatesStartsNewRangeAndNormalizesWhenCompleted() {
        val first = StatisticsPeriodSelection.selectDate(null, null, "2026-05-10")
        assertEquals(LedgerDateRange("2026-05-10", null), first)

        val ordered = StatisticsPeriodSelection.selectDate(first.startDate, first.endDate, "2026-05-01")
        assertEquals(LedgerDateRange("2026-05-01", "2026-05-10"), ordered)

        val restarted = StatisticsPeriodSelection.selectDate(ordered.startDate, ordered.endDate, "2026-06-01")
        assertEquals(LedgerDateRange("2026-06-01", null), restarted)
    }
}
