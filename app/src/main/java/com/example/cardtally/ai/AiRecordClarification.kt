package com.example.cardtally.ai

import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.AiClarificationCard
import com.example.cardtally.network.MiniMaxConfig
import com.example.cardtally.state.AssetType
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
        val categoryHint: String? = null,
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

    enum class VisionSuggestionFailure {
        NO_RESPONSE, FENCE, JSON, FIELDS, AMOUNT, DATE
    }

    sealed interface VisionSuggestionResult {
        data class Success(val draft: Draft) : VisionSuggestionResult
        data class Failure(val reason: VisionSuggestionFailure) : VisionSuggestionResult
    }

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
        """账户|帐户|资产|银行卡|信用卡|储蓄卡|借记卡|医保卡|会员卡|用卡|刷卡|现金|零钱|余额|钱包|支付宝|微信|花呗|白条|云闪付|银联|不关联|不要关联|不用账户|没有账户|无账户|不用资产|没有资产|无资产|\baccount\b|\basset\b|\bcash\b|\bcard\b|\bwallet\b|\bbank\b|\balipay\b|\bwechat\b""",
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

    /** Strict one-record vision contract: no surrounding prose, local IDs, fees or extra keys. */
    fun parseVisionSuggestion(
        content: String,
        resolveCategoryChoice: ((String, Int) -> Long?)? = null,
        resolveAccountChoice: ((String, Int, String?) -> Long?)? = null
    ): Draft? = when (
        val result = parseVisionSuggestionResult(
            content,
            allowDirectoryChoices = resolveCategoryChoice != null || resolveAccountChoice != null,
            resolveCategoryChoice = resolveCategoryChoice,
            resolveAccountChoice = resolveAccountChoice
        )
    ) {
        is VisionSuggestionResult.Success -> result.draft
        is VisionSuggestionResult.Failure -> null
    }

    /** Parses once and returns only a fixed local failure category, never response content. */
    fun parseVisionSuggestionResult(
        content: String,
        allowDirectoryChoices: Boolean = false,
        resolveCategoryChoice: ((String, Int) -> Long?)? = null,
        resolveAccountChoice: ((String, Int, String?) -> Long?)? = null
    ): VisionSuggestionResult {
        if (content.isBlank()) {
            return VisionSuggestionResult.Failure(VisionSuggestionFailure.NO_RESPONSE)
        }
        val extraction = extractExplicit(content)
        if (!extraction.hadMarker || extraction.unclosed || extraction.bodies.size != 1 ||
            extraction.keptLines.any { it.isNotBlank() }
        ) return VisionSuggestionResult.Failure(VisionSuggestionFailure.FENCE)
        val obj = try {
            JSONObject(extraction.bodies.single().trim())
        } catch (_: Exception) {
            return VisionSuggestionResult.Failure(VisionSuggestionFailure.JSON)
        }
        val allowedKeys = setOf(
            "version", "action", "type", "date", "category_hint", "description", "amount",
            "amount_hint", "amount_approximate", "payment_hint",
            "category_choice", "account_choice", "account_evidence"
        )
        if (obj.keys().asSequence().any { it !in allowedKeys }) {
            return VisionSuggestionResult.Failure(VisionSuggestionFailure.FIELDS)
        }
        if (!allowDirectoryChoices &&
            setOf("category_choice", "account_choice", "account_evidence").any { obj.has(it) }
        ) return VisionSuggestionResult.Failure(VisionSuggestionFailure.FIELDS)
        if (jsonInt(obj, "version") != 1 || obj.optString("action") != "create_record") {
            return VisionSuggestionResult.Failure(VisionSuggestionFailure.FIELDS)
        }
        val type = jsonInt(obj, "type")?.takeIf { it == 0 || it == 1 }
            ?: return VisionSuggestionResult.Failure(VisionSuggestionFailure.FIELDS)
        for (key in setOf(
            "date", "category_hint", "description", "amount", "amount_hint", "payment_hint",
            "category_choice", "account_choice", "account_evidence"
        )) {
            if (obj.has(key) && !obj.isNull(key) && obj.opt(key) !is String) {
                val reason = when (key) {
                    "date" -> VisionSuggestionFailure.DATE
                    "amount", "amount_hint" -> VisionSuggestionFailure.AMOUNT
                    else -> VisionSuggestionFailure.FIELDS
                }
                return VisionSuggestionResult.Failure(reason)
            }
        }
        val description = obj.opt("description") as? String
        val categoryHint = obj.opt("category_hint") as? String
        val paymentHint = obj.opt("payment_hint") as? String
        val categoryChoice = (obj.opt("category_choice") as? String)
            ?.takeIf { it.isNotBlank() }
        val accountChoice = (obj.opt("account_choice") as? String)
            ?.takeIf { it.isNotBlank() }
        val accountEvidence = (obj.opt("account_evidence") as? String)
            ?.takeIf { it.isNotBlank() }
        if ((description?.length ?: 0) > 160 ||
            (categoryHint?.length ?: 0) > 64 ||
            (paymentHint?.length ?: 0) > 24 ||
            (categoryChoice?.length ?: 0) > 64 ||
            (accountChoice?.length ?: 0) > 64 ||
            (accountEvidence?.length ?: 0) > 160 ||
            (obj.has("amount_approximate") && obj.opt("amount_approximate") !is Boolean)
        ) return VisionSuggestionResult.Failure(VisionSuggestionFailure.FIELDS)

        val rawDate = (obj.opt("date") as? String)?.trim().orEmpty()
        val date = rawDate.takeIf { it.isNotEmpty() }
        if (date != null && !AiRecordEngine.validDate(date)) {
            return VisionSuggestionResult.Failure(VisionSuggestionFailure.DATE)
        }
        val money = parseMoneyFields(obj)
            ?: return VisionSuggestionResult.Failure(VisionSuggestionFailure.AMOUNT)
        return VisionSuggestionResult.Success(
            Draft(
                type = type,
                date = date,
                categoryHint = categoryHint?.trim()?.replace(whitespace, " ")
                    ?.takeIf { it.isNotEmpty() },
                description = description?.trim()?.takeIf { it.isNotEmpty() },
                amount = money.amount,
                amountHint = money.amountHint,
                paymentHint = paymentHint?.trim()?.replace(whitespace, " ")
                    ?.takeIf { it.isNotEmpty() },
                categoryId = categoryChoice?.let { resolveCategoryChoice?.invoke(it, type) },
                assetId = accountChoice?.let { resolveAccountChoice?.invoke(it, type, accountEvidence) }
            )
        )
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

    private val amountOnlySupplement = Regex(
        """^\s*(?:(?:大概|大约|差不多|约莫|估计|约|about|around|roughly)\s*)*(?:[¥￥]\s*)?\d{1,12}(?:\.\d{1,2})?\s*(?:块(?:钱)?|元|圆|毛|角|人民币|yuan|rmb|cny)?\s*(?:左右|吧|啊|哦|呀|就行|就可以)?[。.!！]*\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val typeOnlySupplement = Regex(
        """^\s*(?:类型|是|为)?\s*(?:支出|收入|转账|转帐|花销|消费)\s*(?:类型)?[。.!！]?\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val nonSupplementCreateVerbs = Regex(
        """买|购买|吃|喝|打车|坐车|停车|加油|缴费|交费|付了|付款|支付了|花了|消费|收入|收到|工资|奖金|报销|退款|还了|还款|借出|借入|预订|订了|点了|租了|用了|记一笔|记一下|帮我记|记录一下|新增|添加|午餐|早餐|晚餐|午饭|早饭|晚饭|咖啡|\bbought\b|\bbuy\b|\bpaid\b|\bpay\b|\bspent\b|\bspend\b|\breceived\b|\bearned\b|\bincome\b|\bexpense\b|\bsalary\b|\bbonus\b|\blunch\b|\bdinner\b|\bbreakfast\b|\bcoffee\b|\btaxi\b|\brecharge\b|\brefund\b""",
        RegexOption.IGNORE_CASE
    )

    fun hasApproximateWording(content: String): Boolean =
        approximateWording.containsMatchIn(content)

    fun hasAmountWording(content: String): Boolean {
        val text = content.trim()
        return moneyPattern.containsMatchIn(text) || approximateWording.containsMatchIn(text) ||
            pureAmount.matches(text) || amountOnlySupplement.matches(text)
    }

    private fun hasTransferDirectionCue(text: String): Boolean {
        if (listOf("转出", "转入", "转到", "转向", "转至", "转账", "转帐").any {
                text.contains(it)
            }
        ) return true
        val from = listOf("从", "由", "把", "将")
            .map { text.indexOf(it) }
            .filter { it >= 0 }
            .minOrNull() ?: return false
        val after = text.substring(from + 1)
        return after.contains("转")
    }

    private fun looksLikeFullTransferRequest(text: String): Boolean {
        if (listOf("从", "由", "把", "将").none { text.contains(it) }) return false
        val connectors = listOf(
            "转出到", "转出至", "转入到", "转入至", "转到", "转向", "转至", "转入",
            "往", "向", "到", "至"
        )
        return connectors.any { connector ->
            val index = text.lastIndexOf(connector)
            if (index < 0) return@any false
            val tail = text.substring(index + connector.length)
            val ranges = moneyPattern.findAll(tail).map { it.range }.toList()
            val builder = StringBuilder()
            var cursor = 0
            ranges.forEach { range ->
                builder.append(tail, cursor, range.first)
                cursor = range.last + 1
            }
            builder.append(tail, cursor, tail.length)
            var rest = builder.toString().trim()
                .trim('，', ',', '。', '；', ';', '！', '!', '？', '?', ' ', '\t')
            listOf("转账", "转帐", "转入", "转出", "转").forEach {
                if (rest.endsWith(it)) rest = rest.removeSuffix(it).trim()
            }
            rest.isNotEmpty()
        }
    }

    fun isSafeClarificationFollowUp(content: String): Boolean {
        val text = content.trim()
        if (!isClearClarificationSupplement(text)) return false
        if (amountOnlySupplement.matches(text) || typeOnlySupplement.matches(text) ||
            pureAmount.matches(text)
        ) return true
        if (nonSupplementCreateVerbs.containsMatchIn(text)) return false
        val hasMoney = moneyPattern.containsMatchIn(text) || pureAmount.matches(text)
        if ((hasMoney || text.contains("转账") || text.contains("转帐")) &&
            looksLikeFullTransferRequest(text)
        ) return false
        if (hasMoney) {
            return accountSupplement.containsMatchIn(text) ||
                typeSupplement.containsMatchIn(text) ||
                hasTransferDirectionCue(text) ||
                categorySupplement.containsMatchIn(text) ||
                dateSupplement.matches(text)
        }
        return true
    }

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
        if (hasTransferDirectionCue(text)) return true
        if (categorySupplement.containsMatchIn(text)) return true
        return dateSupplement.matches(text)
    }

    private data class ParsedMoneyFields(val amount: String?, val amountHint: String?)

    private fun isUnfilledMoneyValue(obj: JSONObject, key: String): Boolean {
        if (!obj.has(key)) return true
        val value = obj.opt(key)
        if (value == null || value === JSONObject.NULL) return true
        return value is String && value.trim().isEmpty()
    }

    /** Shared by generic and vision clarification parsing so both paths enforce one contract. */
    private fun parseMoneyFields(obj: JSONObject): ParsedMoneyFields? {
        val amountUnfilled = isUnfilledMoneyValue(obj, "amount")
        val hintUnfilled = isUnfilledMoneyValue(obj, "amount_hint")
        val amount = if (amountUnfilled) null else normalizeMoney(obj.opt("amount"))
        val hint = if (hintUnfilled) null else normalizeMoney(obj.opt("amount_hint"))
        if (!amountUnfilled && amount == null) return null
        if (!hintUnfilled && hint == null) return null
        val approxValue = obj.opt("amount_approximate")
        val approxText = approxValue?.toString()?.lowercase(Locale.ROOT).orEmpty()
        val explicitTrue = approxValue == true || approxText in setOf("true", "1")
        val explicitFalse = approxValue == false || approxText in setOf("false", "0")
        val hasValidHint = hint != null
        if (explicitFalse && hasValidHint) return null
        if (amount != null && hint != null && amount != hint) return null
        val approximate = explicitTrue || hasValidHint
        return ParsedMoneyFields(
            amount = if (approximate) null else amount,
            amountHint = hint ?: if (approximate) amount else null
        )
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
        val categoryHint = (obj.opt("category_hint") as? String)?.trim()?.replace(whitespace, " ")
            ?.takeIf { it.isNotEmpty() && it.length <= 64 }
        val money = parseMoneyFields(obj) ?: return null
        val amount = money.amount
        val amountHint = money.amountHint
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
            categoryHint = categoryHint,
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
            categoryHint = null,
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

/** Conservative local semantic hint, based on the user's raw request rather than model prose. */
internal object AiRecordLocalCategoryRecommendation {
    fun isEligible(type: Int?, rawUserText: String): Boolean {
        if (type != null && type != 0) return false
        if (rawUserText.isBlank()) return false
        if (!RecordClarificationProtocol.isSingleCreateIntent(rawUserText)) return false
        if (Regex(
                """(?:分类|类别|归到|记到|记在|放到|分类为|归类到|categorize as|category is|put it under)""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(rawUserText)
        ) return false
        if (Regex(
                """(?:不要|别|不想|不记|取消|not|don't|do not|never).{0,16}(?:餐饮|沙县小吃|分类|category|dining|restaurant)""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(rawUserText)
        ) return false
        if (Regex(
                """收入|报销|退款|退货|转账|转入|转出|还款|income|reimburs\w*|refund|return(?:ed)?|transfer|repay""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(rawUserText)
        ) return false
        val explicitExpenseCue = Regex(
            """买|购买|花了|花费|消费|支出|吃|喝|点了|付了|付款|支付|bought|buy|paid|spent|purchase|expense|lunch|dinner|breakfast""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(rawUserText)
        return explicitExpenseCue &&
            (AiRecordAnalysis.hasHighConfidenceDiningMerchant(rawUserText) ||
                AiRecordAnalysis.requiresMealScope(rawUserText))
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
        inputDraft: RecordClarificationProtocol.Draft,
        allowedCategoryIds: Set<Long> = emptySet(),
        allowedAssetIds: Set<Long> = emptySet(),
        paymentChannelHint: String? = null,
        forceApproximateAmount: Boolean = false,
        rawUserText: String = "",
        nowMillis: Long = System.currentTimeMillis(),
        visionCandidate: Boolean = false,
        priorCard: AiClarificationCard? = null,
        priorUserText: String? = null,
        explicitDirectoryAssetIds: Set<Long> = emptySet()
    ): AiClarificationCard {
        val prior = priorCard?.takeIf {
            it.ledgerId == ledgerId && it.sessionId == sessionId &&
                !it.isExpiredAt(nowMillis)
        }
        val effectiveType = (prior?.type ?: inputDraft.type)?.takeIf { it in 0..2 }
        val currentHasAmount = RecordClarificationProtocol.hasAmountWording(rawUserText)
        val draft = if (prior == null) {
            inputDraft
        } else {
            inputDraft.copy(
                type = effectiveType,
                date = prior.date ?: inputDraft.date,
                categoryId = prior.categoryId ?: inputDraft.categoryId,
                categoryHint = prior.categoryHint ?: inputDraft.categoryHint,
                description = prior.description ?: inputDraft.description,
                amount = when {
                    currentHasAmount ->
                        inputDraft.amount ?: if (inputDraft.amountHint == null) prior.amount else null
                    prior.amount != null -> prior.amount
                    prior.amountHint != null -> null
                    else -> inputDraft.amount
                },
                amountHint = when {
                    currentHasAmount ->
                        inputDraft.amountHint ?: if (inputDraft.amount == null) prior.amountHint else null
                    prior.amount != null -> prior.amountHint
                    prior.amountHint != null -> prior.amountHint
                    else -> inputDraft.amountHint
                },
                fee = if (effectiveType == 2) prior.fee else inputDraft.fee,
                paymentHint = prior.paymentHint ?: inputDraft.paymentHint,
                question = prior.question ?: inputDraft.question
            )
        }
        val type = effectiveType
        val priorCategory = prior?.categoryId?.takeIf { it == draft.categoryId }
        val carriedCategory = priorCategory != null
        var categoryId: Long? = null
        var categoryPath: String? = null
        var categoryIcon: String? = null
        var categorySuggested = carriedCategory && prior?.categorySuggested == true
        var categorySuggestionIds = if (carriedCategory) {
            prior?.categorySuggestionIds.orEmpty()
        } else emptyList()
        var categorySuggestionPaths = if (carriedCategory) {
            prior?.categorySuggestionPaths.orEmpty()
        } else emptyList()
        if (type != null && type != 2 && draft.categoryId != null &&
            (draft.categoryId in allowedCategoryIds || priorCategory != null)
        ) {
            val category = db.getLeafCategoriesByType(type).firstOrNull { it.id == draft.categoryId }
            if (category != null) {
                categoryId = category.id
                categoryPath = db.buildCategoryPathLabel(category.id) ?: category.name
                categoryIcon = category.icon
            }
        }
        if (categoryId == null && visionCandidate && type == 0) {
            val visionScope = runCatching {
                AiRecordAnalysis.localVisionCategoryRecommendationScope(
                    db, draft.description, draft.categoryHint
                )
            }.getOrNull()
            if (visionScope != null && visionScope.ids.isNotEmpty()) {
                categorySuggestionIds = visionScope.ids.take(5)
                categorySuggestionPaths = visionScope.ids.take(5).mapNotNull(visionScope.pathsById::get)
            }
        }
        if (categoryId == null && categorySuggestionIds.isEmpty() &&
            AiRecordLocalCategoryRecommendation.isEligible(type, rawUserText)
        ) {
            val scope = runCatching {
                AiRecordAnalysis.localCategoryRecommendationScope(db, rawUserText)
            }.getOrNull()
            if (scope != null) {
                categorySuggestionIds = scope.ids.take(5)
                categorySuggestionPaths = scope.ids.take(5).mapNotNull(scope.pathsById::get)
                if (!visionCandidate && type == 0 && scope.ids.size == 1) {
                    val candidate = db.getLeafCategoriesByType(0).firstOrNull { it.id == scope.ids.single() }
                    if (candidate != null) {
                        categoryId = candidate.id
                        categoryPath = scope.pathsById[candidate.id] ?: candidate.name
                        categoryIcon = candidate.icon
                        categorySuggested = true
                    }
                }
            }
        }
        // Only current-ledger assets enter the AI directory; a prior historical reference may
        // remain available locally for preservation while editing that existing record.
        val effectiveAssets = db.getLedgerAvailableAssets(ledgerId)
        val preservedIds = setOfNotNull(prior?.assetId, prior?.destinationAssetId)
        val preservedAssets = db.getAllAssets().filter { it.id in preservedIds }
        val assets = (effectiveAssets + preservedAssets).associateBy { it.id }
        val localAccounts = effectiveAssets.map {
            AiRecordLocalTransferAccounts.Account(it.id, it.name)
        }
        val localPayment = if (type == 0 && !visionCandidate) {
            val bankCards = effectiveAssets
                .filter { it.type == AssetType.BANK.databaseValue }
                .map {
                    AiRecordLocalPaymentAccounts.Account(
                        it.id, it.name, it.categoryLabel, it.categoryIconName
                    )
                }
            AiRecordLocalPaymentAccounts.resolve(rawUserText, bankCards, type)
        } else {
            AiRecordLocalPaymentAccounts.Matched()
        }
        val paymentHint = paymentChannelHint ?: draft.paymentHint
        val priorTransfer = prior?.takeIf { it.type == 2 }
        val priorExpenseAsset = prior?.takeIf { it.type != 2 }
        val asset: com.example.cardtally.model.Asset?
        var destination: com.example.cardtally.model.Asset? = null
        var assetResolved: Boolean
        if (type == 2) {
            val transferAssets = effectiveAssets.associateBy { it.id }
            val draftSourceId = draft.assetId
                ?.takeIf { it in allowedAssetIds && it in transferAssets }
            val draftDestinationId = draft.destinationAssetId
                ?.takeIf { it in allowedAssetIds && it in transferAssets && it != draftSourceId }
            val existingSource = priorTransfer?.assetId?.takeIf { it in transferAssets }
            val existingDestination = priorTransfer?.destinationAssetId
                ?.takeIf { it in transferAssets && it != existingSource }
            // Explicit transfer names take priority over model proposals; hand-picked old-card
            // values remain authoritative, and follow-ups never use model guess fallback.
            val matched = AiRecordLocalTransferAccounts.resolve(
                currentText = rawUserText,
                priorText = if (prior != null) priorUserText.orEmpty() else null,
                accounts = localAccounts,
                existingSourceId = existingSource,
                existingDestinationId = existingDestination,
                draftSourceId = draftSourceId,
                draftDestinationId = draftDestinationId
            )
            asset = matched.sourceId?.let(transferAssets::get)
            destination = matched.destinationId?.takeIf { it != asset?.id }?.let(transferAssets::get)
            assetResolved = asset != null
        } else {
            val priorNoAsset = priorExpenseAsset?.assetId == null &&
                priorExpenseAsset?.assetResolved == true
            asset = when {
                priorExpenseAsset?.assetId != null ->
                    priorExpenseAsset?.assetId?.takeIf { it in assets }?.let(assets::get)
                priorNoAsset -> null
                localPayment.assetId != null ->
                    localPayment.assetId?.takeIf { it in assets }?.let(assets::get)
                localPayment.explicitMention -> null
                paymentHint == null || visionCandidate ||
                    (draft.assetId != null && draft.assetId in explicitDirectoryAssetIds) ->
                    draft.assetId?.takeIf { it in allowedAssetIds }?.let(assets::get)
                else -> null
            }
            assetResolved = asset != null || priorNoAsset
        }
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
            categoryHint = draft.categoryHint,
            categoryPath = categoryPath,
            categoryIcon = categoryIcon,
            categorySuggested = categorySuggested,
            categorySuggestionIds = categorySuggestionIds,
            categorySuggestionPaths = categorySuggestionPaths,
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
            question = if (type == 2) null else draft.question,
            isVisionCandidate = visionCandidate
        )
    }

    /**
     * Merchant/category semantics are derived only from the original user text and the local
     * expense-leaf catalog. The resulting local suggestion is never a model source or write grant.
     */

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
