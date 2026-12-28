package com.example.cardtally.ai

import java.util.Locale

/**
 * Local-only resolution of an explicit bank/account name plus card type in the user's own
 * wording against active bank accounts in the current ledger. It never reads model prose,
 * never guesses from a payment channel alone, and never leaves the device.
 */
internal object AiRecordLocalPaymentAccounts {
    data class Account(
        val id: Long,
        val name: String,
        val categoryLabel: String = "",
        val bankIconName: String = ""
    )

    data class Matched(
        val assetId: Long? = null,
        /**
         * True when the text explicitly supplied a bank/account plus card type, even if the
         * match is ambiguous, conflicting, negated or not a payment. Callers must not fall back
         * to a model-proposed account in that case.
         */
        val explicitMention: Boolean = false
    )

    private data class CardTerm(val text: String, val label: String)
    private data class CardMention(val start: Int, val end: Int, val label: String)
    private data class PreparedAccount(
        val account: Account,
        val label: String,
        val keys: List<String>,
        val bankIdentity: String?
    )

    private val cardTerms = listOf(
        CardTerm("信用卡", "信用卡"),
        CardTerm("储蓄卡", "储蓄卡"),
        CardTerm("借记卡", "储蓄卡"),
        CardTerm("credit card", "信用卡"),
        CardTerm("debit card", "储蓄卡")
    ).sortedByDescending { it.text.length }

    private val cardTermPattern = Regex(
        cardTerms.joinToString("|") { Regex.escape(it.text) },
        RegexOption.IGNORE_CASE
    )
    private val blockedPurpose = Regex(
        """还款|还卡|还了|偿还|还\s*(?:信用卡|花呗|白条|借呗)|账单|对账|年费|利息|手续费|额度|查询|查账|查看|查一下|明细|列表|统计|汇总|分析|预算|建议|转账|转帐|转出|转入|转给|取现|提现|退款|退货|报销|repay\w*|statement|bill|annual fee|interest|limit|query|check|transfer|withdraw|cash advance|refund|reimburs\w*""",
        RegexOption.IGNORE_CASE
    )
    private val negation = Regex(
        """不是|不用|没用|没有用|没有刷|没刷|别用|不要用|不刷|别刷|不要刷|不想用|不需要用|not using|not with|don't use|do not use|never use|without using|without""",
        RegexOption.IGNORE_CASE
    )
    private val expenseCue = Regex(
        """支出|用|刷|消费|支付|付款|付了|扣款|花了|吃饭|吃|喝|买|购|打车|乘车|停车|加油|充值|缴费|交费|订了|租了|记一笔|记一下|记录一下|帮我记|\bexpense\b|bought|paid|spent|charged|using|with""",
        RegexOption.IGNORE_CASE
    )
    private val transferPurpose = Regex(
        """转账|转帐|转出|转入|转给|transfer|withdraw|cash advance""",
        RegexOption.IGNORE_CASE
    )
    private val bankWord = Regex("""银行|bank""", RegexOption.IGNORE_CASE)
    private val allowedGap = Regex("""^[\s　的之·\-]*$""")
    private val clauseDelimiters = charArrayOf('，', ',', '。', '；', ';', '！', '!', '？', '?', '\n')
    private const val NEAR_GAP = 4
    // Matches BankIconCatalog.OTHER_ICON_NAME; "其他银行" is not a real bank identity.
    private const val GENERIC_BANK_ICON = "ic_bank_other"
    private val genericKeys = setOf("银行", "bank")
    private val chineseBankAbbreviation = Regex("""^[\u4e00-\u9fff]{1,4}行$""")
    private val englishBankOfName = Regex("""^bank\s+of\s+[a-z]+$""")
    private val shortAsciiAlias = Regex("""^[a-z]{1,5}$""")

