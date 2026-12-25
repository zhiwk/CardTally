package com.example.cardtally.ai

/** Values explicitly parsed from the current user message for a context-setting request. */
data class AiContextProposal(
    val windowTokens: Int? = null,
    val triggerPercent: Int? = null
) {
    val isEmpty: Boolean get() = windowTokens == null && triggerPercent == null
}

sealed class AiContextCommand {
    data class Set(val proposal: AiContextProposal) : AiContextCommand()
    object MissingValues : AiContextCommand()
}

/**
 * Local-only parser for explicit context-setting instructions in the current user message.
 * It never reads history/model replies, never calls a model, and rejects financial wording/amounts.
 */
object AiContextCommandParser {
    private val chineseVerbs = listOf(
        "设置", "设为", "设成", "改成", "改为", "修改", "调整", "调成", "调到", "调为",
        "更新", "配置", "填入", "填写", "保存为", "改一下", "设为", "设置为"
    )
    private val englishVerb = Regex("""\b(set|change|update|adjust|configure|modify|fill)\b""")
    private val chineseQuestion = Regex("""(吗|是多少|多少|怎么|如何|是什么|哪里|在哪|在哪儿|何处)""")
    private val englishQuestion = Regex("""\b(what|how|which|when|why|where)\b""")
    private val pastNarrative = Regex("""(?:调整|设置|修改|更新|更改|改|调|配置)(?:了|过)""")
    private val oldSource = Regex("""(?:从|由|自|\bfrom\b)""")
    private val targetNumber = Regex(
        """(?:调整为|调整到|调整成|调整|设置为|设定为|设置为|设置成|设置|更新为|更新成|更新|填写为|保存为|改为|改成|改到|改至|调为|调到|调成|调至|设为|设成|变为|变成|修改为|配置为|到|\bto\b)\s*[:=：]?\s*(\d{1,8})""",
        RegexOption.IGNORE_CASE
    )
    private val financialWords = listOf(
        "预算", "支出", "收入", "转账", "余额", "账本", "账单", "消费", "分类", "资产",
        "记录", "记一笔", "金额", "元", "块", "￥", "¥",
        "budget", "expense", "income", "transfer", "balance", "ledger", "record",
        "amount", "yuan", "rmb", "cny", "dollar", "spending", "payment", "salary"
    )
    private val windowTerms = listOf(
        "上下文窗口上限", "上下文窗口", "上下文上限", "上下文长度", "模型窗口上限", "模型窗口", "窗口上限", "窗口",
        "context window limit", "context window", "context limit", "window limit", "context length", "window"
    )
    private val triggerTerms = listOf(
        "压缩触发比例", "压缩触发百分比", "压缩触发阈值", "触发比例", "触发百分比", "触发阈值",
        "compression trigger percentage", "compression trigger percent", "compression trigger ratio",
        "compaction trigger percentage", "compaction trigger percent", "compaction trigger ratio",
        "context trigger percentage", "context trigger percent", "context trigger ratio", "context trigger",
        "compression trigger", "compaction trigger", "trigger percentage", "trigger percent", "trigger ratio"
    )
    // Legacy retained-target wording is still recognized so old instructions never reach chat/record tools.
    private val legacyTargetTerms = listOf(
        "压缩后保留目标", "压缩保留目标", "上下文保留目标", "压缩目标", "保留目标", "压缩下限",
        "retained target after compaction", "retention target after compaction", "compression retained target",
        "retention target", "retained target", "compression target", "context retained target",
        "target tokens", "retained tokens", "keep target"
    )
    private val genericContextTerms = listOf(
        "上下文参数", "上下文设置", "上下文压缩设置", "压缩设置", "上下文配置",
        "context settings", "context setting", "context parameters", "context config",
        "context compaction settings", "context compaction"
    )
    fun parse(input: String): AiContextCommand? {
        val raw = input.trim()
        if (raw.isEmpty() || raw.length > 500) return null
        val text = raw.replace(Regex("""(?<=\d)[,，](?=\d)"""), "")
        val lower = text.lowercase()
        if (looksLikeQuestion(raw, lower)) return null
        if (containsFinancialWord(lower)) return null
        if (pastNarrative.containsMatchIn(lower)) return null

        val hasWindow = findTerm(lower, windowTerms) != null
        val hasTrigger = findTerm(lower, triggerTerms) != null
        val hasLegacyTarget = findTerm(lower, legacyTargetTerms) != null &&
            containsAny(
                lower,
                listOf("上下文", "压缩", "context", "compression", "compaction", "默认", "default")
            )
        // A plain "trigger" needs context/compression wording, and a plain target needs it too.
        val specificTerm = hasWindow || hasTrigger || hasLegacyTarget
        val genericTerm = findTerm(lower, genericContextTerms) != null
        val genericWindow = extractGenericContextWindow(text.lowercase())
        if (!specificTerm && !genericTerm && genericWindow == null) return null

        val hasChineseVerb = chineseVerbs.any { verb ->
            var from = 0
            while (true) {
                val index = lower.indexOf(verb, from)
                if (index < 0) break
                // A bare noun phrase ending in “设置” is not an explicit instruction.
                if (!(verb == "设置" && index + verb.length == lower.length)) return@any true
                from = index + 1
            }
            false
        }
        val hasVerb = hasChineseVerb || englishVerb.containsMatchIn(lower)
        val hasAssignment = Regex("""(?:上下文|窗口|触发|保留|压缩|context|window|trigger|target|retain)[^0-9]{0,16}[=:：]""")
            .containsMatchIn(lower)
        if (!hasVerb && !hasAssignment) return null

        val window = extractNumberAfter(text.lowercase(), windowTerms, triggerTerms + legacyTargetTerms)
            ?: genericWindow
        val trigger = if (hasTrigger) {
            extractNumberAfter(text.lowercase(), triggerTerms, windowTerms + legacyTargetTerms)
        } else null
        val proposal = AiContextProposal(window, trigger)
        return if (proposal.isEmpty) AiContextCommand.MissingValues else AiContextCommand.Set(proposal)
    }

