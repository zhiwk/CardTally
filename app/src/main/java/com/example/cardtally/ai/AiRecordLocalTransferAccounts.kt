package com.example.cardtally.ai

import java.util.Locale

/**
 * Local-only matching of explicit transfer endpoints against active accounts in the current
 * ledger's asset pool. Account names are masked before direction parsing so long names and
 * direction characters inside names cannot truncate or reverse the result.
 */
internal object AiRecordLocalTransferAccounts {
    data class Account(val id: Long, val name: String)

    data class Matched(
        val sourceId: Long? = null,
        val destinationId: Long? = null
    )

    private data class Mention(
        val start: Int,
        val end: Int,
        val ids: List<Long>
    )

    private class MaskedText(
        val text: String,
        val mentions: Map<Int, Mention>
    )

    private data class SideEvidence(
        val mentioned: Boolean = false,
        val id: Long? = null,
        val ambiguous: Boolean = false
    )

    private data class RoleEvidence(
        val source: SideEvidence = SideEvidence(),
        val destination: SideEvidence = SideEvidence()
    )

    private data class Confirmation(
        val mentions: List<Mention> = emptyList(),
        val ambiguous: Boolean = false,
        val hasUnmatched: Boolean = false
    )

    private const val TOKEN_START = '\uE000'
    private const val TOKEN_END = '\uE001'
    private const val WINDOW = 24
    private const val PRE = """(?:(?:我的|我名下的|本人名下的|本人的|自己的|本人|自己|的)\s*){0,2}"""
    private const val POST = """(?:(?:账户里的钱|账户里的|帐户里的钱|帐户里的|资产里的钱|资产里的|账户里|帐户里|资产里|账户|帐户|资产|账号|帐号|里的钱|里面的钱|里面的|里面|里的|里|的)\s*){0,2}"""
    private val TOKEN = "$TOKEN_START(\\d{1,4})$TOKEN_END"
    private val tokenRegex = Regex(TOKEN)
    private val fromPrefixRegex = Regex("""(?:从|由|把|将)\s*$PRE\s*$""")
    private val destinationPrefixRegex = Regex(
        """(?:往|向|转到|转向|转至|转入|转出到|转出至|转入到|转入至|到|至)\s*$PRE\s*$"""
    )
    private val roleSourceSuffixRegex = Regex(
        """^(?:$POST)?\s*(?:是|为|作为)\s*(?:转出|付款)(?:账户|帐户|账号|帐号|资产)?"""
    )
    private val roleDestinationSuffixRegex = Regex(
        """^(?:$POST)?\s*(?:是|为|作为)\s*(?:转入|收款)(?:账户|帐户|账号|帐号|资产)?"""
    )
    private val noFromSourceSuffixRegex = Regex(
        """^(?:$POST)?\s*(?:往|向|转出到|转出至|转入到|转入至|转到|转向|转至|转出|转账|转帐|转(?!入|给))"""
    )
    private val ambiguousTransferInSuffixRegex = Regex("""^(?:$POST)?\s*转入""")
    private val sourceAttemptRegex = Regex("""[从由把将]""")
    private val destinationAttemptRegex = Regex(
        """(?:往|向|转到|转向|转至|转入|转出到|转出至|转入到|转入至|转给|付给|发给|到|至)"""
    )
    private val confirmationCueSuffix = Regex(
        """\s*(?:都|就)?(?:是|为|作为|算)\s*(?:我的|本地|应用里的)?\s*(?:账户|帐户|账号|帐号|资产|银行卡)(?:吧|啊|哦|呀)?\s*[。.!！?？;；~～]*$"""
    )
    private val separatorRegex = Regex("""[和与及跟、，,]""")
    private val wrappers = listOf(
        "账户里的钱", "帐户里的钱", "资产里的钱", "我名下的", "本人名下的", "账户里的", "帐户里的",
        "资产里的", "里面的钱", "里面的", "本人", "自己", "我的", "账户", "帐户", "资产", "账号", "帐号",
        "里的钱", "里的", "里面", "里", "的"
    ).sortedByDescending { it.length }
    private val boundaryChars = "从由把将往向到至转出入给和与及跟或用我的里中账户帐户账号帐号资产请帮记笔再然后今昨前刚是就都也作为在吧啊哦呀"
    private val punctuation = "，,。.；;！!？?：:、（）()[]{}<>《》「」『』“”‘’\"'"