    /** Only explicit expense wording is eligible; transfers and income keep their own paths. */
    fun resolve(text: String, accounts: List<Account>, type: Int?): Matched {
        if (type != 0) return Matched()
        val source = text.trim()
        if (source.isEmpty()) return Matched()
        val validAccounts = accounts
            .filter {
                it.id > 0L && it.name.isNotBlank() && canonicalLabel(it.categoryLabel) != null
            }
            .distinctBy { it.id }
        if (validAccounts.isEmpty()) return Matched()
        val lower = source.lowercase(Locale.ROOT)
        // A complete local bank-asset name is sufficient evidence when the user's own text
        // also makes the expense/payment direction explicit. This covers short but unique names
        // (for example "招行信用") that do not contain a card-type suffix. Do not infer from
        // model prose, a channel name, a transfer, a negation, or an ambiguous duplicate name.
        val exactNamed = validAccounts.filter { account ->
            isDedicatedAccountName(account.name) &&
                hasExactNameReference(source, account.name)
        }
        if (exactNamed.isNotEmpty()) {
            val blocked = negation.containsMatchIn(source) ||
                blockedPurpose.containsMatchIn(source) ||
                transferPurpose.containsMatchIn(source)
            val directionText = exactNamed.fold(source) { text, account ->
                text.replace(account.name.trim(), " ", ignoreCase = true)
            }
            val explicitExpense = expenseCue.containsMatchIn(directionText)
            val mentions = cardTermPattern.findAll(source).mapNotNull { match ->
                val value = match.value.lowercase(Locale.ROOT)
                cardTerms.firstOrNull { it.text.lowercase(Locale.ROOT) == value }?.label
            }.toSet()
            val hasConflictingCardType = mentions.any { mention ->
                exactNamed.none { canonicalLabel(it.categoryLabel) == mention }
            }
            val exactIds = if (!blocked && !hasConflictingCardType && explicitExpense) {
                exactNamed.mapTo(linkedSetOf()) { it.id }
            } else emptySet()
            return Matched(
                assetId = exactIds.singleOrNull(),
                explicitMention = true
            )
        }
        val mentions = cardTermPattern.findAll(lower).mapNotNull { match ->
            val value = match.value.lowercase(Locale.ROOT)
            val label = cardTerms.firstOrNull { it.text.lowercase(Locale.ROOT) == value }?.label
                ?: return@mapNotNull null
            CardMention(match.range.first, match.range.last + 1, label)
        }.toList()
        if (mentions.isEmpty()) return Matched()

        val prepared = validAccounts.map { account ->
            PreparedAccount(
                account = account,
                label = canonicalLabel(account.categoryLabel)!!,
                keys = bankKeys(account).map { it.lowercase(Locale.ROOT) }.distinct(),
                bankIdentity = specificBankIdentity(account.bankIconName)
            )
        }
        val matchedIds = linkedSetOf<Long>()
        var explicit = false
        for (mention in mentions) {
            val clauseStart = source.lastIndexBefore(mention.start, clauseDelimiters) + 1
            val clauseEnd = source.indexOfFirstFrom(mention.end, clauseDelimiters)
                .let { if (it < 0) source.length else it }
            val clause = lower.substring(clauseStart, clauseEnd)
            val localStart = mention.start - clauseStart
            val localEnd = mention.end - clauseStart
            val nearBank = prepared.any { account ->
                account.keys.any { key -> mentionedNear(clause, localStart, localEnd, key) }
            } || mentionedNearBankWord(clause, localStart, localEnd)
            if (nearBank) explicit = true
            val blocked = negation.containsMatchIn(clause) ||
                blockedPurpose.containsMatchIn(clause) ||
                transferPurpose.containsMatchIn(clause)
            if (blocked || !expenseCue.containsMatchIn(clause)) continue
            val sameLabel = prepared.filter { it.label == mention.label }
            val dedicated = sameLabel.filter { account ->
                isDedicatedAccountName(account.account.name) &&
                    mentionedNear(
                        clause, localStart, localEnd,
                        account.account.name.trim().lowercase(Locale.ROOT)
                    )
            }
            if (dedicated.isNotEmpty()) {
                // A unique full account-specific name wins over same-bank expansion. Pure bank
                // names and abbreviations are excluded from this path and keep multi-card safety.
                dedicated.forEach { matchedIds += it.account.id }
                continue
            }
            val direct = sameLabel.filter { account ->
                account.keys.any { key -> mentionedNear(clause, localStart, localEnd, key) }
            }
            // Same-bank, same-card-type accounts stay ambiguous even when a product suffix
            // (for example a platinum card name) is not present in the user's wording.
            sameLabel.filter { candidate ->
                direct.any { matched -> sameBank(matched, candidate) }
            }.forEach { matchedIds += it.account.id }
        }
        return Matched(
            assetId = matchedIds.singleOrNull(),
            explicitMention = explicit
        )
    }

    private fun canonicalLabel(label: String): String? = when (label.trim()) {
        "信用卡" -> "信用卡"
        "储蓄卡", "借记卡" -> "储蓄卡"
        else -> null
    }

    private fun hasExactNameReference(text: String, name: String): Boolean {
        val value = name.trim()
        return value.isNotEmpty() && text.contains(value, ignoreCase = true)
    }

    private fun bankKeys(account: Account): List<String> {
        val name = account.name.trim()
        val base = stripAccountSuffixes(name, account.categoryLabel.trim())
        val root = bankRoot(name)
        return listOfNotNull(name, base, root)
            .filter {
                it.length >= 2 && it.trim().lowercase(Locale.ROOT) !in genericKeys
            }
            .distinct()
    }

