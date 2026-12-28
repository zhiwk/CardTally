package com.example.cardtally.adapter

import android.content.Context
import com.example.cardtally.R
import com.example.cardtally.ai.RecordClarificationProtocol
import com.example.cardtally.model.AiChatMessage
import com.example.cardtally.model.AiChatRole
import com.example.cardtally.model.AiClarificationCard
import com.example.cardtally.model.AiLocalNotice
import com.example.cardtally.model.AiToolCardType
import com.example.cardtally.model.AiToolStatus
import com.example.cardtally.util.AiReplyMarkdown

/** Decides what part of a local record turn is model text, native notice, or foldable duplicate. */
internal object AiReplyPresentation {
    data class ReplyDisplay(
        val text: String,
        val notice: AiLocalNotice?
    )
    enum class ProseMode { HIDDEN, DIRECT, FOLDABLE }
    enum class ReplyMode { DIRECT, FOLDED, MIXED }
    data class ReplyPlan(
        val mode: ReplyMode,
        val collapsedText: String,
        val fullText: String
    )
    data class ClarificationProse(val text: String, val mode: ProseMode)
    private val clarificationQuestionCue = Regex(
        """请问|请确认|请选择|请提供|请补充|需要你|能否|是否|还是|please confirm|please provide|please choose|could you|can you|\bwhich\b|\bshould\b|\bneed\b""",
        RegexOption.IGNORE_CASE
    )

