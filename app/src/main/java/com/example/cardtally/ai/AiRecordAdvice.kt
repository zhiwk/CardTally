package com.example.cardtally.ai

/** Presentation only: ambiguous requests and explicit requests for rows keep the native receipt inline. */
internal object AiRecordAdvice {
    private val advice = Regex(
        "建议|分析|复盘|" +
            "(?:怎么|怎样|如何)(?:才能|才|能)?(?:省|控制|减少)|" +
            "(?:哪里|哪儿)(?:能|可以|才)?(?:省|减少)|" +
            "省(?:点|一点|一些|下)?钱|省钱|" +
            "(?:哪些|什么|哪里|哪儿)[^，,。.!！?？；;\\n]{0,8}" +
            "(?:开销|支出|花费|消费|钱|账单)[^，,。.!！?？；;\\n]{0,8}" +
            "(?:可以|能|该|应该|值得)?(?:砍|省|减少|削减|控制)|" +
            "(?:哪些|什么|哪里|哪儿)[^，,。.!！?？；;\\n]{0,8}" +
            "(?:钱|开销|支出|花费|消费)[^，,。.!！?？；;\\n]{0,6}" +
            "(?:不该|不应该|不必|不需要|可以避免|应避免)[^，,。.!！?？；;\\n]{0,4}(?:花|买|支出|消费)?|" +
            "(?:不该|不应该|不必|没必要)(?:再)?(?:花|买)|" +
            """\b(?:advice|analy[sz]e|analysis|review|tips|recommend\w*|suggest\w*|cut back|spend less|save money)\b|""" +
            """\bwhere can i (?:save|cut|reduce)\b|""" +
            """\b(?:which|what) (?:expenses?|spending|bills?)\b[^.!?\n]{0,32}\b(?:cut|reduce|avoid)\b""",
        RegexOption.IGNORE_CASE
    )
    private val chineseNoAdvice = Regex(
        "(?:不需要|不用|不必|不要|不|别|无需|无须)\\s*(?:再|直接)?\\s*" +
            "(?:给|做|出|提供)?\\s*(?:我)?\\s*(?:任何)?\\s*(?:建议|分析|复盘|评估)"
    )
    private val englishNoAdvice = Regex(
        """\b(?:(?:don't|do not|no need to)\s+(?:give|provide|offer)?\s*(?:me\s+)?(?:any\s+)?(?:advice|analysis|review|tips|suggestions?)|no\s+(?:advice|analysis|review|tips|suggestions?))\b[^,.!?\n]*""",
        RegexOption.IGNORE_CASE
    )
    private const val receiptNoun = "(?:账单|明细|记录|交易)"
    private const val itemizedTerms = "(?:逐笔|每一?笔|一笔笔)"
    private const val clauseText = """[^，,、。.!！?？；;\n]"""
    // A handover request ends at the object or recipient; “根据明细给我建议” asks for advice only.
    private const val requestBoundary = """\s*(?=[，,、。.!！?？；;\n]|并|再|然后|(?:和|及|以及)\s*(?:建议|分析|复盘)|$)"""
    private val chineseItemized = Regex(
        // Group 1 negates only the immediately attached detail request, not another clause.
        """((?:不需要|不用|不必|不要|不|别|无[需须])\s*(?:再|直接)?\s*(?:[把将]$clauseText{0,16}?)?(?:$itemizedTerms\s*)?)?""" +
            """(?:$itemizedTerms|(?:哪|某|这|那|该)一?笔|账单(?:编号)?\s*[#＃]?\s*\d+|""" +
            """(?:列|展示|显示|看看|给我看)$clauseText{0,16}(?:$receiptNoun|每一笔)|""" +
            """(?:查|看)$clauseText{0,12}(?:明细|一笔账单)|""" +
            """$receiptNoun\s*(?:直接)?(?:发|列|提供)?给我(?:看看?)?$requestBoundary|""" +
            """(?:发)?给我(?!\s*(?:根据|依据|基于|参考|结合|按|用))(?:(?!给我)$clauseText){0,16}$receiptNoun$requestBoundary)"""
    )
    private val englishItemized = Regex(
        """\b(?:itemi[sz]\w*|line items?|each (?:bill|record|transaction)|""" +
            """(?:this|that|which) (?:bill|record|transaction)|(?:bill|record|transaction)\s*#?\s*\d+|""" +
            """(?:list|show)\b[^.!?\n]{0,48}\b(?:bills?|records?|transactions?|details))\b""",
        RegexOption.IGNORE_CASE
    )
    private val englishNoList = Regex(
        """\b(?:don't|do not|no need to)\s+(?:list|show|itemi[sz]e)\b[^,.!?\n]*""",
        RegexOption.IGNORE_CASE
    )
    private val explicitReplyIntent = Regex(
        """明细|详情|逐笔|每一?笔|一笔笔|列出|列一下|列出来|列清楚|展示|显示|展开|清单|列表|表格|报表|汇总|统计|对比|分析|复盘|建议|为什么|为何|继续|接着|还有呢?|然后呢|具体(?:是|说说|呢)?|详细(?:说说|一点|呢)?|其他(?:消费|流水|支出|收入|账单|记录|交易)|所有(?:消费|流水|账单|记录|交易)|全部(?:消费|流水|账单|记录|交易)|""" +
            """\b(?:list|show|display|expand|details?|itemi[sz]e|breakdown|analy[sz]e|analysis|review|advice|suggest\w*|report|summary|summarize|continue|go on|what else|why|how come|explain|more details|tell me more)\b""",
        RegexOption.IGNORE_CASE
    )
    private val continuationOnly = Regex(
        """^(?:继续|接着|然后呢|还有呢|还有吗|展开|展开看看|详细点|具体呢|为什么呢?|为啥|怎么说|什么意思|真的吗|continue|go on|what else|why|how come|more|tell me more|expand|and then)[\s\S]{0,24}$""",
        RegexOption.IGNORE_CASE
    )

    /** Explicit analysis/detail/composite request or a user-initiated continuation keeps replies direct. */
    fun requestsExplicitReply(request: String): Boolean {
        val trimmed = request.trim()
        if (trimmed.isEmpty()) return false
        return continuationOnly.matches(trimmed) || explicitReplyIntent.containsMatchIn(trimmed)
    }

    fun matches(request: String): Boolean {
        val requestsDetails = chineseItemized.findAll(request).any { it.groups[1] == null } ||
            englishItemized.containsMatchIn(request.replace(englishNoList, ""))
        val withoutNegatedAdvice = request
            .replace(chineseNoAdvice, " ")
            .replace(englishNoAdvice, " ")
        return !requestsDetails && advice.containsMatchIn(withoutNegatedAdvice)
    }
}
