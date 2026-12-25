package com.example.cardtally.database

/** Full leaf path identity; names are never matched without both income type and parent. */
data class CategoryPath(val type: Int, val parentName: String, val leafName: String)

/** Versioned, reviewable mapping from a frozen prior directory to the current directory. */
data class LegacyCategoryMapping(
    val source: CategoryPath,
    val target: CategoryPath,
    val sourceVersion: Int = 2
)

internal object LegacyCategoryMappings {
    const val TARGET_VERSION = 3

    private val targetRoot = mapOf(
        "餐饮食品" to "餐饮食品", "日用购物" to "日用购物", "服饰美容" to "日用购物", "数码电子" to "日用购物",
        "居住家庭" to "居住家庭", "交通出行" to "交通出行", "汽车用车" to "汽车用车",
        "通信订阅" to "通信订阅", "医疗健康" to "医疗健康", "教育学习" to "教育学习",
        "休闲运动" to "休闲娱乐", "旅行度假" to "休闲娱乐", "宠物" to "宠物养护",
        "人情往来" to "人情往来", "其他支出" to "其他支出",
        "工资奖金" to "工作收入", "兼职副业" to "工作收入", "投资理财" to "投资理财",
        "红包礼金" to "人情收入", "报销" to "退款报销", "退款" to "退款报销",
        "二手交易" to "其他收入", "福利补贴" to "福利补贴", "其他收入" to "其他收入",
        // Explicit historical roots from the frozen 177-node source directory.
        "餐饮" to "餐饮食品", "零食" to "餐饮食品", "水果" to "餐饮食品", "饮品" to "餐饮食品",
        "糕点" to "餐饮食品", "做饭食材" to "餐饮食品", "购物" to "日用购物", "日用品" to "日用购物",
        "服饰" to "日用购物", "美容" to "日用购物", "居住" to "居住家庭", "住房" to "居住家庭",
        "居家" to "居住家庭", "交通" to "交通出行", "汽车" to "汽车用车",
        "订阅服务" to "通信订阅", "保健品" to "医疗健康", "教育" to "教育学习", "娱乐" to "休闲娱乐",
        "游戏" to "休闲娱乐", "运动" to "休闲娱乐", "投资亏损" to "其他支出",
        "工作" to "工作收入", "工资" to "工作收入", "奖金" to "工作收入", "理财" to "投资理财",
        "投资收益" to "投资理财", "利息" to "投资理财", "兼职" to "工作收入",
        "红包" to "人情收入", "礼金" to "人情收入", "社会福利" to "福利补贴",
        "退税" to "福利补贴", "公积金" to "福利补贴"
    )

    fun rootTarget(type: Int, sourceName: String): String? =
        if (type in 0..1) targetRoot[sourceName] else null

    private val targetPathOverride = mapOf(
        "购物|家电" to ("居住家庭" to "家具家电"),
        "购物|服饰" to ("日用购物" to "服饰鞋包"),
        "购物|服装" to ("日用购物" to "服饰鞋包"),
        "购物|衣服" to ("日用购物" to "服饰鞋包"),
        "购物|数码" to ("日用购物" to "数码产品"),
        "居住|酒店" to ("休闲娱乐" to "旅游住宿"),
        "工作|报销" to ("退款报销" to "报销"),
        "工资奖金|报销" to ("退款报销" to "报销"),
        "交通|停车费" to ("汽车用车" to "停车通行"),
        "交通|加油" to ("汽车用车" to "加油充电")
    )