    private fun looksLikeQuestion(raw: String, lower: String): Boolean =
        raw.contains('?') || raw.contains('？') ||
            chineseQuestion.containsMatchIn(raw) || englishQuestion.containsMatchIn(lower)

    private fun containsFinancialWord(lower: String): Boolean =
        financialWords.any { lower.contains(it) }

    private fun containsAny(lower: String, terms: List<String>): Boolean =
        terms.any { lower.contains(it) }

    private fun findTerm(lower: String, terms: List<String>): String? {
        var best: String? = null
        var bestIndex = Int.MAX_VALUE
        for (term in terms) {
            val index = lower.indexOf(term)
            if (index >= 0 && (index < bestIndex || (index == bestIndex && term.length > (best?.length ?: 0)))) {
                best = term
                bestIndex = index
            }
        }
        return best
    }

    private fun extractNumberAfter(
        lower: String,
        terms: List<String>,
        stopTerms: List<String>
    ): Int? {
        val term = findTerm(lower, terms) ?: return null
        val start = lower.indexOf(term) + term.length
        val rest = lower.substring(start)
        val stopIndex = stopTerms
            .mapNotNull { stop -> rest.indexOf(stop).takeIf { it >= 0 } }
            .minOrNull()
        val segment = if (stopIndex != null) rest.substring(0, stopIndex) else rest
        // "from 75 to 70" / "从75改为70" must use the explicit target, never the old value.
        targetNumber.find(segment)?.let { match ->
            return match.groupValues[1].toIntOrNull()
        }
        if (oldSource.containsMatchIn(segment)) return null
        val match = Regex("""\d{1,8}""").find(segment) ?: return null
        return match.value.toIntOrNull()
    }

    private fun extractGenericContextWindow(lower: String): Int? {
        val match = Regex(
            """(?:上下文|context)(?:参数|设置)?\s*(?:设为|设置?为|设成|改成|改为|调到|调成|调整为?|到|=|:|to)\s*(\d{1,8})"""
        ).find(lower) ?: return null
        return match.groupValues[1].toIntOrNull()
    }
}
