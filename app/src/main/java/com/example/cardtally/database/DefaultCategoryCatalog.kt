package com.example.cardtally.database

/** Name-independent current catalog facade; update only when moving to a new catalog version. */
internal object DefaultCategoryCatalog {
    data class Entry(val type: Int, val parent: String?, val name: String, val icon: String, val sortOrder: Int) {
        val pathKey: String get() = "$type|${parent.orEmpty()}|$name"
    }
    val entries: List<Entry> = CategoryCatalogV3.entries
}
