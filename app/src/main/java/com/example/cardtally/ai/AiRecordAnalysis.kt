package com.example.cardtally.ai

import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Record
import com.example.cardtally.util.Money
import com.example.cardtally.util.RecordCategoryDisplay
import android.os.CancellationSignal
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

/** Bounded local statistics over a parameterized current-ledger SQLite statement. Never accepts SQL. */
internal object AiRecordAnalysis {
    const val MAX_SCAN_RECORDS = 50_000
    const val MAX_FILTER_IDS = 100
    const val MAX_RESULT_ROWS = 100
    private const val MAX_PERIOD_DAYS = 3_660L
    private val allowedOperations = setOf(
        "highest", "lowest", "top_n", "sum", "average_per_record",
        "average_per_calendar_day", "count", "category_ranking", "compare_periods"
    )
    private val allowedMeasures = setOf("amount", "transfer_fee", "spending_total")
    private val requestFields = setOf(
        "operation", "measure", "record_type", "direction", "start_date", "end_date",
        "compare_start_date", "compare_end_date", "category_ids", "asset_ids",
        "keyword", "amount_min", "amount_max", "limit"
    )
    val allowedFields: Set<String> = requestFields
    fun hasStructuredRankingIntent(text: String): Boolean =
        highestIntent.containsMatchIn(text) || lowestIntent.containsMatchIn(text) ||
            topIntent.containsMatchIn(text) || categoryRankIntent.containsMatchIn(text)
    private val mealCategoryLabel = Regex(
        """餐饮|食品|食物|饭|餐馆|餐厅|饭店|用餐|吃饭|食堂|外卖|正餐|早餐|午餐|晚餐|restaurant|dining|lunch|dinner|breakfast|meal|food""",
        RegexOption.IGNORE_CASE
    )
    private val optionalMealCategoryLabel = Regex(
        """饮料|饮品|零食|小吃|水果|糕点|甜点|食材|咖啡|奶茶|酒水|snack|beverage|drink|fruit|dessert|ingredient|coffee|tea""",
        RegexOption.IGNORE_CASE
    )
    private val explicitOptionalMealTerms = Regex(
        """饮料|饮品|零食|小吃|水果|糕点|甜点|食材|咖啡|奶茶|酒水|snack|beverage|drink|fruit|dessert|ingredient|coffee|tea""",
        RegexOption.IGNORE_CASE
    )
    private val specificOptionalCategoryGroups = listOf(
        Regex("""饮料|饮品|酒水|咖啡|奶茶|\b(?:beverages?|drinks?|coffee|tea)\b""", RegexOption.IGNORE_CASE),
        Regex("""零食|小吃|糕点|甜点|\b(?:snacks?|desserts?)\b""", RegexOption.IGNORE_CASE),
        Regex("""水果|\bfruits?\b""", RegexOption.IGNORE_CASE),
        Regex("""食材|\bingredients?\b""", RegexOption.IGNORE_CASE)
    )
    private val excludedOptionalCategoryTerm = Regex(
        """(?:不含|不包括|不计入|不算|排除|不要算|别算|excluding|exclude|without|not including|do not include|don't include)\s*(?:饮料|饮品|零食|小吃|水果|糕点|甜点|食材|咖啡|奶茶|酒水|\b(?:beverages?|drinks?|snacks?|fruits?|desserts?|ingredients?|coffee|tea)\b)""",
        RegexOption.IGNORE_CASE
    )
    private val negatedOptionalPurchaseCategory = Regex(
        """(?:不(?:含|包括|计入|算|要|买|喝)?|别(?:算|买|喝)?|不想(?:要|买|喝)?|无需(?:计入|包括)?|excluding|exclude|without|not including|not|do not|don't)\s*(?:把|将|买|喝|算|包括|计入)?\s*(?:饮料|饮品|零食|小吃|水果|糕点|甜点|食材|咖啡|奶茶|酒水|\b(?:beverages?|drinks?|snacks?|fruits?|desserts?|ingredients?|coffee|tea)\b)|(?:饮料|饮品|零食|小吃|水果|糕点|甜点|食材|咖啡|奶茶|酒水|\b(?:beverages?|drinks?|snacks?|fruits?|desserts?|ingredients?|coffee|tea)\b)\s*(?:不算|不含|不包括|不计入|除外|not included|excluded)""",
        RegexOption.IGNORE_CASE
    )
    private val specificMealLeafLabel = Regex(
        """餐饮|餐馆|餐厅|饭店|食堂|外卖|正餐|早餐|午餐|晚餐|快餐|dining|restaurant|lunch|dinner|breakfast|meal""",
        RegexOption.IGNORE_CASE
    )
    private val localDiningMerchantSignal = Regex(
        """沙县小吃|麦当劳|肯德基|汉堡王|海底捞|兰州拉面|永和大王|老乡鸡|华莱士|塔斯汀|必胜客|小杨生煎|小吃店|面馆|餐厅|餐馆|饭店|食堂|快餐店|外卖店|mcdonald'?s|kfc|burger king|starbucks|subway|shake shack|taco bell|pizza hut|restaurant|diner|food court|fast food""",
        RegexOption.IGNORE_CASE
    )
    private val excludedCoreMealScope = Regex(
        """(?:不含|不包括|不计入|不算|排除|不要算|别算|除(?:去)?|excluding|exclude|without|not including|not\s+|no\s+|do not include|does not include|don't include|doesn't include|other than|outside(?:\s+of)?)\s*(?:餐饮|饮食|吃饭|餐厅|餐馆|饭店|食堂|用餐|meal|dining|restaurant|food)|(?:餐饮|饮食|吃饭|餐厅|餐馆|饭店|食堂|用餐|meal|dining|restaurant|food)\s*(?:以外|之外|除外|other than|excluding|outside)""",
        RegexOption.IGNORE_CASE
    )

    fun requiresMealScope(text: String): Boolean =
        AiRecordAdvice.requiresMealCategoryScope(text) || localDiningMerchantSignal.containsMatchIn(text)

    fun hasHighConfidenceDiningMerchant(text: String): Boolean =
        localDiningMerchantSignal.containsMatchIn(text)

