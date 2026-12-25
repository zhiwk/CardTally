package com.example.cardtally.database

import org.junit.Assert.*
import org.junit.Test

class DefaultCategoryCatalogTest {
    @Test fun defaultGroupsHaveTheRequestedOrderAndCoverage() {
        val entries = DefaultCategoryCatalog.entries
        assertEquals(listOf("餐饮食品", "日用购物", "居住家庭", "交通出行", "汽车用车", "通信订阅",
            "医疗健康", "教育学习", "休闲娱乐", "宠物养护", "人情往来", "其他支出"),
            entries.filter { it.type == 0 && it.parent == null }.map { it.name })
        assertEquals(listOf("工作收入", "投资理财", "人情收入", "退款报销", "福利补贴", "其他收入"),
            entries.filter { it.type == 1 && it.parent == null }.map { it.name })
        assertEquals(49, entries.count { it.type == 0 && it.parent != null })
        assertEquals(19, entries.count { it.type == 1 && it.parent != null })
        assertEquals(listOf("正餐", "外卖", "零食饮品", "水果", "食材"),
            entries.filter { it.type == 0 && it.parent == "餐饮食品" }.map { it.name })
        val expectedChildren = mapOf(
            0 to listOf(
                "餐饮食品" to "正餐、外卖、零食饮品、水果、食材",
                "日用购物" to "日用百货、服饰鞋包、美容护理、数码产品、其他购物",
                "居住家庭" to "房租、房贷、水电燃气、物业、家具家电、装修",
                "交通出行" to "公共交通、打车、长途交通、骑行",
                "汽车用车" to "加油充电、停车通行、维修保养、车险、其他用车",
                "通信订阅" to "话费、宽带、会员订阅、软件服务",
                "医疗健康" to "就医、药品、体检、保健",
                "教育学习" to "学费培训、书籍、文具办公",
                "休闲娱乐" to "娱乐、游戏、运动健身、旅游住宿、景点门票",
                "宠物养护" to "食品用品、医疗护理",
                "人情往来" to "红包礼金、礼物、捐赠",
                "其他支出" to "保险、投资亏损、其他支出"
            ),
            1 to listOf(
                "工作收入" to "工资、奖金、加班费、兼职副业",
                "投资理财" to "利息、基金收益、股票收益、其他投资收益",
                "人情收入" to "红包礼金、其他赠与",
                "退款报销" to "退款、报销",
                "福利补贴" to "社会补贴、退税、公积金提取、其他补贴",
                "其他收入" to "二手交易、赔偿、其他收入"
            )
        )
        expectedChildren.forEach { (type, groups) ->
            groups.forEach { (parent, children) ->
                assertEquals(children.split('、'),
                    entries.filter { it.type == type && it.parent == parent }.map { it.name })
            }
        }
    }

    @Test fun pathsAreUniqueParentsPrecedeChildrenAndSiblingOrdersAreContinuous() {
        val entries = DefaultCategoryCatalog.entries
        assertEquals(entries.size, entries.map { it.pathKey }.toSet().size)
        val parents = mutableSetOf<Pair<Int, String>>()
        entries.forEach { entry ->
            assertTrue(entry.type == 0 || entry.type == 1)
            assertTrue(entry.name.isNotBlank())
            assertTrue(entry.icon.startsWith("tabler_"))
            if (entry.parent == null) parents.add(entry.type to entry.name)
            else assertTrue(parents.contains(entry.type to entry.parent))
        }
        entries.groupBy { it.type to it.parent }.values.forEach { siblings ->
            assertEquals(siblings.indices.toList(), siblings.map { it.sortOrder })
        }
        parents.forEach { (type, name) ->
            assertTrue(entries.any { it.type == type && it.parent == name })
        }
    }
}
