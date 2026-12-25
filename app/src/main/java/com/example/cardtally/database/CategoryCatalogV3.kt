package com.example.cardtally.database

/** Frozen v3 directory snapshot. Future catalog versions map from this immutable path set. */
internal object CategoryCatalogV3 {
    private data class Group(val type: Int, val name: String, val icon: String, val children: String)
    private val groups = listOf(
        Group(0, "餐饮食品", "tabler_tools_kitchen", "正餐、外卖、零食饮品、水果、食材"),
        Group(0, "日用购物", "tabler_shopping_bag", "日用百货、服饰鞋包、美容护理、数码产品、其他购物"),
        Group(0, "居住家庭", "tabler_home", "房租、房贷、水电燃气、物业、家具家电、装修"),
        Group(0, "交通出行", "tabler_bus", "公共交通、打车、长途交通、骑行"),
        Group(0, "汽车用车", "tabler_car", "加油充电、停车通行、维修保养、车险、其他用车"),
        Group(0, "通信订阅", "tabler_phone", "话费、宽带、会员订阅、软件服务"),
        Group(0, "医疗健康", "tabler_pill", "就医、药品、体检、保健"),
        Group(0, "教育学习", "tabler_school", "学费培训、书籍、文具办公"),
        Group(0, "休闲娱乐", "tabler_device_gamepad_2", "娱乐、游戏、运动健身、旅游住宿、景点门票"),
        Group(0, "宠物养护", "tabler_paw", "食品用品、医疗护理"),
        Group(0, "人情往来", "tabler_gift", "红包礼金、礼物、捐赠"),
        Group(0, "其他支出", "tabler_category", "保险、投资亏损、其他支出"),
        Group(1, "工作收入", "tabler_briefcase", "工资、奖金、加班费、兼职副业"),
        Group(1, "投资理财", "tabler_building_bank", "利息、基金收益、股票收益、其他投资收益"),
        Group(1, "人情收入", "tabler_gift", "红包礼金、其他赠与"),
        Group(1, "退款报销", "tabler_receipt", "退款、报销"),
        Group(1, "福利补贴", "tabler_shield", "社会补贴、退税、公积金提取、其他补贴"),
        Group(1, "其他收入", "tabler_category", "二手交易、赔偿、其他收入")
    )

    val entries: List<DefaultCategoryCatalog.Entry> = buildList {
        groups.groupBy { it.type }.forEach { (type, items) ->
            items.forEachIndexed { order, group ->
                add(DefaultCategoryCatalog.Entry(type, null, group.name, group.icon, order))
                group.children.split('、').forEachIndexed { index, child ->
                    add(DefaultCategoryCatalog.Entry(type, group.name, child, group.icon, index))
                }
            }
        }
    }
}