    fun localCategoryRecommendationScope(
        completeExpenseLeafPaths: Map<Long, String>,
        userText: String
    ): MealCategoryScope {
        if (excludedCoreMealScope.containsMatchIn(userText)) {
            return MealCategoryScope(emptyList(), emptyList(), emptyMap())
        }
        val merchantSignal = hasHighConfidenceDiningMerchant(userText)
        val semanticText = if (merchantSignal) localDiningMerchantSignal.replace(userText, " ")
            else userText
        // Merchant words such as 沙县小吃 are not purchase categories. Check explicit
        // product intent only after removing the merchant, and never infer another category
        // from a merchant when the user negated an optional product category.
        if (excludedOptionalCategoryTerm.containsMatchIn(semanticText) ||
            negatedOptionalPurchaseCategory.containsMatchIn(userText) ||
            negatedOptionalPurchaseCategory.containsMatchIn(semanticText)
        ) {
            return MealCategoryScope(emptyList(), emptyList(), emptyMap())
        }
        val specificOptionalGroups =
            specificOptionalCategoryGroups.filter { it.containsMatchIn(semanticText) }
        if (specificOptionalGroups.isNotEmpty()) {
            val explicitOptionalIds = completeExpenseLeafPaths.filterValues { path ->
                specificOptionalGroups.any { it.containsMatchIn(path) }
            }.keys
            val includesCore = mealCategoryLabel.containsMatchIn(semanticText)
            val coreIds = if (includesCore) {
                completeExpenseLeafPaths.filterValues(::isCoreMealLeafPath).keys
            } else emptySet()
            val ids = (explicitOptionalIds + coreIds).distinct().sorted()
            require(ids.size <= MAX_FILTER_IDS)
            val selected = ids.mapNotNull { id -> completeExpenseLeafPaths[id]?.let { id to it } }.toMap()
            return MealCategoryScope(ids, selected.values.distinct().sorted(), selected)
        }
        val takeoutRequested = Regex(
            """外卖|外送|takeout|delivery""", RegexOption.IGNORE_CASE
        ).containsMatchIn(userText)
        if (takeoutRequested) {
            val target = Regex("""外卖|外送|takeout|delivery""", RegexOption.IGNORE_CASE)
            val matches = completeExpenseLeafPaths.filterValues { path ->
                path.split('/', '→', '›', '|').lastOrNull()?.trim()?.let(target::matches) == true
            }
            if (matches.isNotEmpty()) {
                require(matches.size <= MAX_FILTER_IDS)
                return MealCategoryScope(
                    ids = matches.keys.sorted(),
                    paths = matches.values.distinct().sorted(),
                    pathsById = matches
                )
            }
        } else if (hasHighConfidenceDiningMerchant(userText)) {
            val matches = completeExpenseLeafPaths.filterValues {
                isCoreMealLeafPath(it) && !isTakeoutLeafPath(it)
            }
            require(matches.size <= MAX_FILTER_IDS)
            return MealCategoryScope(
                ids = matches.keys.sorted(),
                paths = matches.values.distinct().sorted(),
                pathsById = matches
            )
        }
        return resolveMealCategoryScope(completeExpenseLeafPaths, userText)
    }

    fun localCategoryRecommendationScope(db: DatabaseHelper, userText: String): MealCategoryScope {
        val all = db.getCategoriesByType(0)
        val paths = RecordCategoryDisplay.paths(all)
        val leaves = db.getLeafCategoriesByType(0)
        val complete = leaves.mapNotNull { leaf -> paths[leaf.id]?.let { leaf.id to it } }.toMap()
        return localCategoryRecommendationScope(complete, userText)
    }

    private val retailIntentSignal = Regex(
        """包装|袋装|盒装|瓶装|罐装|桶装|箱装|整箱|预包装|散装|超市|商超|便利店|商店|小卖部|杂货店|杂货|百货|商场|购物|网购|电商|零售|商品|日用|日用品|家庭用品|家居用品|家居|清洁|洗护|纸品|纸巾|抽纸|卫生纸|卷纸|面巾纸|粮油|粮食|米面|大米|面粉|面条|挂面|米线|食用油|酱油|香醋|食醋|食盐|调味|干货|生鲜|蔬菜|水果|冷冻|速冻|冷藏|乳制品|奶制品|牛奶|酸奶|零食|饼干|糖果|巧克力|薯片|坚果|罐头|方便面|速食|麦片|饮料|饮品|矿泉水|苏打水|果汁|茶叶|咖啡豆|咖啡粉|\b(?:packaged|package|bagged|boxed|bottled|canned|jarred|carton|supermarket|grocery|convenience|store|retail|household|daily|shopping|snacks?|biscuits?|cookies?|candy|chocolate|chips|nuts?|instant noodles?|frozen|cold chain|dairy|yogurt|milk|beverages?|drinks?|bottled water|juice|tea|coffee beans?|rice|grain|flour|noodles?|pasta|cooking oil|seasoning|sauce|vinegar|salt|sugar)\b""",
        RegexOption.IGNORE_CASE
    )
    private val cookedDiningSignal = Regex(
        """餐饮|餐厅|餐馆|饭店|食堂|外卖|堂食|熟食|吃饭|早餐|午餐|晚餐|夜宵|小吃|火锅|烧烤|快餐|便当|盒饭|热食|现做|现煮|现炒|\b(?:restaurant|dining|meal|lunch|dinner|breakfast|takeout|takeaway|delicatessen|cooked|hot food|fast food|street food)\b""",
        RegexOption.IGNORE_CASE
    )
    private val retailPreferencePathSignal = Regex(
        """日用购物|购物|日用|日用品|百货|超市|商超|便利店|商店|零售|家居|杂货|\b(?:shopping|household|daily|grocery|supermarket|convenience|retail)\b""",
        RegexOption.IGNORE_CASE
    )
    private val mealPathSignal = Regex(
        """餐饮食品|餐饮|餐厅|餐馆|饭店|食堂|外卖|\b(?:dining|restaurant|meal|cafe|canteen|takeout|takeaway)\b""",
        RegexOption.IGNORE_CASE
    )
    private val retailCategoryAliases = mapOf(
        "纸巾" to listOf("纸巾", "抽纸", "卫生纸", "卷纸", "面巾纸", "纸品", "日用百货"),
        "抽纸" to listOf("抽纸", "纸品", "日用百货"),
        "卫生纸" to listOf("卫生纸", "纸品", "日用百货"),
        "卷纸" to listOf("卷纸", "纸品", "日用百货"),
        "面巾纸" to listOf("面巾纸", "纸品", "日用百货")
    )