    private val exactLeaf = mapOf(
        "餐饮食品|餐饮" to "正餐", "餐饮食品|零食" to "零食饮品", "餐饮食品|饮品" to "零食饮品",
        "餐饮食品|糕点" to "零食饮品", "餐饮食品|食材" to "食材",
        "日用购物|清洁用品" to "日用百货", "日用购物|纸品" to "日用百货",
        "日用购物|厨房用品" to "日用百货",
        "服饰美容|衣服" to "服饰鞋包", "服饰美容|鞋帽" to "服饰鞋包",
        "服饰美容|服饰" to "服饰鞋包",
        "服饰美容|箱包" to "服饰鞋包", "服饰美容|配饰" to "服饰鞋包",
        "服饰美容|洗护护肤" to "美容护理", "服饰美容|化妆品" to "美容护理",
        "服饰美容|美容美发" to "美容护理", "服饰美容|美甲" to "美容护理",
        "数码电子|手机" to "数码产品", "数码电子|电脑" to "数码产品",
        "数码电子|数码设备" to "数码产品", "数码电子|数码配件" to "数码产品",
        "数码电子|数码维修" to "数码产品",
        "居住家庭|水费" to "水电燃气", "居住家庭|电费" to "水电燃气",
        "居住家庭|燃气" to "水电燃气", "居住家庭|家具" to "家具家电",
        "居住家庭|家电" to "家具家电", "居住家庭|家居用品" to "家具家电",
        "交通出行|公交" to "公共交通", "交通出行|地铁" to "公共交通",
        "交通出行|打车" to "打车", "交通出行|客运" to "长途交通",
        "交通出行|高铁" to "长途交通", "交通出行|飞机" to "长途交通",
        "交通出行|飞机高铁" to "长途交通",
        "交通出行|共享单车" to "骑行",
        "汽车用车|加油" to "加油充电", "汽车用车|充电" to "加油充电",
        "汽车用车|停车" to "停车通行", "汽车用车|通行费" to "停车通行",
        "汽车用车|保养" to "维修保养", "汽车用车|维修" to "维修保养",
        "汽车用车|违章罚款" to "其他用车",
        "通信订阅|视频会员" to "会员订阅", "通信订阅|音乐会员" to "会员订阅",
        "通信订阅|云存储" to "软件服务", "通信订阅|其他订阅" to "会员订阅",
        "医疗健康|挂号问诊" to "就医", "医疗健康|检查化验" to "就医",
        "医疗健康|牙科" to "就医", "医疗健康|保健品" to "保健",
        "教育学习|学费" to "学费培训", "教育学习|培训" to "学费培训",
        "教育学习|文具" to "文具办公", "教育学习|办公用品" to "文具办公",
        "休闲运动|电影演出" to "娱乐", "休闲运动|聚会娱乐" to "娱乐",
        "休闲运动|其他娱乐" to "娱乐", "休闲运动|健身" to "运动健身",
        "休闲运动|运动装备" to "运动健身", "休闲运动|运动课程" to "运动健身",
        "休闲运动|户外活动" to "运动健身",
        "旅行度假|酒店住宿" to "旅游住宿", "旅行度假|旅行服务" to "旅游住宿",
        "旅行度假|其他旅行" to "旅游住宿", "旅行度假|景点门票" to "景点门票",
        "宠物|宠物食品" to "食品用品", "宠物|宠物用品" to "食品用品",
        "宠物|宠物美容" to "食品用品", "宠物|宠物医疗" to "医疗护理",
        "人情往来|红包" to "红包礼金", "人情往来|礼金" to "红包礼金",
        "其他支出|保险保费" to "保险",
        "工资奖金|基本工资" to "工资", "工资奖金|绩效奖金" to "奖金",
        "工资奖金|年终奖" to "奖金", "工资奖金|项目奖金" to "奖金",
        "兼职副业|兼职收入" to "兼职副业", "兼职副业|副业收入" to "兼职副业",
        "兼职副业|其他劳务收入" to "兼职副业",
        "投资理财|银行利息" to "利息", "投资理财|黄金收益" to "其他投资收益",
        "投资理财|其他理财收益" to "其他投资收益",
        "红包礼金|红包" to "红包礼金", "红包礼金|礼金" to "红包礼金",
        "红包礼金|其他赠与" to "其他赠与",
        "报销|差旅报销" to "报销", "报销|餐费报销" to "报销", "报销|其他报销" to "报销",
        "退款|购物退款" to "退款", "退款|服务退款" to "退款",
        "二手交易|闲置物品" to "二手交易", "二手交易|其他二手收入" to "二手交易",
        "福利补贴|生育补贴" to "社会补贴",
        "其他收入|赔偿收入" to "赔偿",
        "餐饮|早餐" to "正餐", "餐饮|午餐" to "正餐", "餐饮|晚餐" to "正餐",
        "餐饮|早午晚餐" to "正餐", "餐饮|早中午餐" to "正餐", "餐饮|餐厅" to "正餐",
        "餐饮|美食" to "正餐", "餐饮|美团外卖" to "外卖", "餐饮|饿了么外卖" to "外卖",
        "餐饮|京东外卖" to "外卖",
        "零食|饼干" to "零食饮品", "零食|薯片" to "零食饮品", "零食|糖果" to "零食饮品",
        "零食|巧克力" to "零食饮品", "零食|坚果" to "零食饮品",
        "水果|苹果" to "水果", "水果|香蕉" to "水果", "水果|橙子" to "水果",
        "水果|葡萄" to "水果", "水果|西瓜" to "水果", "水果|其他水果" to "水果",
        "饮品|奶茶" to "零食饮品", "饮品|咖啡" to "零食饮品", "饮品|果汁" to "零食饮品",
        "饮品|汽水" to "零食饮品", "饮品|矿泉水" to "零食饮品",
        "糕点|蛋糕" to "零食饮品", "糕点|面包" to "零食饮品",
        "糕点|甜点" to "零食饮品", "糕点|曲奇" to "零食饮品",
        "做饭食材|蔬菜" to "食材", "做饭食材|肉类" to "食材",
        "做饭食材|水产" to "食材", "做饭食材|调料" to "食材", "做饭食材|粮油" to "食材",
        "购物|鞋帽" to "服饰鞋包", "购物|包包" to "服饰鞋包", "购物|配饰" to "服饰鞋包",
        "服饰|上衣" to "服饰鞋包", "服饰|裤子" to "服饰鞋包", "服饰|裙子" to "服饰鞋包",
        "服饰|鞋子" to "服饰鞋包", "服饰|鞋帽" to "服饰鞋包", "服饰|服饰配件" to "服饰鞋包",
        "日用品|洗护用品" to "美容护理", "日用品|纸品" to "日用百货",
        "日用品|清洁用品" to "日用百货", "日用品|厨房用品" to "日用百货",
        "交通|地铁" to "公共交通", "交通|公交" to "公共交通",
        "交通|出租车" to "打车", "交通|网约车" to "打车",
        "交通|高铁" to "长途交通", "交通|飞机" to "长途交通",
        "交通|飞机高铁" to "长途交通", "交通|共享单车" to "骑行",
        "汽车|汽车保养" to "维修保养", "汽车|汽车维修" to "维修保养",
        "汽车|汽车保险" to "车险", "汽车|洗车" to "其他用车", "汽车|违章罚款" to "其他用车",
        "订阅服务|视频会员" to "会员订阅", "订阅服务|音乐会员" to "会员订阅",
        "订阅服务|云存储" to "软件服务", "订阅服务|其他订阅" to "会员订阅",
        "保健品|维生素" to "保健", "保健品|保健食品" to "保健", "保健品|营养品" to "保健",
        "教育|学费" to "学费培训", "教育|培训费" to "学费培训",
        "教育|文具" to "文具办公", "教育|办公用品" to "文具办公",
        "娱乐|电影" to "娱乐", "娱乐|KTV" to "娱乐", "娱乐|游乐场" to "娱乐",
        "娱乐|酒吧" to "娱乐", "娱乐|其他娱乐" to "娱乐",
        "游戏|游戏充值" to "游戏", "游戏|游戏装备" to "游戏", "游戏|游戏会员" to "游戏",
        "运动|健身房" to "运动健身", "运动|运动装备" to "运动健身",
        "运动|运动课程" to "运动健身", "运动|户外活动" to "运动健身",
        "住房|房租" to "房租", "住房|物业费" to "物业", "住房|房贷" to "房贷",
        "居住|物业费" to "物业",
        "住房|装修" to "装修", "居家|家具" to "家具家电", "居家|家电" to "家具家电",
        "居家|装饰品" to "家具家电", "居家|床上用品" to "家具家电",
        "美容|护肤品" to "美容护理", "美容|化妆品" to "美容护理",
        "美容|美容美发" to "美容护理", "美容|美甲" to "美容护理",
        "投资亏损|股票亏损" to "投资亏损", "投资亏损|基金亏损" to "投资亏损",
        "投资亏损|其他投资亏损" to "投资亏损",
        "工资|基本工资" to "工资", "工资|绩效奖金" to "奖金",
        "工资|年终奖" to "奖金", "工资|加班费" to "加班费", "工资|工资" to "工资",
        "理财|股票" to "股票收益", "理财|基金" to "基金收益", "理财|黄金" to "其他投资收益",
        "理财|基金收益" to "基金收益", "理财|股票分红" to "股票收益",
        "理财|理财产品" to "其他投资收益", "理财|其他理财" to "其他投资收益",
        "红包|节日红包" to "红包礼金", "红包|生日红包" to "红包礼金", "红包|随礼回礼" to "红包礼金",
        "奖金|年度奖金" to "奖金", "奖金|季度奖" to "奖金", "奖金|项目奖金" to "奖金",
        "奖金|其他奖金" to "奖金", "兼职|兼职收入" to "兼职副业", "兼职|外快" to "兼职副业",
        "礼金|结婚礼金" to "红包礼金", "礼金|生日礼金" to "红包礼金", "礼金|其他礼金" to "红包礼金",
        "利息|银行利息" to "利息", "利息|其他利息" to "其他投资收益",
        "退款|其他退款" to "退款", "投资收益|股票收益" to "股票收益",
        "投资收益|基金投资" to "基金收益", "投资收益|其他投资收益" to "其他投资收益",
        "二手交易|二手商品" to "二手交易", "社会福利|失业保险" to "社会补贴",
        "社会福利|生育津贴" to "社会补贴", "社会福利|其他补贴" to "其他补贴",
        "退税|个税退税" to "退税", "公积金|公积金提取" to "公积金提取",
        "公积金|公积金利息" to "其他投资收益"
    )

