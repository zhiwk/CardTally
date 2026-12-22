package com.example.cardtally.util

import com.example.cardtally.model.AssetHistoryEntry

data class AssetHistoryScrollAnchor(
    val entryKey: String?,
    val fallbackPosition: Int,
    val offset: Int
)

/** Pure list refresh rules for restoring asset history after detail/edit/delete. */
object AssetHistoryRefresh {
    fun entryKey(entry: AssetHistoryEntry): String = when (entry) {
        is AssetHistoryEntry.Bill -> "bill:${entry.record.id}"
        is AssetHistoryEntry.Balance -> "balance:${entry.event.id}"
    }

    fun dedupeEntries(entries: List<AssetHistoryEntry>): List<AssetHistoryEntry> {
        val seen = HashSet<String>()
        return entries.filter { seen.add(entryKey(it)) }
    }

    fun pageCountToRestore(previousLoadedPages: Int): Int = previousLoadedPages.coerceAtLeast(1)

    fun restorePosition(
        rowEntryKeys: List<String?>,
        rowCount: Int,
        anchor: AssetHistoryScrollAnchor?
    ): Pair<Int, Int>? {
        if (anchor == null || rowCount <= 0) return null
        val key = anchor.entryKey
        if (key != null) {
            val index = rowEntryKeys.indexOf(key)
            if (index >= 0) return index to anchor.offset
        }
        val fallback = anchor.fallbackPosition.coerceIn(0, rowCount - 1)
        return fallback to anchor.offset
    }
}