    /**
     * [existingSourceId]/[existingDestinationId] are already hand-picked or confirmed on the old
     * card and always survive. [draftSourceId]/[draftDestinationId] are model proposals and are
     * only used for an unmentioned side when there is no valid follow-up context.
     */
    fun resolve(
        currentText: String,
        priorText: String?,
        accounts: List<Account>,
        existingSourceId: Long? = null,
        existingDestinationId: Long? = null,
        draftSourceId: Long? = null,
        draftDestinationId: Long? = null
    ): Matched {
        val uniqueAccounts = accounts
            .filter { it.id > 0L && it.name.isNotBlank() }
            .distinctBy { it.id }
        val activeIds = uniqueAccounts.mapTo(mutableSetOf()) { it.id }
        val existingSource = existingSourceId?.takeIf { it in activeIds }
        val existingDestination = existingDestinationId?.takeIf { it in activeIds && it != existingSource }
        val draftSource = draftSourceId?.takeIf { it in activeIds }
        val draftDestination = draftDestinationId?.takeIf { it in activeIds && it != draftSource }

        val currentMask = maskAccounts(currentText, uniqueAccounts)
        val currentRoles = extractRoles(currentMask)
        var sourceEvidence = currentRoles.source
        var destinationEvidence = currentRoles.destination
        val allowDraftFallback = priorText == null
        val confirmation = confirmation(currentMask)

        if (confirmation != null) {
            val confirmedIds = confirmation.mentions
                .filter { it.ids.size == 1 }
                .map { it.ids.single() }
                .toSet()
            if (priorText != null) {
                val priorRoles = extractRoles(maskAccounts(priorText, uniqueAccounts))
                if (!sourceEvidence.mentioned) {
                    val priorSource = priorRoles.source
                    if (priorSource.id != null && priorSource.id in confirmedIds) {
                        sourceEvidence = SideEvidence(mentioned = true, id = priorSource.id)
                    }
                }
                if (!destinationEvidence.mentioned) {
                    val priorDestination = priorRoles.destination
                    if (priorDestination.id != null && priorDestination.id in confirmedIds) {
                        destinationEvidence = SideEvidence(
                            mentioned = true, id = priorDestination.id
                        )
                    }
                }
            }
            val resolvedSource = existingSource ?: sourceEvidence.id
            val resolvedDestination = existingDestination ?: destinationEvidence.id
            if (!confirmation.ambiguous && !confirmation.hasUnmatched) {
                val used = setOfNotNull(resolvedSource, resolvedDestination)
                val remaining = confirmedIds.filter { it !in used }
                val missingCount = listOf(resolvedSource, resolvedDestination).count { it == null }
                if (missingCount == 1 && remaining.size == 1) {
                    if (resolvedSource == null) {
                        sourceEvidence = SideEvidence(true, remaining.single())
                    } else {
                        destinationEvidence = SideEvidence(true, remaining.single())
                    }
                }
            }
            if (sourceEvidence.id == null) {
                sourceEvidence = SideEvidence(
                    mentioned = true, ambiguous = sourceEvidence.ambiguous
                )
            }
            if (destinationEvidence.id == null) {
                destinationEvidence = SideEvidence(
                    mentioned = true, ambiguous = destinationEvidence.ambiguous
                )
            }
        }

        val sourceExplicit = sourceEvidence.mentioned &&
            sourceEvidence.id != null && !sourceEvidence.ambiguous
        val destinationExplicit = destinationEvidence.mentioned &&
            destinationEvidence.id != null && !destinationEvidence.ambiguous
        var source: Long? = existingSource ?: when {
            sourceEvidence.mentioned ->
                sourceEvidence.id?.takeIf { !sourceEvidence.ambiguous }
            allowDraftFallback -> draftSource
            else -> null
        }
        var destination: Long? = existingDestination ?: when {
            destinationEvidence.mentioned ->
                destinationEvidence.id?.takeIf { !destinationEvidence.ambiguous }
            allowDraftFallback -> draftDestination
            else -> null
        }
        if (source != null && destination != null && source == destination) {
            val sourceKept = existingSource != null || (sourceExplicit && source == sourceEvidence.id)
            val destinationKept = existingDestination != null ||
                (destinationExplicit && destination == destinationEvidence.id)
            when {
                existingSource != null && existingDestination == null -> destination = null
                existingDestination != null && existingSource == null -> source = null
                sourceKept && !destinationKept -> destination = null
                destinationKept && !sourceKept -> source = null
                else -> {
                    source = null
                    destination = null
                }
            }
        }
        return Matched(source, destination)
    }