    /** Local-only vision category candidates from complete ledger leaves; never trusts external IDs. */
    fun localVisionCategoryRecommendationScope(
        completeExpenseLeafPaths: Map<Long, String>,
        description: String?,
        categoryHint: String?
    ): MealCategoryScope {
        val desc = description.orEmpty().trim()
        val hint = categoryHint.orEmpty().trim()
        val combined = listOf(desc, hint).filter { it.isNotEmpty() }.joinToString(" ")
        if (combined.isBlank()) return MealCategoryScope(emptyList(), emptyList(), emptyMap())
        val descTerms = extractRetailTerms(desc)
        val descDining = cookedDiningSignal.containsMatchIn(desc)
        val descHasSignal = descTerms.isNotEmpty() || descDining
        val hintTerms = extractRetailTerms(hint)
        val hintDining = cookedDiningSignal.containsMatchIn(hint)
        // Goods/merchant description outranks a platform default category hint.
        val retailTerms = when {
            descTerms.isNotEmpty() -> descTerms
            descHasSignal -> emptyList()
            else -> hintTerms
        }
        val retail = retailTerms.isNotEmpty()
        val dining = descDining || (!descHasSignal && hintDining)
        val ordered = mutableListOf<Long>()
        fun add(entries: List<Map.Entry<Long, String>>) {
            entries.forEach { entry ->
                if (entry.key !in ordered) ordered += entry.key
            }
        }
        fun splitPath(path: String): List<String> =
            path.split('/', '→', '›', '|').map { it.trim() }.filter { it.isNotEmpty() }
        val retailComparator = compareBy<Map.Entry<Long, String>>(
            { entry ->
                val path = entry.value
                when {
                    Regex("""日用|日用品|daily|household""", RegexOption.IGNORE_CASE)
                        .containsMatchIn(path) -> 0
                    Regex("""购物|shopping|百货|超市|supermarket|零售|retail""", RegexOption.IGNORE_CASE)
                        .containsMatchIn(path) -> 1
                    else -> 2
                }
            },
            { it.value.lowercase(Locale.ROOT) },
            { it.key }
        )
        fun mealPath(path: String): Boolean =
            splitPath(path).any { mealPathSignal.containsMatchIn(it) }
        if (dining) {
            val meal = completeExpenseLeafPaths.entries.filter { isCoreMealLeafPath(it.value) }
                .sortedWith(compareBy<Map.Entry<Long, String>>(
                    { splitPath(it.value).lastOrNull()?.lowercase(Locale.ROOT).orEmpty() },
                    { it.key }
                ))
            add(meal)
        }
        if (retail) {
            // First match explicit product terms against every real local leaf path (including
            // custom roots such as 食品/方便面); only then fall back to broad retail/daily paths.
            val directEntries = completeExpenseLeafPaths.entries.filter { entry ->
                !mealPath(entry.value) &&
                    retailTermsMatchPath(entry.value, retailTerms)
            }.sortedWith(retailComparator)
            val fallbackEntries = if (directEntries.isNotEmpty() || dining) {
                emptyList()
            } else {
                completeExpenseLeafPaths.entries.filter { entry ->
                    !mealPath(entry.value) &&
                        retailPreferencePathSignal.containsMatchIn(
                            normalizedCategoryPath(entry.value)
                        )
                }.sortedWith(retailComparator)
            }
            add(directEntries)
            add(fallbackEntries)
        }
        if (!retail && !dining) {
            val keywordText = combined.replace(
                Regex("""账单分类|分类|类别|类型|美食|账单|category|type""", RegexOption.IGNORE_CASE),
                " "
            ).replace(" ", "")
            val direct = completeExpenseLeafPaths.entries.filter { entry ->
                splitPath(entry.value).any { segment ->
                    segment.length >= 2 && keywordText.contains(segment, ignoreCase = true)
                }
            }.sortedWith(
                compareBy<Map.Entry<Long, String>>({ it.value.length }, { it.key })
            )
            add(direct)
        }
        require(ordered.size <= MAX_FILTER_IDS)
        val selected = ordered.mapNotNull { id ->
            completeExpenseLeafPaths[id]?.let { id to it }
        }.toMap()
        return MealCategoryScope(
            ids = ordered,
            paths = selected.values.distinct().sorted(),
            pathsById = selected
        )
    }

    private fun extractRetailTerms(text: String): List<String> =
        retailIntentSignal.findAll(text)
            .map { it.value.lowercase(Locale.ROOT) }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()

    private fun normalizedCategoryPath(path: String): String =
        path.split('/', '→', '›', '|')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .lowercase(Locale.ROOT)

    private fun retailTermsMatchPath(path: String, terms: List<String>): Boolean {
        val normalized = normalizedCategoryPath(path)
        return terms.any { term ->
            val aliases = retailCategoryAliases[term].orEmpty() + term
            aliases.any { alias ->
                if (alias.all { it.code < 128 }) {
                    Regex("""(?<![a-z0-9])${Regex.escape(alias)}(?![a-z0-9])""").containsMatchIn(normalized)
                } else {
                    normalized.contains(alias)
                }
            }
        }
    }

    fun localVisionCategoryRecommendationScope(
        db: DatabaseHelper,
        description: String?,
        categoryHint: String?
    ): MealCategoryScope {
        val all = db.getCategoriesByType(0)
        val paths = RecordCategoryDisplay.paths(all)
        val leaves = db.getLeafCategoriesByType(0)
        val complete = leaves.mapNotNull { leaf -> paths[leaf.id]?.let { leaf.id to it } }.toMap()
        return localVisionCategoryRecommendationScope(complete, description, categoryHint)
    }

    data class MealCategoryScope(
        val ids: List<Long>,
        val paths: List<String>,
        val pathsById: Map<Long, String>
    )

    /** Resolves against every current expense leaf; never trusts a model's truncated options list. */
    fun resolveMealCategoryScope(db: DatabaseHelper, userText: String): MealCategoryScope {
        val all = db.getCategoriesByType(0)
        val paths = RecordCategoryDisplay.paths(all)
        val leaves = db.getLeafCategoriesByType(0)
        return resolveMealCategoryScope(leaves.mapNotNull { leaf ->
            paths[leaf.id]?.let { leaf.id to it }
        }.toMap(), userText)
    }

