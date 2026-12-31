package com.example.cardtally

import com.example.cardtally.model.Asset
import com.example.cardtally.model.Category
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchDisplayCatalogTest {
    @Test
    fun catalogResolvesCategoryPathsIconsAndArchivedAssetNames() {
        val catalog = SearchDisplayCatalog.from(
            categories = listOf(
                Category(id = 1, name = "生活", icon = "tabler_home"),
                Category(id = 2, name = "餐饮", parentId = 1, icon = "tabler_tools_kitchen_2")
            ),
            assets = listOf(
                Asset(id = 10, name = "日常卡"),
                Asset(id = 11, name = "已归档卡", isArchived = true)
            )
        )

        assertEquals("生活 / 餐饮", catalog.categoryPaths[2L])
        assertEquals("tabler_tools_kitchen_2", catalog.categoryIconsById[2L])
        assertEquals("tabler_tools_kitchen_2", catalog.categoryIconsByName["餐饮"])
        assertEquals(mapOf(10L to "日常卡", 11L to "已归档卡"), catalog.assetNamesById)
    }
}