    private val blockingStatuses = setOf(
        AiToolStatus.CANCELLED,
        AiToolStatus.REJECTED,
        AiToolStatus.EXPIRED,
        AiToolStatus.FAILED,
        AiToolStatus.PENDING,
        AiToolStatus.INFO,
        AiToolStatus.EMPTY
    )
    private val sentenceBreak = Regex("""[。!！?？]+|(?<!\d)\.(?!\d)""")
    private val clauseBreak = Regex("""[，,]+""")
    private val whitespace = Regex("""\s+""")
    private val headingPrefix = Regex("""^\s{0,3}#{1,6}\s+""")
    private val quotePrefix = Regex("""^\s{0,3}>\s?""")
    private val listPrefix = Regex("""^\s*(?:[-*+•·]\s+|\d+[.)、]\s*)""")
    private val inlineMarkers = Regex("""\*\*|__|~~|[*_`]""")
    private val substantiveMarkers = Regex(
        """建议|提醒|注意|预算|超支|占比|相比|比上月|比上周|翻倍|分析|总计|合计|平均|增长|下降|趋势|原因|余额不足|不足|风险|异常|失败|错误|警告|请核对|请检查|advice|recommend|suggest|remind|warning|budget|analysis|average|total|increase|decrease|percent|balance|risk|error|fail|check the ledger|%|％""",
        RegexOption.IGNORE_CASE
    )
    private val politeOnly = Regex(
        """^(?:好的?|好嘞|嗯+|行|可以|没问题|明白了?|收到|ok(?:ay)?|sure|all right|got it)[!.。!]*$""",
        RegexOption.IGNORE_CASE
    )
    private val politePrefix = """(?:(?:好的?|好嘞|嗯+|行|可以|没问题|明白了?|收到|ok(?:ay)?|sure|all right|got it)\s*[，,、!！。.:：\-]*\s*)?"""
    private val zhAck = Regex(
        """^$politePrefix(?:已经?|刚刚|已成功)?(?:帮你|为你|替你|给您|给你)?(?:记好|记账|记上|记下|记录|记一笔|新增|添加|创建|保存|修改|更新|删除|改好|删掉|入账|写入)(?:了|啦|咯|啰|成功|完成|好)?(?:这|该|此)?(?:一)?(?:笔|条|个|项)?(?:支出|收入|转账|账单|记录|金额|日期|类型|分类|账户|付款账户|转入账户|转出账户|资产|付款资产|转入资产|转出资产|备注|手续费|记账|交易)?(?:[，,（(]?\s*(?:记录编号|编号|账单编号|记录)\s*#?\s*\d+\s*[）)]?)?(?:\s*(?:已完成|成功|搞定))?$"""
    )
    private val zhStatusAck = Regex(
        """^$politePrefix(?:操作|记账|记录|新增|添加|创建|保存|修改|更新|删除|查询|搜索|读取|查看)?(?:已)?(?:成功|完成|搞定|成功完成)(?:了|啦|咯)?(?:操作|记账|记录|新增|修改|更新|删除|查询|搜索|读取)?$"""
    )
    private val zhQueryAck = Regex(
        """^$politePrefix(?:已经?|刚刚)?(?:帮你|为你|替你|给您|给你)?(?:(?:查询|搜索|查找|检索)(?:结果|完成|成功|完毕)?(?:如下|见下)?|(?:已)?(?:查询|搜索|查找|检索)(?:完成|成功|完毕|到|出)?(?:了)?|(?:已)?(?:查到|查询到|找到|共|本页|返回|有)\s*\d+\s*(?:条|笔|个|项)(?:记录|账单|结果|明细|数据)?|(?:结果|明细|记录|列表)(?:如下|见下|在下方|已显示)|(?:记录|账单)(?:详情|明细)(?:如下|见下|已显示|展示)|没有(?:符合条件|匹配)?的?(?:账单|记录)|无匹配(?:账单|记录))$"""
    )
    private val enAck = Regex(
        """^$politePrefix(?:(?:i(?:'ve| have)\s+)?(?:successfully\s+)?(?:recorded|added|created|updated|modified|deleted|saved|logged|completed|done)|(?:the\s+|this\s+|that\s+)?(?:expense|income|transfer|record|transaction|entry|bill)\s+(?:was\s+)?(?:recorded|added|created|updated|modified|deleted|saved))(?:\s+(?:the|this|that|your|an?)?\s*(?:expense|income|transfer|record|transaction|entry|bill|update|deletion))?(?:\s*(?:,|#)?\s*(?:record\s*)?#?\s*\d+)?(?:\s+(?:successfully|now|done))?$""",
        RegexOption.IGNORE_CASE
    )
    private val enStatusAck = Regex(
        """^$politePrefix(?:operation\s+|record\s+)?(?:succeeded|completed|complete|done|success)(?:\s+successfully)?$""",
        RegexOption.IGNORE_CASE
    )
    private val enQueryAck = Regex(
        """^$politePrefix(?:(?:query|search)\s+(?:results?|complete|completed|finished|done|found\s+\d+\s+(?:records?|transactions?|results?|entries?))|(?:i\s+)?found\s+\d+\s+(?:records?|transactions?|results?|entries?)|(?:returned|showing)?\s*\d+\s+(?:records?|transactions?|results?|entries?)(?:\s+on\s+this\s+page)?|(?:this|the)\s+page\s+is\s+complete|results?\s+(?:below|as\s+follows?)|(?:results?|details?|records?)\s+(?:below|shown|listed))$""",
        RegexOption.IGNORE_CASE
    )
    private val detailField = Regex(
        """^(?:(?:日期|金额|类型|分类|账户|付款账户|转入账户|转出账户|资产|付款资产|转入资产|转出资产|备注|手续费|记录编号|编号|账单编号|账本|状态)\s*(?:[:：]\s*|\s+)[^。！？!?]+|\b(?:date|amount|type|category|account|payment account|destination(?: account)?|asset|payment asset|(?:destination|from)(?: asset)?|to asset|note|description|fee|record(?:\s+(?:id|number|#))?|ledger|status)\s*[:：]\s*[^。！？!?]+)$""",
        RegexOption.IGNORE_CASE
    )
    private val headingTitle = Regex(
        """^(?:(?:记账|修改|删除|查询|操作|记录)?(?:结果|明细|详情|完成|成功|摘要|汇总)|(?:记录|查询)?(?:变更|更新|删除)?明细|results?|summary|details?|changes?|recorded|updated|deleted|done|completed|query\s+results?)$""",
        RegexOption.IGNORE_CASE
    )
    private val zhWriteClaim = Regex(
        """(?:已经?|刚刚|已成功)(?:为你|帮你|替你|给您|给你)?(?:记好|记账|记上|记下|记录|新增|添加|创建|保存|修改|更新|删除|改好|删掉|入账|写入)|(?:帮|为|替|给)(?:你|您)(?:记好|记账|记上|记下|记录|新增|添加|创建|保存|修改|更新|删除|改好|删掉|入账|写入)(?:了|啦|咯|啰|好|成功)?"""
    )
    private val zhWriteIntent = Regex(
        """(?:我|这边|下面|接下来)?(?:将|会|来|马上|这就|准备|正准备|打算)(?:为你|帮你|替你|给您|给你)?(?:记一笔|记一下|记账|记录|记下|新增|添加|创建|保存|修改|更新|删除|入账|写入)|(?:让我|要不要我|需要我|我可以|我来|我这就)(?:帮你|为你|替你|给您|给你)?(?:记一笔|记一下|记账|记录|记下|新增|添加|创建|保存|修改|更新|删除|入账|写入)"""
    )
    private val enWriteClaim = Regex(
        """(?im)(?:^|[.!?:]\s*)(?:(?:i(?:'ve| have)|already|successfully|just)\s+)?(?:successfully\s+)?(?:recorded|added|created|updated|modified|deleted|saved|logged|entered)\b|\b(?:recorded|added|created|updated|modified|deleted|saved)\s+(?:the\s+|this\s+|that\s+|your\s+|an?\s+)?(?:expense|income|transfer|record|transaction|entry|bill)\b|\b(?:operation|record)\s+(?:is\s+)?(?:done|completed|recorded|saved)\b""",
        RegexOption.IGNORE_CASE
    )
    private val enWriteIntent = Regex(
        """\b(?:i(?:'ll| will)|i(?:'m| am) (?:going|about) to|let me|i can|i could|shall i)\s+(?:just\s+)?(?:help\s+you\s+)?(?:record|add|create|update|modify|delete|save|log|enter)\b""",
        RegexOption.IGNORE_CASE
    )
    private val priorTaskReference = Regex(
        """(?:上一(?:条|笔)|之前|此前|上次|上回|早先|先前|另外提到的|另一件事|另一个(?:事项|任务|问题)|previous(?:ly)?|earlier|last time|another (?:thing|item|task))""",
        RegexOption.IGNORE_CASE
    )
    private val unresolvedTaskState = Regex(
        """(?:还没(?:有)?(?:记录|记账|完成|处理|确认)|尚未(?:记录|记账|完成|处理|确认)|还缺少.{0,12}(?:账户|资产|分类|信息|字段)|仍在等.{0,16}(?:确认|回复)|还在等.{0,16}(?:确认|回复)|仍需确认|待确认|未完成|not yet (?:recorded|logged|completed|handled)|still waiting for|awaiting (?:your )?(?:confirmation|reply))""",
        RegexOption.IGNORE_CASE
    )
    private val directRiskMarkers = Regex(
        """提醒|警告|风险|异常|失败|错误|余额不足|余额可能不足|预算|超支|可能影响|不可恢复|不可撤销|重复(?:记账|写入)|请核对|请检查|warning|caution|risk|error|failure|budget|over budget|overspent|insufficient balance|irreversible|cannot be undone|duplicate (?:record|write)|please (?:check|verify)""",
        RegexOption.IGNORE_CASE
    )
    private val directAnalysisMarkers = Regex(
        """分析|建议|原因|趋势|对比|占比|百分比|analysis|advice|recommendation|trend|compared with|percentage|ratio""",
        RegexOption.IGNORE_CASE
    )
    private val directDetailMarkers = Regex(
        """计入|归入|categorized|assigned to""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Strips legacy local notice prefixes from stored content for display only.
     * [AiChatMessage.content] and model context remain unchanged.
     */
    fun display(context: Context, message: AiChatMessage): ReplyDisplay {
        if (message.role != AiChatRole.ASSISTANT) return ReplyDisplay(message.visibleContent, null)
        var text = message.visibleContent
        var legacyNotice: AiLocalNotice? = null
        val legacyNotices = listOf(
            context.getString(R.string.ai_record_followup_failed) to AiLocalNotice.FOLLOWUP_FAILED,
            context.getString(R.string.ai_record_analysis_incomplete) to AiLocalNotice.ANALYSIS_INCOMPLETE
        )
        legacyNotices.forEach { (prefix, notice) ->
            stripLeadingBlock(text, prefix)?.let {
                text = it
                if (legacyNotice == null) legacyNotice = notice
            }
        }
        // Old versions put ai_record_no_writes before every non-advice reply. It was never
        // model text; remove it from the display and re-check unconfirmed write claims below.
        stripLeadingBlock(text, context.getString(R.string.ai_record_no_writes))?.let { text = it }
        // Display never parses JSON or generic fences; only the unique clarification marker
        // is stripped defensively (e.g. for a legacy stored or non-intent model response).
        RecordClarificationProtocol.stripExplicitMarkerIfPresent(text)?.let { text = it }
        val rejectedOrExpired = message.toolCards.any {
            it.type == AiToolCardType.STATUS &&
                (it.status == AiToolStatus.REJECTED || it.status == AiToolStatus.EXPIRED)
        } || text.trim() == context.getString(R.string.ai_record_rejected) ||
            text.trim() == context.getString(R.string.ai_record_expired)
        return ReplyDisplay(
            text = text,
            notice = message.localNotice ?: if (rejectedOrExpired) null else legacyNotice
        )
    }

    /** Single source of truth for whether intermediate read/query cards are inside a process fold. */
    fun foldsProcessCards(message: AiChatMessage): Boolean =
        message.clarification != null ||
            message.foldProcessCards ||
            (message.toolCards.any { it.type.isWrite } && !message.explicitReplyRequest)

    /** Keeps short questions/reminders/risks direct; folds only long non-risk explanation. */
    fun clarificationProse(text: String, card: AiClarificationCard?): ClarificationProse {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ClarificationProse("", ProseMode.HIDDEN)
        val question = card?.question?.trim().orEmpty()
        if (question.isNotEmpty() && trimmed == question) {
            return ClarificationProse("", ProseMode.HIDDEN)
        }
        val keepDirect = trimmed.contains('?') || trimmed.contains('？') ||
            substantiveMarkers.containsMatchIn(trimmed) ||
            clarificationQuestionCue.containsMatchIn(trimmed)
        if (keepDirect) return ClarificationProse(trimmed, ProseMode.DIRECT)
        val long = trimmed.length > 120 || trimmed.count { it == '\n' } >= 3
        return ClarificationProse(trimmed, if (long) ProseMode.FOLDABLE else ProseMode.DIRECT)
    }

    private fun stripLeadingBlock(text: String, prefix: String): String? {
        if (prefix.isBlank()) return null
        if (text == prefix) return ""
        if (text.startsWith(prefix + "\n\n")) return text.substring(prefix.length + 2)
        if (text.startsWith(prefix + "\r\n\r\n")) return text.substring(prefix.length + 4)
        return null
    }

    /** A model reply may never impersonate a locally confirmed write without a native card. */
    fun needsUnconfirmedWriteNotice(message: AiChatMessage, modelText: String): Boolean {
        if (message.role != AiChatRole.ASSISTANT || message.isError || !message.isLocalOnly) return false
        if (message.clarification != null) return false
        val nativeOutcome = message.toolCards.any { card ->
            card.type.isWrite || (card.type == AiToolCardType.STATUS && card.status in setOf(
                AiToolStatus.FAILED, AiToolStatus.CANCELLED, AiToolStatus.REJECTED,
                AiToolStatus.EXPIRED, AiToolStatus.PENDING
            ))
        }
        if (nativeOutcome) return false
        if (modelText.isBlank()) return false
        return zhWriteClaim.containsMatchIn(modelText) ||
            zhWriteIntent.containsMatchIn(modelText) ||
            enWriteClaim.containsMatchIn(modelText) ||
            enWriteIntent.containsMatchIn(modelText)
    }

    /**
     * Chooses direct display, full fold, or mixed display for an assistant reply.
     * Successful write receipts may hide repeated summaries, unrequested tables/totals and old
     * pending-task questions behind the reply toggle while keeping necessary reminders direct.
     */
    fun planReply(
        message: AiChatMessage,
        visibleText: String,
        partialNotice: String?,
        hasLocalNotice: Boolean = message.localNotice != null
    ): ReplyPlan {
        val full = visibleText.trim()
        if (full.isEmpty()) return ReplyPlan(ReplyMode.DIRECT, "", visibleText)
        if (canFold(message, visibleText, partialNotice, hasLocalNotice)) {
            return ReplyPlan(ReplyMode.FOLDED, "", full)
        }
        if (!canSplitWriteReply(message, partialNotice, hasLocalNotice)) {
            return ReplyPlan(ReplyMode.DIRECT, full, full)
        }
        val directBlocks = mutableListOf<String>()
        val foldedBlocks = mutableListOf<String>()
        splitReplyParagraphs(visibleText).forEach { block ->
            splitWriteParagraph(block, directBlocks, foldedBlocks)
        }
        if (foldedBlocks.isEmpty()) return ReplyPlan(ReplyMode.DIRECT, full, full)
        // A duplicate success acknowledgement alone is not worth a disclosure when the rest
        // of the reply is substantive guidance that must remain visible.
        if (directBlocks.isNotEmpty() && foldedBlocks.all(::isReceiptOrDetailRestatement)) {
            return ReplyPlan(ReplyMode.DIRECT, full, full)
        }
        if (directBlocks.isEmpty()) return ReplyPlan(ReplyMode.FOLDED, "", full)
        return ReplyPlan(ReplyMode.MIXED, directBlocks.joinToString("\n\n"), full)
    }

    private fun canSplitWriteReply(
        message: AiChatMessage,
        partialNotice: String?,
        hasLocalNotice: Boolean
    ): Boolean {
        if (message.role != AiChatRole.ASSISTANT || message.isError || message.analysis != null) return false
        if (message.clarification != null || message.explicitReplyRequest) return false
        if (hasLocalNotice || partialNotice != null) return false
        val writeCards = message.toolCards.filter { it.type.isWrite }
        if (writeCards.size != 1) return false
        if (message.toolCards.any { it.status in blockingStatuses }) return false
        if (writeCards.any { it.status != AiToolStatus.SUCCESS }) return false
        if (writeCards.any {
                it.type == AiToolCardType.RECORD_CREATE && it.after == null ||
                    it.type == AiToolCardType.RECORD_UPDATE && it.after == null && it.before == null ||
                    it.type == AiToolCardType.RECORD_DELETE && it.before == null
            }) return false
        if (message.toolCards.any { it.type == AiToolCardType.QUERY && it.query?.hasMore == true }) return false
        if (needsUnconfirmedWriteNotice(message, message.visibleContent)) return false
        return true
    }

    private fun splitReplyParagraphs(text: String): List<String> {
        val paragraphs = mutableListOf<String>()
        val current = mutableListOf<String>()
        var inFence = false
        text.replace("\r\n", "\n").split('\n').forEach { line ->
            if (line.trim().startsWith("```")) inFence = !inFence
            if (line.isBlank() && !inFence) {
                if (current.isNotEmpty()) {
                    paragraphs.add(current.joinToString("\n").trim())
                    current.clear()
                }
            } else {
                current.add(line)
            }
        }
        if (current.isNotEmpty()) paragraphs.add(current.joinToString("\n").trim())
        return paragraphs.filter { it.isNotEmpty() }
    }

    /**
     * After exactly one successful write, native cards are the result. Group soft-wrapped lines
     * into paragraphs, then judge each prose sentence so a stale follow-up cannot escape matching
     * or keep unrelated table rows visible. Actual risk/advice and current-turn questions remain.
     */
    private fun splitWriteParagraph(
        block: String,
        directBlocks: MutableList<String>,
        foldedBlocks: MutableList<String>
    ) {
        if (block.contains("```")) {
            foldedBlocks.add(block)
            return
        }

        val lines = block.split('\n')
        val prose = mutableListOf<String>()
        fun flushProse() {
            if (prose.isEmpty()) return
            val text = prose.joinToString("\n").trim()
            splitReplySentences(text).forEach { sentence ->
                if (foldWriteProse(sentence)) foldedBlocks.add(sentence) else directBlocks.add(sentence)
            }
            prose.clear()
        }
        lines.forEach { line ->
            if (AiReplyMarkdown.isTableRow(line.trim())) {
                flushProse()
                foldedBlocks.add(line)
            } else {
                prose.add(line)
            }
        }
        flushProse()
    }

    private fun splitReplySentences(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val sentences = mutableListOf<String>()
        var start = 0
        sentenceBreak.findAll(text).forEach { match ->
            val end = match.range.last + 1
            text.substring(start, end).trim().takeIf { it.isNotEmpty() }?.let(sentences::add)
            start = end
        }
        text.substring(start).trim().takeIf { it.isNotEmpty() }?.let(sentences::add)
        return sentences
    }

    private fun foldWriteProse(block: String): Boolean {
        val compact = block.replace(whitespace, " ").trim()
        val staleFollowUp = priorTaskReference.containsMatchIn(compact) &&
            unresolvedTaskState.containsMatchIn(compact) &&
            (compact.contains('?') || compact.contains('？') ||
                compact.contains("等你确认") || compact.contains("waiting for"))
        if (staleFollowUp) return true
        if (directRiskMarkers.containsMatchIn(compact) ||
            directAnalysisMarkers.containsMatchIn(compact) ||
            directDetailMarkers.containsMatchIn(compact) ||
            compact.contains('?') || compact.contains('？') ||
            Regex("""请确认|please confirm""", RegexOption.IGNORE_CASE).containsMatchIn(compact)
        ) return false
        return true
    }

    /**
     * Decides when native cards already carry the complete result and the model's extra prose
     * is only a restatement. Advice, partial/failed/empty results and any substantive prose
     * stay direct. Several complete read cards (or a single record read) may be folded as a set.
     */
    fun canFold(
        message: AiChatMessage,
        visibleText: String,
        partialNotice: String?,
        hasLocalNotice: Boolean = message.localNotice != null
    ): Boolean {
        if (message.role != AiChatRole.ASSISTANT || message.isError || message.analysis != null) return false
        if (message.clarification != null || message.explicitReplyRequest) return false
        if (hasLocalNotice || partialNotice != null || visibleText.isBlank()) return false
        if (needsUnconfirmedWriteNotice(message, visibleText)) return false
        val cards = message.toolCards
        if (cards.isEmpty()) return false
        if (cards.any { it.status in blockingStatuses }) return false
        val writeCards = cards.filter { it.type.isWrite }
        if (writeCards.isNotEmpty()) {
            if (writeCards.size != 1) return false
            if (writeCards.any { it.status != AiToolStatus.SUCCESS }) return false
            if (writeCards.any {
                    it.type == AiToolCardType.RECORD_CREATE && it.after == null ||
                        it.type == AiToolCardType.RECORD_UPDATE && it.after == null && it.before == null ||
                        it.type == AiToolCardType.RECORD_DELETE && it.before == null
                }) return false
            if (cards.any { it.type == AiToolCardType.QUERY && it.query?.hasMore == true }) return false
            return isReceiptOrDetailRestatement(visibleText)
        }
        val readOnly = cards.all {
            it.type == AiToolCardType.OPTIONS ||
                it.type == AiToolCardType.QUERY ||
                it.type == AiToolCardType.RECORD_READ
        }
        if (!readOnly) return false
        // Options alone stay direct; options paired with a complete query or a record read may fold.
        if (cards.none { it.type == AiToolCardType.QUERY || it.type == AiToolCardType.RECORD_READ }) return false
        if (cards.any {
                it.type == AiToolCardType.QUERY && (it.query == null || it.query.hasMore) ||
                    it.type == AiToolCardType.RECORD_READ && it.after == null
            }) return false
        return isReceiptOrDetailRestatement(visibleText)
    }

    private fun isReceiptOrDetailRestatement(text: String): Boolean {
        if (text.isBlank() || text.contains('?') || text.contains('？')) return false
        if (text.contains('%') || text.contains('％')) return false
        if (substantiveMarkers.containsMatchIn(text)) return false
        if (text.contains("```")) return false
        var sawContent = false
        text.replace("\r\n", "\n").split('\n').forEach { rawLine ->
            if (rawLine.isBlank()) return@forEach
            var line = quotePrefix.replaceFirst(rawLine, "")
            val heading = headingPrefix.find(line)
            val wasHeading = heading != null
            if (heading != null) line = line.substring(heading.range.last + 1)
            val bullet = listPrefix.find(line)
            if (bullet != null) line = line.substring(bullet.range.last + 1)
            val cleaned = stripInline(line).trim()
            if (cleaned.isEmpty()) return@forEach
            if (wasHeading && bullet == null && headingTitle.matches(cleaned)) return@forEach
            if (isDetailField(cleaned)) {
                sawContent = true
                return@forEach
            }
            val sentences = cleaned.split(sentenceBreak)
                .map { it.trim().trimEnd(':', '：', ',', '，', ';', '；', '-', '—') }
                .filter { it.isNotEmpty() }
            if (sentences.isEmpty()) return false
            sentences.forEach { sentence ->
                val clauses = sentence.split(clauseBreak)
                    .map { it.trim().trimEnd(':', '：', ',', '，', ';', '；', '-', '—') }
                    .filter { it.isNotEmpty() }
                if (clauses.isEmpty()) return false
                var matched = false
                clauses.forEach { clause ->
                    if (politeOnly.matches(clause)) return@forEach
                    when {
                        isDetailField(clause) -> {
                            sawContent = true
                            matched = true
                        }
                        isAck(clause) -> {
                            // A short acknowledgement after structured fields is still only a receipt.
                            sawContent = true
                            matched = true
                        }
                        else -> return false
                    }
                }
                if (!matched) return false
            }
        }
        return sawContent
    }

    private fun isDetailField(value: String): Boolean =
        value.matches(detailField)

    private fun isAck(value: String): Boolean {
        val compact = value.replace(whitespace, "")
        return zhAck.matches(compact) || zhStatusAck.matches(compact) || zhQueryAck.matches(compact) ||
            enAck.matches(value) || enStatusAck.matches(value) || enQueryAck.matches(value)
    }

    private fun stripInline(text: String): String =
        inlineMarkers.replace(text, "")
}