    private fun bankRoot(name: String): String? {
        val lower = name.lowercase(Locale.ROOT)
        val ends = mutableListOf<Int>()
        lower.indexOf("银行").takeIf { it >= 0 }?.let { ends += it + 2 }
        var from = 0
        while (from <= lower.length - 4) {
            val index = lower.indexOf("bank", from)
            if (index < 0) break
            ends += index + 4
            from = index + 1
        }
        return ends
            .filter { it in 1 until name.length }
            .map { name.substring(0, it).trim() }
            .firstOrNull { root ->
                root.length >= 2 && root.lowercase(Locale.ROOT) !in genericKeys
            }
    }

    private fun isDedicatedAccountName(name: String): Boolean {
        val value = name.trim()
        val lower = value.lowercase(Locale.ROOT)
        if (lower.length < 4) return false
        if (lower.endsWith("银行")) return false
        if (chineseBankAbbreviation.matches(lower)) return false
        if (lower.endsWith("bank")) return false
        if (englishBankOfName.matches(lower)) return false
        if (shortAsciiAlias.matches(lower)) return false
        return true
    }

    private fun specificBankIdentity(iconName: String): String? {
        val value = iconName.trim()
        if (value.isEmpty() || value == GENERIC_BANK_ICON) return null
        return value.takeIf { it.startsWith("ic_bank_") }
    }

    private fun sameBank(first: PreparedAccount, second: PreparedAccount): Boolean {
        if (first.account.id == second.account.id) return true
        if (first.bankIdentity != null && first.bankIdentity == second.bankIdentity) return true
        val firstName = first.account.name.trim().lowercase(Locale.ROOT)
        val secondName = second.account.name.trim().lowercase(Locale.ROOT)
        return nameKeysRelated(firstName, secondName, first.keys, second.keys)
    }

    private fun nameKeysRelated(
        firstName: String,
        secondName: String,
        firstKeys: List<String>,
        secondKeys: List<String>
    ): Boolean {
        fun related(left: String, right: String): Boolean =
            left.length >= 2 && right.length >= left.length && right.startsWith(left)
        return firstKeys.any { key ->
            related(key, secondName) || secondKeys.any { other -> related(key, other) }
        } || secondKeys.any { key -> related(key, firstName) }
    }

    private fun stripAccountSuffixes(name: String, label: String): String {
        val suffixes = listOf(
            label, "信用卡", "储蓄卡", "借记卡", "银行卡", "账户", "帐户", "账号", "帐号", "资产",
            "余额", "里的钱", "钱包", "卡"
        ).filter { it.isNotBlank() }.distinct().sortedByDescending { it.length }
        var value = name
        var changed = true
        while (changed) {
            changed = false
            for (suffix in suffixes) {
                if (value.length > suffix.length &&
                    value.endsWith(suffix, ignoreCase = true)
                ) {
                    value = value.dropLast(suffix.length).trim()
                    changed = true
                    break
                }
            }
        }
        return value
    }

    private fun mentionedNear(
        text: String,
        termStart: Int,
        termEnd: Int,
        key: String
    ): Boolean {
        if (key.isEmpty()) return false
        var from = 0
        while (from <= text.length - key.length) {
            val index = text.indexOf(key, from)
            if (index < 0) return false
            val end = index + key.length
            if (end <= termStart && termStart - end <= NEAR_GAP &&
                allowedGap.matches(text.substring(end, termStart))
            ) return true
            if (index >= termEnd && index - termEnd <= NEAR_GAP &&
                allowedGap.matches(text.substring(termEnd, index))
            ) return true
            from = index + 1
        }
        return false
    }

    private fun mentionedNearBankWord(
        text: String,
        termStart: Int,
        termEnd: Int
    ): Boolean = bankWord.findAll(text).any { match ->
        val start = match.range.first
        val end = match.range.last + 1
        (end <= termStart && termStart - end <= NEAR_GAP &&
            allowedGap.matches(text.substring(end, termStart))) ||
            (start >= termEnd && start - termEnd <= NEAR_GAP &&
                allowedGap.matches(text.substring(termEnd, start)))
    }

    private fun String.lastIndexBefore(index: Int, delimiters: CharArray): Int {
        for (cursor in minOf(index - 1, length - 1) downTo 0) {
            if (delimiters.contains(this[cursor])) return cursor
        }
        return -1
    }

    private fun String.indexOfFirstFrom(index: Int, delimiters: CharArray): Int {
        for (cursor in maxOf(index, 0) until length) {
            if (delimiters.contains(this[cursor])) return cursor
        }
        return -1
    }
}