    private fun mapEntries(
        entries: List<DefaultCategoryCatalog.Entry>,
        sourceVersion: Int
    ): List<LegacyCategoryMapping> = entries.mapNotNull { entry ->
        val oldParent = entry.parent ?: return@mapNotNull null
        val override = targetPathOverride["$oldParent|${entry.name}"]
        val newParent = override?.first ?: targetRoot[oldParent] ?: return@mapNotNull null
        val newLeaf = override?.second ?: exactLeaf["$oldParent|${entry.name}"]
            ?: entry.name.takeIf { leaf -> DefaultCategoryCatalog.entries.any {
                it.type == entry.type && it.parent == newParent && it.name == leaf
            } }
            ?: return@mapNotNull null
        LegacyCategoryMapping(
            CategoryPath(entry.type, oldParent, entry.name),
            CategoryPath(entry.type, newParent, newLeaf),
            sourceVersion
        ).takeUnless { it.source == it.target }
    }.distinctBy { it.sourceVersion to it.source }

    private val v2MigrationOutputPaths = listOf(
        DefaultCategoryCatalog.Entry(0, "服饰美容", "服饰", "", 0),
        DefaultCategoryCatalog.Entry(0, "交通出行", "飞机高铁", "", 0),
        DefaultCategoryCatalog.Entry(1, "工资奖金", "工资", "", 0),
        DefaultCategoryCatalog.Entry(1, "工资奖金", "报销", "", 1)
    )
    val v2ToV3: List<LegacyCategoryMapping> =
        (mapEntries(CategoryCatalogV2.entries, sourceVersion = 2) +
            mapEntries(v2MigrationOutputPaths, sourceVersion = 2)).distinctBy { it.source }
    val reference177ToV3: List<LegacyCategoryMapping> =
        mapEntries(ReferencedCategoryCatalog.entries.map {
            DefaultCategoryCatalog.Entry(it.type, it.parent, it.name, it.icon, it.sortOrder)
        }, sourceVersion = 1)
    val v1ToV3: List<LegacyCategoryMapping> = mapEntries(LegacyCategoryCatalog19.entries, sourceVersion = 0)
    val allToV3: List<LegacyCategoryMapping> = v2ToV3 + reference177ToV3 + v1ToV3
}
