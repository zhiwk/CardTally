package com.example.cardtally.util

/** Pure rules for the statistics custom-period picker. */
object StatisticsPeriodSelection {
    /**
     * Opening from an existing custom range edits that range. Every other preset starts as an
     * unrestricted all-history draft, matching Reset and the old custom action's semantics.
     */
    fun initialRange(currentPreset: LedgerPeriodPreset, currentRange: LedgerDateRange): LedgerDateRange =
        if (currentPreset == LedgerPeriodPreset.CUSTOM) {
            LedgerDateRange(currentRange.startDate, currentRange.endDate)
        } else {
            LedgerDateRange(null, null)
        }

    fun resetRange(): LedgerDateRange = LedgerDateRange(null, null)

    fun selectDate(startDate: String?, endDate: String?, date: String): LedgerDateRange =
        if (startDate == null || endDate != null) {
            LedgerDateRange(date, null)
        } else {
            LedgerPeriodHelper.normalizeRange(startDate, date)
        }

    fun isAllHistory(range: LedgerDateRange): Boolean =
        range.startDate == null && range.endDate == null

    fun canConfirm(range: LedgerDateRange): Boolean =
        isAllHistory(range) ||
            (!range.startDate.isNullOrBlank() && !range.endDate.isNullOrBlank())

    fun confirmedPreset(range: LedgerDateRange): LedgerPeriodPreset =
        if (isAllHistory(range)) LedgerPeriodPreset.ALL else LedgerPeriodPreset.CUSTOM
}
