package com.example.cardtally.ai

import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.AiClarificationCard
import com.example.cardtally.network.MiniMaxConfig
import com.example.cardtally.util.Money
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/** Parses the model's local-only structured clarification block and never trusts it as authorization. */
internal object RecordClarificationProtocol {
    data class Draft(
        val type: Int? = null,
        val date: String? = null,
        val categoryId: Long? = null,
        val description: String? = null,
        val amount: String? = null,
        val amountHint: String? = null,
        val assetId: Long? = null,
        val destinationAssetId: Long? = null,
        val fee: String? = null,
        val paymentHint: String? = null,
        val question: String? = null
    )

    data class Parsed(
        val visibleText: String,
        val draft: Draft?,
        val hadMarker: Boolean,
        val malformed: Boolean
    )

    private data class Extraction(
        val keptLines: List<String>,
        val bodies: List<String>,
        val hadMarker: Boolean,
        val unclosed: Boolean
    )

    private val explicitFence = Regex("""^\s*```\s*cardtally-clarification\s*$""", RegexOption.IGNORE_CASE)
    private val closingFence = Regex("""^\s*```\s*$""")
    private val whitespace = Regex("""\s+""")
    private val questionWords = Regex(
        """[?？]|多少|哪些|哪个|什么|怎么|如何|为什么|是否|有没有|吗|呢|\bwhat\b|\bwhich\b|\bhow\b|\bwhy\b|\bwhen\b|\bwhere\b|\bshow\b""",
        RegexOption.IGNORE_CASE
    )
    private val nonCreateWords = Regex(
        """查询|查一下|查查|查找|搜索|列出|明细|清单|列表|统计|汇总|分析|建议|预算|趋势|报表|复盘|对比|解释|示例|例如|比如|如果|假设|修改|更新|删除|删掉|改一下|改成|改为|撤销|分类管理|新增分类|新建分类|添加分类|\bexplain\b|\bexample\b|\bfor example\b|\bhow to\b|\bwhat is\b|\badvice\b|\banaly[sz]e\b|\banalysis\b|\breview\b|\bsuggest\w*\b|\brecommend\w*\b|\btips?\b|\bbudget\b|\btrend\b|\breport\b|\bcompare\b|\bupdate\b|\bdelete\b|\bremove\b|\bmodify\b|\bedit\b|\bquery\b|\bsearch\b|\bfind\b|\blist\b|\bshow\b""",
        RegexOption.IGNORE_CASE
    )
    private val createVerbs = Regex(
        """买|购买|购|吃|喝|打车|坐车|地铁|公交|停车|加油|充值|缴费|交费|付了|付款|支付了|花了|消费|支出|收入|收到|工资|奖金|报销|退款|转账|转入|转出|还了|还款|借出|借入|预订|订了|点了|租了|用了|记一笔|记一下|帮我记|记录一下|新增一笔|添加一笔|新增|添加|\bbought\b|\bbuy\b|\bpaid\b|\bpay\b|\bspent\b|\bspend\b|\breceived\b|\bearned\b|\bincome\b|\bexpense\b|\btransfer(?:red)?\b|\bsent\b|\bsalary\b|\bbonus\b|\blunch\b|\bdinner\b|\bbreakfast\b|\bcoffee\b|\btaxi\b|\brecharge\b|\brefund\b|\brecord (?:a|an|this|my)\b|\badd (?:a|an|this|my)\b|\blog (?:a|an|this|my)\b|\bnew (?:record|expense|income)\b""",
        RegexOption.IGNORE_CASE
    )
    private val moneyPattern = Regex(
        """\d+(?:\.\d{1,2})?\s*(?:块(?:钱)?|元|圆|毛|角|人民币)|\d+(?:\.\d{1,2})?\s*(?:yuan|rmb|cny)|[¥￥]\s*\d+(?:\.\d{1,2})?""",
        RegexOption.IGNORE_CASE
    )
    private val approximateWording = Regex(
        """大概|大约|差不多|约莫|左右|估计|估摸|可能|不到|来块|多块|多点|\d+\s*来\s*(?:块|元)|约\s*(?:\d|[¥￥])|approximately|approx\.?|about|around|roughly|maybe|~|≈""",
        RegexOption.IGNORE_CASE
    )
    private val paymentChannels = listOf(
        "支付宝", "余额宝", "微信支付", "微信", "零钱通", "花呗", "白条",
        "云闪付", "银联", "信用卡", "储蓄卡", "借记卡", "银行卡", "银行",
        "Alipay", "WeChat Pay", "WeChat", "UnionPay", "credit card",
        "debit card", "bank card", "bank", "PayPal", "Apple Pay", "Google Pay"
    ).sortedByDescending { it.length }
    private val pureChatOrCancel = Regex(
        """^(?:你好|您好|谢谢|多谢|感谢|好的|好吧|行|行吧|可以|没问题|算了|取消|不用|不用了|不要了|关闭|退出|确认|是的|对|嗯|嗯嗯|ok(?:ay)?|thanks?(?: you)?|cancel|stop|never mind|hello|hi|hey|confirm|yes|no)[!！。.,，~～\s]*$""",
        RegexOption.IGNORE_CASE
    )
    private val accountSupplement = Regex(
        """账户|帐户|银行卡|信用卡|储蓄卡|借记卡|医保卡|会员卡|用卡|刷卡|现金|零钱|余额|钱包|支付宝|微信|花呗|白条|云闪付|银联|不关联|不要关联|不用账户|没有账户|无账户|\baccount\b|\bcash\b|\bcard\b|\bwallet\b|\bbank\b|\balipay\b|\bwechat\b""",
        RegexOption.IGNORE_CASE
    )
    private val typeSupplement = Regex(
        """支出|收入|转账|花销|消费|\bincome\b|\bexpense\b|\btransfer\b""",
        RegexOption.IGNORE_CASE
    )
    private val categorySupplement = Regex(
        """医疗|药品|药|餐饮|交通|购物|娱乐|教育|住房|工资|奖金|分类|类别|\bcategory\b|\bmedical\b|\bfood\b|\btransport\b|\bshopping\b""",
        RegexOption.IGNORE_CASE
    )
    private val dateSupplement = Regex(
        """^(?:是|在|用|就|改成|改为|日期是|时间)?\s*(?:今天|昨天|前天|明天|今天吧|昨天吧|前天吧|明天吧|20\d{2}[-/年]\d{1,2}[-/月]\d{1,2}日?|\d{1,2}[-/月]\d{1,2}[日号]?|today|yesterday|tomorrow)(?:吧|啊|哦|呀|就行|就可以|的)?[。.!！]*$""",
        RegexOption.IGNORE_CASE
    )
    private val pureAmount = Regex(
        """^\s*[¥￥]?\s*\d+(?:\.\d{1,2})?\s*(?:块(?:钱)?|元|圆|毛|角|人民币|yuan|rmb|cny)?\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val supplementCancelPrefix = Regex(
        """^(?:取消|算了|不用了|不要了|关闭|退出)""",
        RegexOption.IGNORE_CASE
    )

    fun parse(content: String): Parsed {
        val extraction = extractExplicit(content)
        if (!extraction.hadMarker) return Parsed(content, null, false, false)
        val visible = extraction.keptLines.joinToString("\n").trim()
        if (extraction.unclosed || extraction.bodies.size != 1) {
            return Parsed(visible, null, true, true)
        }
        val draft = parseDraft(extraction.bodies.single())
            ?: return Parsed(visible, null, true, true)
        return Parsed(visible, draft, true, false)
    }

    /** Removes only the unique explicit clarification fence without parsing JSON. */
    fun stripExplicitMarkerIfPresent(content: String): String? {
        val extraction = extractExplicit(content)
        if (!extraction.hadMarker) return null
        return extraction.keptLines.joinToString("\n").trim()
    }

    fun stripForDisplay(content: String): String =
        stripExplicitMarkerIfPresent(content) ?: content

    private fun extractExplicit(content: String): Extraction {
        val normalized = content.replace("\r\n", "\n")
        val lines = normalized.split('\n')
        val kept = mutableListOf<String>()
        val bodies = mutableListOf<String>()
        var hadMarker = false
        var unclosed = false
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            if (explicitFence.matches(line)) {
                hadMarker = true
                index++
                val body = mutableListOf<String>()
                var closed = false
                while (index < lines.size) {
                    if (closingFence.matches(lines[index])) {
                        closed = true
                        index++
                        break
                    }
                    body.add(lines[index])
                    index++
                }
                if (!closed) unclosed = true
                bodies.add(body.joinToString("\n"))
            } else {
                kept.add(line)
                index++
            }
        }
        return Extraction(kept, bodies, hadMarker, unclosed)
    }

    /** True only for an explicit single new-record request, never queries/examples/edits. */
    fun isSingleCreateIntent(content: String): Boolean {
        val text = content.trim()
        if (text.isEmpty()) return false
        if (questionWords.containsMatchIn(text)) return false
        if (nonCreateWords.containsMatchIn(text)) return false
        return createVerbs.containsMatchIn(text) || moneyPattern.containsMatchIn(text)
    }

    fun hasApproximateWording(content: String): Boolean =
        approximateWording.containsMatchIn(content)

    /** Local channel mention that must never be mapped to a guessed local account. */
    fun paymentChannelHint(content: String): String? =
        paymentChannels.firstOrNull { content.contains(it, ignoreCase = true) }

    /**
     * Conservative one-turn continuation detector: only clear field-like supplements qualify;
     * queries, edits, advice, greetings, cancels and ordinary chat stay normal new turns.
     */
    fun isClearClarificationSupplement(content: String): Boolean {
        val text = content.trim()
        if (text.isEmpty()) return false
        if (questionWords.containsMatchIn(text)) return false
        if (nonCreateWords.containsMatchIn(text)) return false
        if (pureChatOrCancel.matches(text)) return false
        if (supplementCancelPrefix.containsMatchIn(text)) return false
        if (moneyPattern.containsMatchIn(text) || approximateWording.containsMatchIn(text) ||
            pureAmount.matches(text)
        ) return true
        if (paymentChannelHint(text) != null) return true
        if (accountSupplement.containsMatchIn(text)) return true
        if (typeSupplement.containsMatchIn(text)) return true
        if (categorySupplement.containsMatchIn(text)) return true
        return dateSupplement.matches(text)
    }

    private fun parseDraft(raw: String): Draft? {
        val obj = try {
            JSONObject(raw.trim())
        } catch (_: Exception) {
            return null
        }
        if (jsonInt(obj, "version") != 1) return null
        if (obj.optString("action") != "create_record") return null
        val type = jsonInt(obj, "type")?.takeIf { it in 0..2 }
        val date = (obj.opt("date") as? String)?.trim()?.takeIf { AiRecordEngine.validDate(it) }
        val categoryId = jsonId(obj, "category_id")
        val description = (obj.opt("description") as? String)?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= 2000 }
        val rawAmount = normalizeMoney(obj.opt("amount"))
        val rawHint = normalizeMoney(obj.opt("amount_hint"))
        val approxValue = obj.opt("amount_approximate")
        val approximate = approxValue == true ||
            (approxValue?.toString()?.lowercase(Locale.ROOT) ?: "") in setOf("true", "1") ||
            obj.has("amount_hint")
        val amount = if (approximate) null else rawAmount
        val amountHint = rawHint ?: if (approximate) rawAmount else null
        val assetId = jsonId(obj, "asset_id")
        val destinationAssetId = jsonId(obj, "destination_asset_id")
        val fee = if (obj.has("fee")) {
            normalizeMoneyAllowZero(obj.opt("fee")) ?: return null
        } else null
        val paymentHint = (obj.opt("payment_hint") as? String)
            ?.trim()?.replace(whitespace, " ")?.takeIf { it.isNotEmpty() && it.length <= 24 }
        val question = (obj.opt("question") as? String)
            ?.trim()?.replace(whitespace, " ")?.takeIf { it.isNotEmpty() && it.length <= 240 }
        return Draft(
            type = type,
            date = date,
            categoryId = categoryId,
            description = description,
            amount = amount,
            amountHint = amountHint,
            assetId = assetId,
            destinationAssetId = destinationAssetId,
            fee = fee,
            paymentHint = paymentHint,
            question = question
        )
    }

    private fun jsonInt(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val value = obj.opt(key) as? Number ?: return null
        val double = value.toDouble()
        if (!double.isFinite() || double != double.toInt().toDouble()) return null
        return double.toInt()
    }

    private fun jsonId(obj: JSONObject, key: String): Long? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val value = obj.opt(key) as? Number ?: return null
        val double = value.toDouble()
        if (!double.isFinite() || double != double.toLong().toDouble()) return null
        return double.toLong().takeIf { it > 0L }
    }

    fun normalizeMoney(value: Any?): String? {
        if (value !is String && value !is Number) return null
        val minor = Money.parseYuan(value.toString()) ?: return null
        if (minor <= 0L) return null
        if (Money.toMinor(Money.toMajorDouble(minor)) != minor) return null
        return Money.formatYuan(minor)
    }

    fun normalizeMoneyAllowZero(value: Any?): String? {
        if (value !is String && value !is Number) return null
        val minor = Money.parseYuan(value.toString()) ?: return null
        if (minor < 0L) return null
        if (Money.toMinor(Money.toMajorDouble(minor)) != minor) return null
        return Money.formatYuan(minor)
    }

    /**
     * Validates create_record arguments with the same field rules used by the engine, while
     * turning them into a local draft (IDs are still filtered by current-turn tool sources).
     */
    fun draftFromCreateArguments(args: JSONObject): Draft? {
        val allowed = setOf(
            "date", "amount", "type", "category_id", "asset_id",
            "destination_asset_id", "fee", "description"
        )
        if (args.keys().asSequence().any { it !in allowed }) return null
        val type = jsonInt(args, "type")?.takeIf { it in 0..2 } ?: return null
        val date = (args.opt("date") as? String)?.takeIf { AiRecordEngine.validDate(it) }
            ?: return null
        if (!args.has("amount") || args.get("amount") !is String) return null
        val amount = normalizeMoney(args.getString("amount")) ?: return null
        if (type == 2 && args.has("category_id")) return null
        if (type != 2 && args.has("destination_asset_id")) return null
        val categoryId = when {
            !args.has("category_id") -> null
            args.isNull("category_id") -> return null
            else -> jsonId(args, "category_id") ?: return null
        }
        val assetId = when {
            !args.has("asset_id") -> null
            args.isNull("asset_id") -> null
            else -> jsonId(args, "asset_id") ?: return null
        }
        val destinationAssetId = when {
            !args.has("destination_asset_id") -> null
            args.isNull("destination_asset_id") -> return null
            else -> jsonId(args, "destination_asset_id") ?: return null
        }
        val fee: String?
        if (args.has("fee")) {
            val raw = args.opt("fee")
            if (raw !is String) return null
            val minor = Money.parseYuan(raw) ?: return null
            val normalized = normalizeMoneyAllowZero(raw) ?: return null
            if (type != 2 && minor != 0L) return null
            fee = if (type == 2) normalized else null
        } else {
            fee = null
        }
        val description = if (args.has("description")) {
            val raw = args.opt("description")
            if (raw !is String || raw.length > 2000) return null
            raw.trim().takeIf { it.isNotEmpty() }
        } else null
        return Draft(
            type = type,
            date = date,
            categoryId = categoryId,
            description = description,
            amount = amount,
            amountHint = null,
            assetId = assetId,
            destinationAssetId = destinationAssetId,
            fee = fee,
            paymentHint = null,
            question = null
        )
    }
}

/** Local validation of a parsed clarification against the current ledger's real rows and turn results. */
internal object AiRecordClarificationFactory {
    /** Kept only in live memory for active-card validation; never persisted in cards or backups. */
    fun configFingerprint(config: MiniMaxConfig): String {
        val normalized = config.normalized()
        val value = listOf(
            normalized.requestUrl, normalized.model, normalized.thinkingEffort.storageValue, normalized.apiKey
        ).joinToString("\u0000")
        return MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    fun createCard(
        db: DatabaseHelper,
        ledgerId: Long,
        sessionId: Long,
        draft: RecordClarificationProtocol.Draft,
        allowedCategoryIds: Set<Long> = emptySet(),
        allowedAssetIds: Set<Long> = emptySet(),
        paymentChannelHint: String? = null,
        forceApproximateAmount: Boolean = false,
        nowMillis: Long = System.currentTimeMillis()
    ): AiClarificationCard {
        val type = draft.type?.takeIf { it in 0..2 }
        var categoryId: Long? = null
        var categoryPath: String? = null
        var categoryIcon: String? = null
        if (type != null && type != 2 && draft.categoryId != null &&
            draft.categoryId in allowedCategoryIds
        ) {
            val category = db.getLeafCategoriesByType(type).firstOrNull { it.id == draft.categoryId }
            if (category != null) {
                categoryId = category.id
                categoryPath = db.buildCategoryPathLabel(category.id) ?: category.name
                categoryIcon = category.icon
            }
        }
        // Validate against the same active-asset scope used by the local picker/pool.
        val assets = (db.getAllAssets() + db.getAllAssets(ledgerId)).associateBy { it.id }
        val paymentHint = paymentChannelHint ?: draft.paymentHint
        // A payment channel hint is never mapped to a guessed local account; the user chooses locally.
        val asset = if (paymentHint == null) {
            draft.assetId?.takeIf { it in allowedAssetIds }?.let(assets::get)
        } else null
        val destination = if (type == 2 && paymentHint == null) {
            draft.destinationAssetId
                ?.takeIf { it in allowedAssetIds && it != asset?.id }
                ?.let(assets::get)
        } else null
        val assetResolved = asset != null
        val amount = if (forceApproximateAmount) null else draft.amount
        val amountHint = if (forceApproximateAmount) {
            draft.amountHint ?: draft.amount
        } else draft.amountHint
        return AiClarificationCard(
            id = UUID.randomUUID().toString(),
            ledgerId = ledgerId,
            sessionId = sessionId,
            createdAtMillis = nowMillis,
            type = type,
            date = draft.date,
            categoryId = categoryId,
            categoryPath = categoryPath,
            categoryIcon = categoryIcon,
            description = draft.description,
            amount = amount,
            amountHint = amountHint,
            assetId = asset?.id,
            assetName = asset?.name,
            assetResolved = assetResolved,
            destinationAssetId = destination?.id,
            destinationAssetName = destination?.name,
            fee = if (type == 2) draft.fee ?: "0.00" else "0.00",
            paymentHint = paymentHint,
            question = draft.question
        )
    }

    /** Builds the existing single create_record proposal only from explicit local card state. */
    fun buildCreateCall(card: AiClarificationCard): RecordToolProtocol.Call? {
        if (!card.isComplete()) return null
        val type = card.type?.takeIf { it in 0..2 } ?: return null
        val date = card.date?.takeIf { AiRecordEngine.validDate(it) } ?: return null
        val amount = RecordClarificationProtocol.normalizeMoney(card.amount) ?: return null
        val args = JSONObject().put("type", type).put("date", date).put("amount", amount)
        if (type == 2) {
            val source = card.assetId ?: return null
            val destination = card.destinationAssetId?.takeIf { it != source } ?: return null
            val fee = RecordClarificationProtocol.normalizeMoneyAllowZero(card.fee) ?: return null
            args.put("asset_id", source)
                .put("destination_asset_id", destination)
                .put("fee", fee)
        } else {
            val category = card.categoryId ?: return null
            args.put("category_id", category)
            if (card.assetId != null) args.put("asset_id", card.assetId) else args.put("asset_id", JSONObject.NULL)
        }
        card.description?.takeIf { it.isNotBlank() }?.let { args.put("description", it) }
        return RecordToolProtocol.Call(
            id = "clarification-${card.id}",
            name = "create_record",
            arguments = args.toString()
        )
    }
}
