package com.example.cardtally.database

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyCategoryMappingsTest {
    @Test fun currentCatalogHasTheConfirmedGroupsAndLeafCounts() {
        assertEquals(19, LegacyCategoryCatalog19.entries.size)
        assertEquals(144, CategoryCatalogV2.entries.size)
        assertEquals(12, DefaultCategoryCatalog.entries.count { it.type == 0 && it.parent == null })
        assertEquals(6, DefaultCategoryCatalog.entries.count { it.type == 1 && it.parent == null })
        assertEquals(49, DefaultCategoryCatalog.entries.count { it.type == 0 && it.parent != null })
        assertEquals(19, DefaultCategoryCatalog.entries.count { it.type == 1 && it.parent != null })
        assertEquals(86, DefaultCategoryCatalog.entries.size)
        assertEquals(
            listOf("食品用品", "医疗护理"),
            DefaultCategoryCatalog.entries.filter { it.type == 0 && it.parent == "宠物养护" }.map { it.name }
        )
    }

    @Test fun everyFrozenV2LeafHasAnExactV3MappingOrAnUnchangedFullPath() {
        val mapped = LegacyCategoryMappings.v2ToV3.associateBy { it.source }
        val missing = CategoryCatalogV2.entries.filter { it.parent != null }.filter { entry ->
            val source = CategoryPath(entry.type, entry.parent!!, entry.name)
            source !in mapped && DefaultCategoryCatalog.entries.none {
                it.type == source.type && it.parent == source.parentName && it.name == source.leafName
            }
        }
        assertTrue("Unmapped v2 paths: ${missing.map { it.pathKey }}", missing.isEmpty())
        LegacyCategoryMappings.v2ToV3.forEach { mapping ->
            assertEquals(mapping.source.type, mapping.target.type)
            assertTrue(DefaultCategoryCatalog.entries.any {
                it.type == mapping.target.type && it.parent == mapping.target.parentName &&
                    it.name == mapping.target.leafName
            })
        }
    }

    @Test fun sameLeafNamesAtDifferentParentsRemainDifferentMappings() {
        val mapping = LegacyCategoryMappings.v2ToV3.associateBy { it.source }
        assertEquals(
            CategoryPath(0, "人情往来", "红包礼金"),
            mapping.getValue(CategoryPath(0, "人情往来", "红包")).target
        )
        assertEquals(
            CategoryPath(1, "人情收入", "红包礼金"),
            mapping.getValue(CategoryPath(1, "红包礼金", "红包")).target
        )
    }

    @Test fun importedOlderDirectoriesMapOnlyTheirExplicitCompletePaths() {
        assertEquals(
            CategoryPath(0, "交通出行", "长途交通"),
            LegacyCategoryMappings.v2ToV3.single {
                it.source == CategoryPath(0, "交通出行", "飞机高铁")
            }.target
        )
        assertEquals(
            CategoryPath(0, "餐饮食品", "正餐"),
            LegacyCategoryMappings.reference177ToV3.single {
                it.source == CategoryPath(0, "餐饮", "早餐")
            }.target
        )
        assertTrue(LegacyCategoryMappings.v1ToV3.none {
            it.source == CategoryPath(0, "交通", "短途")
        })
        assertEquals(
            CategoryPath(1, "退款报销", "报销"),
            LegacyCategoryMappings.v1ToV3.single {
                it.source == CategoryPath(1, "工作", "报销")
            }.target
        )
    }
}