    private fun maskAccounts(text: String, accounts: List<Account>): MaskedText {
        if (text.isEmpty()) return MaskedText("", emptyMap())
        val lowerText = text.lowercase(Locale.ROOT)
        val groups = accounts.groupBy { it.name.trim().lowercase(Locale.ROOT) }
        val occurrences = mutableListOf<Mention>()
        for ((name, group) in groups) {
            if (name.isEmpty() || name.length > lowerText.length) continue
            var from = 0
            while (from <= lowerText.length - name.length) {
                val start = lowerText.indexOf(name, from)
                if (start < 0) break
                val end = start + name.length
                val beforeOk = start == 0 || isBoundaryChar(text[start - 1])
                val afterOk = end >= text.length || isBoundaryChar(text[end])
                if (beforeOk && afterOk) {
                    occurrences += Mention(start, end, group.map { it.id }.sorted())
                }
                from = start + 1
            }
        }
        val maximal = occurrences.filter { candidate ->
            occurrences.none { other ->
                other !== candidate &&
                    other.start <= candidate.start && other.end >= candidate.end &&
                    (other.end - other.start) > (candidate.end - candidate.start)
            }
        }.sortedWith(compareBy<Mention> { it.start }.thenByDescending { it.end - it.start })
        val builder = StringBuilder()
        val mentions = linkedMapOf<Int, Mention>()
        var cursor = 0
        var tokenIndex = 0
        for (mention in maximal) {
            if (mention.start < cursor) continue
            builder.append(text, cursor, mention.start)
            builder.append(TOKEN_START).append(tokenIndex).append(TOKEN_END)
            mentions[tokenIndex] = mention
            tokenIndex++
            cursor = mention.end
        }
        builder.append(text, cursor, text.length)
        return MaskedText(builder.toString(), mentions)
    }

    private fun isBoundaryChar(value: Char): Boolean =
        value.isWhitespace() || punctuation.indexOf(value) >= 0 ||
            boundaryChars.indexOf(value) >= 0