    /** Resolves explicitly named non-meal leaves from the complete local category catalog. */
    fun resolveNamedCategoryScope(db: DatabaseHelper, userText: String): MealCategoryScope? {
        val all = db.getCategoriesByType(0) + db.getCategoriesByType(1)
        val paths = RecordCategoryDisplay.paths(all)
        val matched = (db.getLeafCategoriesByType(0) + db.getLeafCategoriesByType(1)).filter { leaf ->
            paths[leaf.id]?.split('/', '→', '›', '|')?.any { segment ->
                val label = segment.trim()
                label.isNotEmpty() &&
                    userText.lowercase(Locale.ROOT).contains(label.lowercase(Locale.ROOT))
            } == true
        }
        if (matched.isEmpty()) return null
        require(matched.size <= MAX_FILTER_IDS)
        val pathMap = matched.mapNotNull { leaf -> paths[leaf.id]?.let { leaf.id to it } }.toMap()
        return MealCategoryScope(
            ids = pathMap.keys.sorted(),
            paths = pathMap.values.distinct().sorted(),
            pathsById = pathMap
        )
    }

    internal fun resolveMealCategoryScope(
        completeExpenseLeafPaths: Map<Long, String>,
        userText: String
    ): MealCategoryScope {
        require(!excludedCoreMealScope.containsMatchIn(userText)) {
            "excluded meal categories require a separately modeled exclusion scope"
        }
        val core = completeExpenseLeafPaths.filterValues { path ->
            isCoreMealLeafPath(path)
        }.keys
        val diningMerchant = hasHighConfidenceDiningMerchant(userText)
        val asksCore = mealCategoryLabel.containsMatchIn(userText) || diningMerchant
        val optionalWording = if (diningMerchant) localDiningMerchantSignal.replace(userText, " ") else userText
        val asksBroadFood = Regex("""食品|食物|food|groceries""", RegexOption.IGNORE_CASE)
            .containsMatchIn(optionalWording)
        val excludesOptional = Regex(
            """(?:不含|不包括|不计入|不算|排除|不要算|别算|excluding|exclude|without|not including|do not include|don't include)\s*(?:饮料|饮品|零食|小吃|水果|糕点|甜点|食材|咖啡|奶茶|酒水|snacks?|beverages?|drinks?|fruits?|desserts?|coffee|tea)""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(userText)
        val asksOptional =
            (asksBroadFood || explicitOptionalMealTerms.containsMatchIn(optionalWording)) && !excludesOptional
        val explicitGroups = specificOptionalCategoryGroups.filter {
            it.containsMatchIn(optionalWording)
        }
        val optional = if (asksOptional) {
            if (asksBroadFood || explicitGroups.isEmpty()) {
                completeExpenseLeafPaths.filterValues(optionalMealCategoryLabel::containsMatchIn).keys
            } else {
                completeExpenseLeafPaths.filterValues { path ->
                    explicitGroups.any { it.containsMatchIn(path) }
                }.keys
            }
        } else emptySet()
        val chosen = when {
            asksOptional && !asksCore -> optional
            asksOptional -> core + optional
            else -> core
        }.distinct()
        require(chosen.isNotEmpty() && chosen.size <= MAX_FILTER_IDS)
        return MealCategoryScope(
            ids = chosen.sorted(),
            paths = chosen.mapNotNull(completeExpenseLeafPaths::get).distinct().sorted(),
            pathsById = chosen.mapNotNull { id ->
                completeExpenseLeafPaths[id]?.let { id to it }
            }.toMap()
        )
    }

    private fun isCoreMealLeafPath(path: String): Boolean {
        val leaf = path.split('/', '→', '›', '|').lastOrNull()?.trim().orEmpty()
        if (leaf.isBlank() || optionalMealCategoryLabel.containsMatchIn(leaf)) return false
        return specificMealLeafLabel.containsMatchIn(leaf) &&
            !(leaf.contains("食品") && !leaf.contains("餐厅") && !leaf.contains("餐馆"))
    }

    private fun isTakeoutLeafPath(path: String): Boolean =
        path.split('/', '→', '›', '|').lastOrNull()?.trim()?.let {
            Regex("""外卖|外送|takeout|delivery""", RegexOption.IGNORE_CASE).matches(it)
        } == true

    data class Request(
        val operation: String,
        val measure: String,
        val recordType: Int?,
        val direction: String,
        val startDate: String,
        val endDate: String,
        val compareStartDate: String?,
        val compareEndDate: String?,
        val categoryIds: List<Long>,
        val assetIds: List<Long>,
        val keyword: String?,
        val minAmountMinor: Long?,
        val maxAmountMinor: Long?,
        val limit: Int
    )

    data class UserIntent(
        val operation: String,
        val measure: String,
        val recordType: Int?,
        val direction: String,
        val startDate: String,
        val endDate: String,
        val compareStartDate: String?,
        val compareEndDate: String?,
        val limit: Int
    )

    private val compareIntent = Regex(
        """对比|比较|相比|环比|同比|compare|compared|versus|\bvs\.?\b""",
        RegexOption.IGNORE_CASE
    )
    private val highestIntent = Regex(
        """最贵|最高|最大|花钱最多|花费最多|花得最多|花销最多|支出最多|消费最多|最能花|最烧钱|最花钱|priciest|most expensive|biggest expense|biggest purchase|biggest spend|largest expense|largest transaction|largest spend|largest purchase|spend the most|spent the most|highest|costliest|(?:which|what)\s+(?:bill|record|transaction|expense)\b.{0,32}\b(?:biggest|largest|highest|most expensive|costliest)\b|(?:which|what)\s+(?:was|is)\s+(?:the\s+)?(?:biggest|largest|highest)\s+(?:bill|record|transaction|expense)\b""",
        RegexOption.IGNORE_CASE
    )
    private val lowestIntent = Regex(
        """最便宜|最低|最小|花钱最少|支出最少|消费最少|cheapest|least expensive|lowest|smallest spend|(?:which|what)\s+(?:bill|record|transaction|expense)\b.{0,32}\b(?:smallest|lowest|cheapest|least expensive)\b|(?:which|what)\s+(?:was|is)\s+(?:the\s+)?(?:smallest|lowest|cheapest)\s+(?:bill|record|transaction|expense)\b""",
        RegexOption.IGNORE_CASE
    )
    private val topIntent = Regex(
        """前\s*(\d+)\s*(?:笔|条|项|个|名)?|\btop\s*(\d+)\b""",
        RegexOption.IGNORE_CASE
    )
    private val categoryRankIntent = Regex(
        """分类(?:排行|排名|汇总)|按分类(?:排行|排名)|category rankings?|rank(?:ing)? categories?|top\s*\d*\s+categories|highest (?:spending )?categories|category breakdown""",
        RegexOption.IGNORE_CASE
    )

    /** Derives the only valid metric and date ranges from the user's own wording. */
    fun deriveUserIntent(text: String, today: String): UserIntent? {
        if (!AiRecordEngine.validDate(today)) return null
        if (excludedCoreMealScope.containsMatchIn(text)) return null
        val hasCompare = compareIntent.containsMatchIn(text)
        val hasTop = topIntent.containsMatchIn(text)
        val hasHighest = highestIntent.containsMatchIn(text)
        val hasLowest = lowestIntent.containsMatchIn(text)
        val hasAverage = Regex(
            """平均|均值|日均|笔均|average|mean|per day|per record|per transaction|each transaction""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        val explicitAverageDenominator = Regex(
            """日均|每天|按天|平均每笔|每笔平均|笔均|per day|daily average|per record|per transaction|each transaction""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        val hasCount = Regex(
            """笔数|多少笔|几笔|记录数|数量|count|how many""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        val hasCategoryRank = categoryRankIntent.containsMatchIn(text)
        val hasTotal = Regex(
            """总额|总计|总和|合计|一共|总共|花了多少|花费多少|支出多少|消费多少|total|sum|how much""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        val primaryOperation = when {
            hasCompare -> "compare_periods"
            hasCategoryRank -> "category_ranking"
            hasTop -> "top_n"
            hasHighest && hasLowest -> return null
            hasHighest -> "highest"
            hasLowest -> "lowest"
            hasAverage -> if (Regex("""日均|每天|per day|daily average""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(text)) "average_per_calendar_day" else "average_per_record"
            hasCount -> "count"
            hasTotal -> "sum"
            else -> return null
        }
        if ((hasAverage && (hasCount || hasTotal || hasHighest || hasLowest || hasTop)) ||
            (hasAverage && !explicitAverageDenominator) ||
            (hasCount && hasTotal && !hasCompare) ||
            (hasCompare && (hasAverage || hasCount || hasHighest || hasLowest || hasTop || hasCategoryRank))
        ) return null

        val compareRanges = if (primaryOperation == "compare_periods") {
            deriveCompareRanges(text, today) ?: return null
        } else null
        val strictAmountBound = Regex(
            """超过|大于|高于|低于|小于|more than|less than|over|under|above|below""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        val explicitAmount = Regex(
            """(?:¥|￥|RMB\s*)\s*\d+(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?\s*(?:元|块|yuan|rmb)""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        if (strictAmountBound && explicitAmount) return null
        val primaryRange = compareRanges?.first ?: deriveSingleRange(text, today) ?: return null
        val secondaryRange = compareRanges?.second
        val topMatch = topIntent.find(text)
        val requestedLimit = topMatch?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }
            ?.toIntOrNull() ?: 10
        if (primaryOperation == "top_n" && requestedLimit !in 1..20) return null
        val direction = if (hasLowest) "lowest" else "highest"
        val isMeal = requiresMealScope(text)
        val isTransferFee = Regex(
            """手续费|转账费|transfer fee|fees? on transfers?""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        val isTransferPrincipal = Regex(
            """转账金额|转账本金|transfer principal|transfer amount""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        val isIncome = Regex(
            """收入|进账|报销|reimburse\w*|income|revenue""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        val isExpense = Regex(
            """支出|消费|花费|花钱|expense|spending""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        val explicitlyIncludesFees = Regex(
            """含手续费|包括手续费|计入手续费|including (?:the )?fees?|with transfer fees?""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        if ((isIncome && isExpense) ||
            (isTransferFee && isTransferPrincipal) ||
            (isTransferPrincipal && (isExpense || isIncome)) ||
            (isTransferFee && isExpense && !explicitlyIncludesFees)
        ) return null
        val measure = when {
            isMeal -> "amount"
            isTransferFee && isExpense && explicitlyIncludesFees -> "spending_total"
            isTransferFee -> "transfer_fee"
            isTransferPrincipal -> "amount"
            isIncome -> "amount"
            primaryOperation in setOf("highest", "lowest", "top_n", "category_ranking") -> "amount"
            else -> "spending_total"
        }
        val recordType = when {
            isMeal -> 0
            measure == "spending_total" -> null
            isTransferFee || isTransferPrincipal -> 2
            isIncome -> 1
            measure == "amount" -> 0
            else -> null
        }
        if (isMeal && (isIncome || isTransferFee || isTransferPrincipal)) return null
        if (isTransferFee && isTransferPrincipal) return null
        return UserIntent(
            operation = primaryOperation,
            measure = measure,
            recordType = recordType,
            direction = direction,
            startDate = primaryRange.first,
            endDate = primaryRange.second,
            compareStartDate = secondaryRange?.first,
            compareEndDate = secondaryRange?.second,
            limit = if (primaryOperation == "top_n" || primaryOperation == "category_ranking") requestedLimit else 1
        )
    }

    private fun deriveCompareRanges(text: String, today: String): Pair<Pair<String, String>, Pair<String, String>>? {
        val dateTokens = Regex("""\b\d{4}-\d{2}-\d{2}\b""").findAll(text).map { it.value }.toList()
        val dates = dateTokens.filter { AiRecordEngine.validDate(it) }
        if (dateTokens.size != dates.size) return null
        if (dates.size == 4) {
            val first = dates[0] to dates[1]
            val second = dates[2] to dates[3]
            if (first.first <= first.second && second.first <= second.second) return first to second
            return null
        }
        val currentWords = Regex("""本月|这个月|本月至今|this month|month to date|mtd""", RegexOption.IGNORE_CASE)
            .containsMatchIn(text)
        val lastMonthWords = Regex("""上月|上个月|last month|previous month""", RegexOption.IGNORE_CASE)
            .containsMatchIn(text)
        val yearWords = Regex("""同比|去年同期|year over year|year-on-year|\byoy\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(text)
        if (yearWords) return currentMonthToDate(today) to previousYearSameRange(today)
        val explicitYearComparison = Regex(
            """今年.{0,12}去年|去年.{0,12}今年|this year.{0,16}last year|last year.{0,16}this year""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        if (explicitYearComparison) return currentYearToDate(today) to previousYearToDate(today)
        if (Regex("""month over month|mom""", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            return currentMonthToDate(today) to previousMonthToDate(today)
        }
        if (currentWords && lastMonthWords) return currentMonthToDate(today) to previousMonthToDate(today)
        if (lastMonthWords) return currentMonthToDate(today) to previousMonthToDate(today)
        val months = Regex("""\b(20\d{2})-(0[1-9]|1[0-2])\b|((?:19|20)\d{2})年(0?[1-9]|1[0-2])月""")
            .findAll(text).toList()
        if (months.size == 2) {
            val first = explicitMonthRange(months[0]) ?: return null
            val second = explicitMonthRange(months[1]) ?: return null
            return first to second
        }
        if (Regex("""\b\d{4}-\d{2}\b""").containsMatchIn(text)) return null
        return null
    }

    private fun deriveSingleRange(text: String, today: String): Pair<String, String>? {
        val dateTokens = Regex("""\b\d{4}-\d{2}-\d{2}\b""").findAll(text).map { it.value }.toList()
        val exactDates = dateTokens.filter { AiRecordEngine.validDate(it) }
        if (dateTokens.size != exactDates.size) return null
        if (exactDates.size == 1) {
            val fromDate = Regex(
                """自|从|以来|起至今|since|from""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(text)
            return exactDates.single() to if (fromDate) today else exactDates.single()
        }
        if (exactDates.size == 2 && exactDates[0] <= exactDates[1]) return exactDates[0] to exactDates[1]
        if (exactDates.size > 2) return null
        val month = Regex("""\b(20\d{2})-(0[1-9]|1[0-2])\b|((?:19|20)\d{2})年(0?[1-9]|1[0-2])月""")
            .find(text)?.let(::explicitMonthRange)
        if (month != null) return month
        if (Regex("""\b\d{4}-\d{2}\b""").containsMatchIn(text)) return null
        if (Regex(
                """全历史|所有历史|从开始|有记录以来|历史以来|all time|ever|lifetime|last quarter|previous quarter|上季度|上季""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(text)
        ) return null
        if (Regex("""今天|今日|\btoday\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            return today to today
        }
        if (Regex("""昨天|昨日|yesterday""", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            val day = shiftDays(today, -1)
            return day to day
        }
        if (Regex("""前天|the day before yesterday""", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            val day = shiftDays(today, -2)
            return day to day
        }
        if (Regex("""本月|这个月|本月至今|至今|this month|month to date|\bmtd\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(text)) return currentMonthToDate(today)
        if (Regex("""上月|上个月|last month|previous month""", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            return previousFullMonth(today)
        }
        if (Regex("""去年|last year|previous year""", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            val year = today.substring(0, 4).toInt() - 1
            return "$year-01-01" to "$year-12-31"
        }
        if (Regex("""今年|this year|year to date|\bytd\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            return currentYearToDate(today)
        }
        val year = Regex("""(?<!\d)(20\d{2})(?!\d)年?""").find(text)?.groupValues?.get(1)
        if (year != null && !text.contains(year + "-")) return "$year-01-01" to "$year-12-31"
        val pastDays = Regex("""(?:过去|最近|近)\s*(\d{1,3})\s*天|(?:last|past)\s*(\d{1,3})\s*days?""",
            RegexOption.IGNORE_CASE).find(text)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }?.toIntOrNull()
        if (pastDays != null && pastDays in 1..3660) {
            val start = shiftDays(today, -(pastDays - 1))
            return start to today
        }
        if (Regex("""本周|这周|this week|week to date""", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            val monday = shiftDays(today, -(calendarDayOfWeek(today) - 1))
            return monday to today
        }
        if (Regex("""上周|上星期|last week|previous week""", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            val thisMonday = shiftDays(today, -(calendarDayOfWeek(today) - 1))
            return shiftDays(thisMonday, -7) to shiftDays(thisMonday, -1)
        }
        return null
    }

    private fun explicitMonthRange(match: MatchResult): Pair<String, String>? {
        val year = match.groupValues[1].ifBlank { match.groupValues[3] }
        val month = match.groupValues[2].ifBlank { match.groupValues[4] }
        if (year.isBlank() || month.isBlank()) return null
        val start = "$year-${month.toInt().toString().padStart(2, '0')}-01"
        val calendar = parseCalendar(start) ?: return null
        calendar.set(Calendar.DAY_OF_MONTH, calendar.getActualMaximum(Calendar.DAY_OF_MONTH))
        return start to formatDate(calendar)
    }

    private fun currentMonthToDate(today: String): Pair<String, String> =
        today.substring(0, 7) + "-01" to today

    private fun previousFullMonth(today: String): Pair<String, String> {
        val calendar = parseCalendar(today) ?: return today to today
        calendar.set(Calendar.DAY_OF_MONTH, 1)
        calendar.add(Calendar.MONTH, -1)
        val start = formatDate(calendar)
        calendar.set(Calendar.DAY_OF_MONTH, calendar.getActualMaximum(Calendar.DAY_OF_MONTH))
        return start to formatDate(calendar)
    }

    private fun previousMonthToDate(today: String): Pair<String, String> {
        val calendar = parseCalendar(today) ?: return today to today
        val day = calendar.get(Calendar.DAY_OF_MONTH)
        calendar.set(Calendar.DAY_OF_MONTH, 1)
        calendar.add(Calendar.MONTH, -1)
        val start = formatDate(calendar)
        calendar.set(Calendar.DAY_OF_MONTH, minOf(day, calendar.getActualMaximum(Calendar.DAY_OF_MONTH)))
        return start to formatDate(calendar)
    }

    private fun previousYearSameRange(today: String): Pair<String, String> {
        val year = today.substring(0, 4).toInt() - 1
        val month = today.substring(5, 7)
        val day = today.substring(8, 10).toInt()
        val start = "$year-$month-01"
        val calendar = parseCalendar("$year-$month-01") ?: return start to today
        calendar.set(Calendar.DAY_OF_MONTH, minOf(day, calendar.getActualMaximum(Calendar.DAY_OF_MONTH)))
        return start to formatDate(calendar)
    }

    private fun currentYearToDate(today: String): Pair<String, String> =
        today.substring(0, 4) + "-01-01" to today

    private fun previousYearToDate(today: String): Pair<String, String> {
        val year = today.substring(0, 4).toInt() - 1
        val month = today.substring(5, 7)
        val day = today.substring(8, 10).toInt()
        val start = "$year-01-01"
        val endMonth = "$year-$month-01"
        val calendar = parseCalendar(endMonth) ?: return start to endMonth
        calendar.set(Calendar.DAY_OF_MONTH, minOf(day, calendar.getActualMaximum(Calendar.DAY_OF_MONTH)))
        return start to formatDate(calendar)
    }

    private fun calendarDayOfWeek(value: String): Int {
        val calendar = parseCalendar(value) ?: return 1
        val day = calendar.get(Calendar.DAY_OF_WEEK)
        return if (day == Calendar.SUNDAY) 7 else day - 1
    }

    private fun shiftDays(value: String, offset: Int): String {
        val calendar = parseCalendar(value) ?: return value
        calendar.add(Calendar.DAY_OF_MONTH, offset)
        return formatDate(calendar)
    }

    private fun parseCalendar(value: String): Calendar? {
        return try {
            val format = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
                isLenient = false
                timeZone = TimeZone.getDefault()
                calendar = GregorianCalendar(TimeZone.getDefault(), Locale.ROOT).apply {
                    gregorianChange = java.util.Date(Long.MIN_VALUE)
                }
            }
            val date = format.parse(value) ?: return null
            GregorianCalendar(TimeZone.getDefault(), Locale.ROOT).apply {
                gregorianChange = java.util.Date(Long.MIN_VALUE)
                time = date
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun formatDate(calendar: Calendar): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
            isLenient = false
            timeZone = calendar.timeZone
            this.calendar = calendar.clone() as Calendar
        }.format(calendar.time)

    data class RankedRecord(val record: Record, val valueMinor: Long)
    data class CategoryTotal(val categoryId: Long, val count: Int, val totalMinor: Long)
    data class PeriodTotal(
        val startDate: String,
        val endDate: String,
        val count: Int,
        val totalMinor: Long
    )
    data class Result(
        val request: Request,
        val complete: Boolean,
        val scannedCount: Int,
        val matchedCount: Int,
        val totalMinor: Long?,
        val averageMinor: Long?,
        val denominatorCount: Int?,
        val calendarDayCount: Int?,
        val rankedRecords: List<RankedRecord>,
        val rankedCategories: List<CategoryTotal>,
        val periods: List<PeriodTotal>,
        val differenceMinor: Long?,
        val percentChange: String?,
        val baseWasZero: Boolean,
        val tiesTruncated: Boolean
    )

    fun parse(args: JSONObject): Request {
        require(args.keys().asSequence().all { it in requestFields })
        require(args.opt("operation") is String)
        require(args.opt("measure") is String)
        val operation = args.optString("operation").takeIf { it in allowedOperations }
            ?: throw IllegalArgumentException("operation")
        val measure = args.optString("measure").takeIf { it in allowedMeasures }
            ?: throw IllegalArgumentException("measure")
        val startDate = requiredDate(args, "start_date")
        val endDate = requiredDate(args, "end_date")
        require(startDate <= endDate && periodDays(startDate, endDate) <= MAX_PERIOD_DAYS)
        val compareStart = optionalDate(args, "compare_start_date")
        val compareEnd = optionalDate(args, "compare_end_date")
        if (operation == "compare_periods") {
            require(compareStart != null && compareEnd != null && compareStart <= compareEnd)
            require(periodDays(compareStart, compareEnd) <= MAX_PERIOD_DAYS)
        } else {
            require(compareStart == null && compareEnd == null)
        }
        val recordType = optionalInt(args, "record_type")?.also { require(it in 0..2) }
        when (measure) {
            "amount" -> require(recordType != null)
            "transfer_fee" -> require(recordType == null || recordType == 2)
            "spending_total" -> require(recordType == null || recordType == 0 || recordType == 2)
        }
        val direction = if (!args.has("direction") || args.isNull("direction")) {
            "highest"
        } else {
            args.getString("direction").also { require(it == "highest" || it == "lowest") }
        }
        if (operation in setOf("highest", "lowest")) require(!args.has("direction"))
        if (args.has("direction")) require(operation in setOf("top_n", "category_ranking"))
        val categoryIds = ids(args, "category_ids")
        val assetIds = ids(args, "asset_ids")
        val keyword = if (!args.has("keyword") || args.isNull("keyword")) null else {
            require(args.get("keyword") is String)
            args.getString("keyword").trim().takeIf { it.isNotEmpty() }?.also { require(it.length <= 256) }
        }
        val minAmount = optionalMoney(args, "amount_min")
        val maxAmount = optionalMoney(args, "amount_max")
        require(minAmount == null || maxAmount == null || minAmount <= maxAmount)
        if (operation == "category_ranking") {
            require(measure == "amount" && (recordType == 0 || recordType == 1))
        }
        val defaultLimit = if (operation == "top_n" || operation == "category_ranking") 10 else 1
        val limit = optionalInt(args, "limit") ?: defaultLimit
        require(if (operation == "top_n" || operation == "category_ranking") limit in 1..20 else {
            !args.has("limit") || limit == 1
        })
        return Request(
            operation, measure, recordType, direction, startDate, endDate,
            compareStart, compareEnd, categoryIds, assetIds, keyword,
            minAmount, maxAmount, limit
        )
    }

    fun run(
        db: DatabaseHelper,
        request: Request,
        cancellationSignal: CancellationSignal = CancellationSignal(),
        scanLimit: Int = MAX_SCAN_RECORDS,
        resultLimit: Int = MAX_RESULT_ROWS
    ): Result {
        val output = db.analyzeRecords(
            operation = request.operation,
            measure = request.measure,
            recordType = request.recordType,
            direction = request.direction,
            startDate = request.startDate,
            endDate = request.endDate,
            compareStartDate = request.compareStartDate,
            compareEndDate = request.compareEndDate,
            categoryIds = request.categoryIds,
            assetIds = request.assetIds,
            keyword = request.keyword,
            minAmountMinor = request.minAmountMinor,
            maxAmountMinor = request.maxAmountMinor,
            scanLimit = scanLimit,
            resultLimit = resultLimit,
            cancellationSignal = cancellationSignal
        )
        if (request.operation == "compare_periods") {
            val base = output.periods[0].totalMinor
            val current = output.periods[1].totalMinor
            val difference = Math.subtractExact(current, base)
            val percent = if (base == 0L) null else BigDecimal.valueOf(difference)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(base), 2, RoundingMode.HALF_UP)
                .toPlainString()
            return Result(
                request = request,
                complete = output.complete,
                scannedCount = output.scannedCount,
                matchedCount = output.periods.sumOf { it.count },
                totalMinor = null,
                averageMinor = null,
                denominatorCount = null,
                calendarDayCount = null,
                rankedRecords = emptyList(),
                rankedCategories = emptyList(),
                periods = output.periods.mapIndexed { index, period ->
                    PeriodTotal(
                        if (index == 0) request.startDate else requireNotNull(request.compareStartDate),
                        if (index == 0) request.endDate else requireNotNull(request.compareEndDate),
                        period.count,
                        period.totalMinor
                    )
                },
                differenceMinor = difference,
                percentChange = percent,
                baseWasZero = base == 0L,
                tiesTruncated = false
            )
        }

        var rankedRecords = emptyList<RankedRecord>()
        var rankedCategories = emptyList<CategoryTotal>()
        var tiesTruncated = false
        if (request.operation in setOf("highest", "lowest", "top_n")) {
            val requested = if (request.operation in setOf("highest", "lowest")) 1 else request.limit
            val selected = includeBoundaryTies(
                output.records.mapNotNull { record ->
                    contribution(record, request)?.let { RankedRecord(record, it) }
                },
                requested,
                MAX_RESULT_ROWS
            ) { it.valueMinor }
            rankedRecords = selected.first
            tiesTruncated = selected.second
        } else if (request.operation == "category_ranking") {
            val categoryTotals = output.categories.map {
                CategoryTotal(it.categoryId, it.count, it.totalMinor)
            }
            val ordered = if (request.direction == "lowest") {
                categoryTotals.sortedWith(compareBy<CategoryTotal> { it.totalMinor }.thenBy { it.categoryId })
            } else {
                categoryTotals.sortedWith(compareByDescending<CategoryTotal> { it.totalMinor }.thenBy { it.categoryId })
            }
            val selected = includeBoundaryTies(ordered, request.limit, MAX_RESULT_ROWS) { it.totalMinor }
            rankedCategories = selected.first
            tiesTruncated = selected.second
        }
        val dayCount = if (request.operation == "average_per_calendar_day") {
            periodDays(request.startDate, request.endDate).toInt()
        } else null
        val denominator = when (request.operation) {
            "average_per_record" -> output.matchedCount
            "average_per_calendar_day" -> dayCount
            else -> null
        }
        val average = denominator?.takeIf { it > 0 }?.let {
            BigDecimal.valueOf(output.totalMinor)
                .divide(BigDecimal.valueOf(it.toLong()), 0, RoundingMode.HALF_UP)
                .longValueExact()
        }
        return Result(
            request = request,
            complete = output.complete && !tiesTruncated,
            scannedCount = output.scannedCount,
            matchedCount = output.matchedCount,
            totalMinor = output.totalMinor.takeIf {
                request.operation in setOf("sum", "average_per_record", "average_per_calendar_day")
            },
            averageMinor = average,
            denominatorCount = denominator,
            calendarDayCount = dayCount,
            rankedRecords = rankedRecords,
            rankedCategories = rankedCategories,
            periods = emptyList(),
            differenceMinor = null,
            percentChange = null,
            baseWasZero = false,
            tiesTruncated = tiesTruncated
        )
    }

    private fun <T> includeBoundaryTies(
        ordered: List<T>,
        requested: Int,
        maxRows: Int,
        value: (T) -> Long
    ): Pair<List<T>, Boolean> {
        if (ordered.size <= requested) return ordered to false
        val boundary = value(ordered[requested - 1])
        val end = ordered.indexOfLast { value(it) == boundary } + 1
        val selected = ordered.take(end)
        return selected.take(maxRows) to (selected.size > maxRows)
    }

    private fun contribution(record: Record, request: Request): Long? {
        request.recordType?.let { if (record.type != it) return null }
        return when (request.measure) {
            "amount" -> Money.toMinor(record.amount)
            "transfer_fee" -> if (record.type == 2) Money.toMinor(record.fee)?.takeIf { it > 0L } else null
            "spending_total" -> when (record.type) {
                0 -> Money.toMinor(record.amount)
                2 -> Money.toMinor(record.fee)?.takeIf { it > 0L }
                else -> null
            }
            else -> null
        }
    }

    private fun requiredDate(args: JSONObject, key: String): String =
        args.opt(key).let { value ->
            require(value is String && AiRecordEngine.validDate(value))
            value
        }

    private fun optionalDate(args: JSONObject, key: String): String? {
        if (!args.has(key) || args.isNull(key)) return null
        return requiredDate(args, key)
    }

    private fun optionalInt(args: JSONObject, key: String): Int? {
        if (!args.has(key) || args.isNull(key)) return null
        val value = args.get(key) as? Number ?: throw IllegalArgumentException(key)
        val parsed = value.toString().toLongOrNull() ?: throw IllegalArgumentException(key)
        require(parsed in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
        return parsed.toInt()
    }

    private fun ids(args: JSONObject, key: String): List<Long> {
        if (!args.has(key) || args.isNull(key)) return emptyList()
        val array = args.getJSONArray(key)
        require(array.length() <= MAX_FILTER_IDS)
        return (0 until array.length()).map { index ->
            val value = array.get(index) as? Number ?: throw IllegalArgumentException(key)
            value.toString().toLongOrNull()?.takeIf { it > 0L }
                ?: throw IllegalArgumentException(key)
        }.distinct()
    }

    private fun optionalMoney(args: JSONObject, key: String): Long? {
        if (!args.has(key) || args.isNull(key)) return null
        require(args.get(key) is String)
        return Money.parseYuan(args.getString(key))?.takeIf { it >= 0L }
            ?: throw IllegalArgumentException(key)
    }

    private fun periodDays(start: String, end: String): Long {
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
            isLenient = false
            timeZone = TimeZone.getTimeZone("UTC")
            calendar = java.util.GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.ROOT).apply {
                gregorianChange = java.util.Date(Long.MIN_VALUE)
            }
        }
        val startTime = requireNotNull(format.parse(start)).time
        val endTime = requireNotNull(format.parse(end)).time
        require(
            format.format(java.util.Date(startTime)) == start &&
                format.format(java.util.Date(endTime)) == end
        )
        val days = Math.floorDiv(endTime - startTime, 86_400_000L) + 1L
        require(days in 1L..MAX_PERIOD_DAYS)
        return days
    }
}
