package com.example.cardtally.database

/** Frozen 19-node seed used by older local databases and legacy backup imports. */
internal object LegacyCategoryCatalog19 {
    val entries: List<DefaultCategoryCatalog.Entry> = listOf(
        DefaultCategoryCatalog.Entry(0, null, "购物", "ic_category_shopping", 0),
        DefaultCategoryCatalog.Entry(0, "购物", "服饰", "tabler_shirt", 0),
        DefaultCategoryCatalog.Entry(0, "购物", "家电", "tabler_devices", 1),
        DefaultCategoryCatalog.Entry(0, "购物", "数码", "tabler_device_laptop", 2),
        DefaultCategoryCatalog.Entry(0, null, "餐饮", "ic_category_food", 1),
        DefaultCategoryCatalog.Entry(0, "餐饮", "早午晚餐", "tabler_tools_kitchen", 0),
        DefaultCategoryCatalog.Entry(0, null, "居住", "ic_category_housing", 2),
        DefaultCategoryCatalog.Entry(0, "居住", "房租", "tabler_home", 0),
        DefaultCategoryCatalog.Entry(0, "居住", "酒店", "tabler_hotel_service", 1),
        DefaultCategoryCatalog.Entry(0, null, "交通", "ic_category_transport", 3),
        DefaultCategoryCatalog.Entry(0, "交通", "短途", "tabler_car", 0),
        DefaultCategoryCatalog.Entry(0, "交通", "飞机高铁", "tabler_plane", 1),
        DefaultCategoryCatalog.Entry(1, null, "工作", "tabler_briefcase", 0),
        DefaultCategoryCatalog.Entry(1, "工作", "工资", "ic_category_salary", 0),
        DefaultCategoryCatalog.Entry(1, "工作", "报销", "tabler_receipt", 1),
        DefaultCategoryCatalog.Entry(1, null, "理财", "tabler_building_bank", 1),
        DefaultCategoryCatalog.Entry(1, "理财", "股票", "tabler_chart_line", 0),
        DefaultCategoryCatalog.Entry(1, "理财", "基金", "tabler_chart_donut", 1),
        DefaultCategoryCatalog.Entry(1, "理财", "黄金", "tabler_pig_money", 2)
    )
}