    private fun extractRoles(mask: MaskedText): RoleEvidence {
        val sourceMentions = mutableListOf<Mention>()
        val destinationMentions = mutableListOf<Mention>()
        var ambiguousTransferIn = false
        tokenRegex.findAll(mask.text).forEach { match ->
            val index = match.groupValues[1].toIntOrNull() ?: return@forEach
            val mention = mask.mentions[index] ?: return@forEach
            val start = match.range.first
            val end = match.range.last + 1
            val before = mask.text.substring(maxOf(0, start - WINDOW), start)
            val after = mask.text.substring(end, minOf(mask.text.length, end + WINDOW))
            val destinationRole = destinationPrefixRegex.containsMatchIn(before) ||
                roleDestinationSuffixRegex.containsMatchIn(after)
            val sourceRole = fromPrefixRegex.containsMatchIn(before) ||
                roleSourceSuffixRegex.containsMatchIn(after) ||
                (isClauseStart(before) && noFromSourceSuffixRegex.containsMatchIn(after) &&
                    !roleDestinationSuffixRegex.containsMatchIn(after))
            if (!sourceRole && !destinationRole &&
                isClauseStart(before) && ambiguousTransferInSuffixRegex.containsMatchIn(after)
            ) {
                ambiguousTransferIn = true
            }
            if (sourceRole) sourceMentions += mention
            if (destinationRole) destinationMentions += mention
        }
        var source = sideOf(sourceMentions)
        var destination = sideOf(destinationMentions)
        if (ambiguousTransferIn) {
            if (!source.mentioned) source = SideEvidence(mentioned = true)
            if (!destination.mentioned) destination = SideEvidence(mentioned = true)
        }
        if (!source.mentioned && sourceAttemptRegex.containsMatchIn(mask.text)) {
            source = SideEvidence(mentioned = true)
        }
        if (!destination.mentioned && destinationAttemptRegex.containsMatchIn(mask.text)) {
            destination = SideEvidence(mentioned = true)
        }
        return RoleEvidence(source, destination)
    }

    private fun sideOf(mentions: List<Mention>): SideEvidence {
        if (mentions.isEmpty()) return SideEvidence()
        val ids = mentions.flatMap { it.ids }.distinct()
        val ambiguous = mentions.any { it.ids.size != 1 } || ids.size != 1
        return SideEvidence(
            mentioned = true,
            id = if (ambiguous) null else ids.single(),
            ambiguous = ambiguous
        )
    }

    private fun isClauseStart(before: String): Boolean {
        var clause = before
        val lastBreak = clause.indexOfLast { it in "，,。；;！!？?\n" }
        if (lastBreak >= 0) clause = clause.substring(lastBreak + 1)
        var rest = clause.trim()
        val leading = listOf(
            "帮我记一笔", "今天", "昨天", "前天", "刚才", "然后", "帮我", "记一笔", "记录", "请"
        )
        repeat(2) {
            val word = leading.firstOrNull { rest.startsWith(it) } ?: return@repeat
            rest = rest.removePrefix(word).trim()
        }
        return rest.isEmpty()
    }

    private fun confirmation(mask: MaskedText): Confirmation? {
        val text = mask.text.trim()
        val cue = confirmationCueSuffix.find(text) ?: return null
        val prefix = text.substring(0, cue.range.first)
            .trim()
            .trimEnd('，', ',', '、', ' ')
        if (prefix.isEmpty()) return null
        val mentions = mutableListOf<Mention>()
        var ambiguous = false
        var hasUnmatched = false
        var sawContent = false
        prefix.split(separatorRegex).forEach { rawSegment ->
            val segment = stripWrappers(rawSegment)
            if (segment.isEmpty()) return@forEach
            val match = tokenRegex.matchEntire(segment)
            val mention = match?.groupValues?.get(1)?.toIntOrNull()
                ?.let { mask.mentions[it] }
            if (mention != null) {
                sawContent = true
                mentions += mention
                if (mention.ids.size != 1) ambiguous = true
            } else {
                sawContent = true
                hasUnmatched = true
            }
        }
        if (!sawContent || mentions.isEmpty()) return null
        return Confirmation(mentions, ambiguous, hasUnmatched)
    }

    private fun stripWrappers(raw: String): String {
        var rest = raw.trim()
        var changed = true
        while (changed && rest.isNotEmpty()) {
            changed = false
            val wrapper = wrappers.firstOrNull {
                rest.startsWith(it) || rest.endsWith(it)
            }
            if (wrapper != null) {
                rest = if (rest.startsWith(wrapper)) {
                    rest.removePrefix(wrapper).trim()
                } else {
                    rest.removeSuffix(wrapper).trim()
                }
                changed = true
            }
        }
        return rest
    }
}
