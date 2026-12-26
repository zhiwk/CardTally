package com.example.cardtally.util

import com.example.cardtally.model.AssetBalanceEvent
import com.example.cardtally.model.AssetHistoryEntry
import com.example.cardtally.model.Record
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AssetHistoryRefreshTest {
    @Test
    fun entryKeysDistinguishBillAndBalanceRows() {
        val bill = AssetHistoryEntry.Bill(Record(id = 7, date = "2026-11-01"))
        val balance = AssetHistoryEntry.Balance(balance(id = 7))
        assertEquals("bill:7", AssetHistoryRefresh.entryKey(bill))
        assertEquals("balance:7", AssetHistoryRefresh.entryKey(balance))
    }

    @Test
    fun dedupeRemovesRepeatedEntriesButPreservesOrder() {
        val firstBill = AssetHistoryEntry.Bill(Record(id = 1, date = "2026-11-02"))
        val balanceRow = AssetHistoryEntry.Balance(balance(id = 2, date = "2026-11-02"))
        val duplicateBill = AssetHistoryEntry.Bill(Record(id = 1, date = "2026-11-02", amount = 9.0))
        val secondBill = AssetHistoryEntry.Bill(Record(id = 3, date = "2026-11-01"))
        val deduped = AssetHistoryRefresh.dedupeEntries(
            listOf(firstBill, balanceRow, duplicateBill, secondBill, balanceRow)
        )
        assertEquals(listOf(firstBill, balanceRow, secondBill), deduped)
    }

    @Test
    fun restorePositionFindsTheSameEntryAfterRefresh() {
        val keys = listOf(null, "bill:9", "bill:7", null, "balance:3")
        val anchor = AssetHistoryScrollAnchor("bill:7", fallbackPosition = 2, offset = -14)
        assertEquals(2 to -14, AssetHistoryRefresh.restorePosition(keys, keys.size, anchor))
    }

    @Test
    fun deletedAnchorFallsBackToClampedNearbyRow() {
        val keys = listOf(null, "bill:9", "bill:7", null)
        val deleted = AssetHistoryScrollAnchor("bill:404", fallbackPosition = 99, offset = 6)
        assertEquals(3 to 6, AssetHistoryRefresh.restorePosition(keys, keys.size, deleted))
        val missingSmall = AssetHistoryScrollAnchor("bill:404", fallbackPosition = -2, offset = 3)
        assertEquals(0 to 3, AssetHistoryRefresh.restorePosition(keys, keys.size, missingSmall))
        assertNull(AssetHistoryRefresh.restorePosition(emptyList(), 0, deleted))
        assertNull(AssetHistoryRefresh.restorePosition(keys, keys.size, null))
    }

    @Test
    fun captureKeepsNormalLaidOutEntryAnchorWithPositiveOffset() {
        val keys = listOf(null, null, "bill:5")
        val anchor = AssetHistoryRefresh.captureScrollAnchor(
            firstVisiblePosition = 0,
            rowEntryKeys = keys,
            rowTopAt = { position -> when (position) { 0 -> 0; 1 -> 336; 2 -> 420; else -> null } },
            paddingTop = 0
        )
        assertEquals(AssetHistoryScrollAnchor("bill:5", fallbackPosition = 2, offset = 420), anchor)
    }

    @Test
    fun captureUsesVisibleHeaderWhenFirstEntryIsNotLaidOut() {
        val keys = listOf(null, null, "bill:5")
        val anchor = AssetHistoryRefresh.captureScrollAnchor(
            firstVisiblePosition = 0,
            rowEntryKeys = keys,
            rowTopAt = { position -> when (position) { 0 -> -24; 1 -> 336; else -> null } },
            paddingTop = 0
        )
        assertEquals(AssetHistoryScrollAnchor(null, fallbackPosition = 0, offset = -24), anchor)
    }

    @Test
    fun captureOnEmptyHistoryResetsAnchorToZero() {
        val anchor = AssetHistoryRefresh.captureScrollAnchor(
            firstVisiblePosition = 0,
            rowEntryKeys = listOf(null),
            rowTopAt = { 180 },
            paddingTop = 0
        )
        assertEquals(AssetHistoryScrollAnchor(null, fallbackPosition = 0, offset = 0), anchor)
    }

    @Test
    fun restoreEmptyHistoryResetsToTopZero() {
        val positiveBillOffset = AssetHistoryScrollAnchor("bill:5", fallbackPosition = 2, offset = 420)
        assertEquals(0 to 0, AssetHistoryRefresh.restorePosition(listOf(null), 1, positiveBillOffset))
        assertEquals(0 to 0, AssetHistoryRefresh.restorePosition(listOf(null), 1, null))
        val headerAnchor = AssetHistoryScrollAnchor(null, fallbackPosition = 0, offset = -24)
        assertEquals(0 to -24, AssetHistoryRefresh.restorePosition(listOf(null, null, "bill:5"), 3, headerAnchor))
    }

    @Test
    fun restoreKeepsPreviouslyLoadedPageCountWithFirstPageFloor() {
        assertEquals(1, AssetHistoryRefresh.pageCountToRestore(0))
        assertEquals(1, AssetHistoryRefresh.pageCountToRestore(-3))
        assertEquals(3, AssetHistoryRefresh.pageCountToRestore(3))
    }

    private fun balance(id: Long, date: String = "2026-11-01") = AssetBalanceEvent(
        id = id,
        assetId = 1,
        kind = AssetBalanceEvent.ADJUSTMENT,
        date = date,
        createdAt = 1,
        balanceBeforeMinor = 10_000,
        balanceAfterMinor = 20_000
    )
}
