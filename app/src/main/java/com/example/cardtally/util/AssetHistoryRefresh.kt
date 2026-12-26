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

    fun captureScrollAnchor(
        firstVisiblePosition: Int,
        rowEntryKeys: List<String?>,
        rowTopAt: (Int) -> Int?,
        paddingTop: Int = 0
    ): AssetHistoryScrollAnchor? {
        if (firstVisiblePosition < 0 || rowEntryKeys.isEmpty()) return null
        if (rowEntryKeys.none { it != null }) {
            return AssetHistoryScrollAnchor(entryKey = null, fallbackPosition = 0, offset = 0)
        }
        val start = firstVisiblePosition.coerceIn(0, rowEntryKeys.lastIndex)
        var entryPosition = start
        while (entryPosition < rowEntryKeys.size && rowEntryKeys[entryPosition] == null) {
            entryPosition++
        }
        if (entryPosition < rowEntryKeys.size) {
            rowTopAt(entryPosition)?.let { top ->
                return AssetHistoryScrollAnchor(
                    entryKey = rowEntryKeys[entryPosition],
                    fallbackPosition = entryPosition,
                    offset = top - paddingTop
                )
            }
        }
        val top = rowTopAt(start)
        return AssetHistoryScrollAnchor(
            entryKey = rowEntryKeys[start],
            fallbackPosition = start,
            offset = if (top != null) top - paddingTop else 0
        )
    }

    fun restorePosition(
        rowEntryKeys: List<String?>,
        rowCount: Int,
        anchor: AssetHistoryScrollAnchor?
    ): Pair<Int, Int>? {
        if (rowCount <= 0) return null
        if (rowEntryKeys.none { it != null }) return 0 to 0
        if (anchor == null) return null
        val key = anchor.entryKey
        if (key != null) {
            val index = rowEntryKeys.indexOf(key)
            if (index >= 0) return index to anchor.offset
        }
        val fallback = anchor.fallbackPosition.coerceIn(0, rowCount - 1)
        return fallback to anchor.offset
    }
}
