package com.example.cardtally.ai

import java.util.Locale

/**
 * Pure, deterministic coverage checks for native advice and model-visible query metadata.
 * Finishing every page of a narrower/filtered query is not the same as covering an explicit
 * spending period. No totals, balances, attachments or chat history are read or sent here.
 */
internal object AiRecordCoverage {
    data class Period(val start: String, val end: String)

    /** All effective pagination conditions; after is a stable cursor identity. */
    data class Scope(
        val start: String?,
        val end: String?,
        val keyword: String?,
        val categoryId: Long?,
        val after: String?
    )

    data class Page(val scope: Scope, val next: Scope?)

    data class Assessment(
        val partial: Boolean,
        val requested: Period?,
        val chainsComplete: Boolean,
        val coversRequested: Boolean,
        val requestedPeriods: List<Period> = listOfNotNull(requested)
    )

    fun assess(requested: Period?, pages: List<Page>): Assessment =
        assess(listOfNotNull(requested), pages)

    fun assess(requested: List<Period>, pages: List<Page>): Assessment {
        val periods = requested.distinct()
        if (pages.isEmpty()) return Assessment(true, periods.singleOrNull(), false, false, periods)
        val complete = chainsComplete(pages)
        val covered = periods.isNotEmpty() && complete && coversRequested(periods, pages)
        val partial = if (periods.isEmpty()) !complete else !covered
        return Assessment(partial, periods.singleOrNull(), complete, covered, periods)
    }

    private fun chainsComplete(pages: List<Page>): Boolean {
        val grouped = pages.groupBy { it.scope }
        if (grouped.values.any { group -> group.map { it.next }.toSet().size > 1 }) return false
        val byScope = grouped.mapValues { it.value.first() }
        val linked = pages.mapNotNull { it.next }.toSet()
        if (!byScope.keys.containsAll(linked)) return false
        // A cursored page must belong to a chain started in this turn with the same filters.
        if (byScope.keys.any { it.after != null && it !in linked }) return false
        val roots = byScope.keys.filter { it.after == null }
        if (roots.isEmpty()) return false
        for (root in roots) {
            var current: Scope? = root
            val seen = mutableSetOf<Scope>()
            while (current != null) {
                if (!seen.add(current)) return false
                val page = byScope[current] ?: return false
                current = page.next
            }
        }
        return true
    }

    private fun coversRequested(requested: List<Period>, pages: List<Page>): Boolean {
        val intervals = pages.asSequence()
            .map { it.scope }
            .filter { it.after == null && it.keyword == null && it.categoryId == null }
            .mapNotNull { scope ->
                val start = scope.start?.let { day(it) } ?: MIN_DAY
                val end = scope.end?.let { day(it) } ?: MAX_DAY
                if (scope.start != null && start == null) return@mapNotNull null
                if (scope.end != null && end == null) return@mapNotNull null
                if (start <= end) start to end else null
            }
            .sortedBy { it.first }
            .toList()
        if (intervals.isEmpty()) return false
        val merged = mutableListOf<Pair<Int, Int>>()
        for ((start, end) in intervals) {
            val last = merged.lastOrNull()
            if (last == null || start > last.second + 1) {
                merged.add(start to end)
            } else if (end > last.second) {
                merged[merged.lastIndex] = last.first to end
            }
        }
        return requested.all { period ->
            val start = day(period.start) ?: return@all false
            val end = day(period.end) ?: return@all false
            if (start > end) return@all false
            merged.any { it.first <= start && it.second >= end }
        }
    }

    fun requestedPeriod(request: String, today: String): Period? =
        requestedPeriods(request, today).singleOrNull()

    fun requestedPeriods(request: String, today: String): List<Period> {
        val todayParts = parts(today) ?: return emptyList()
        val state = ParserState(request)
        parseIsoDateRanges(state)
        parseChineseDateRanges(state, todayParts.year)
        parseEnglishDateRanges(state, todayParts.year)
        parseIsoMonthRanges(state)
        parseChineseMonthRanges(state, todayParts.year)
        parseEnglishSingleDates(state)
        parseEnglishMonthLists(state, todayParts.year)
        parseChineseMonthTokens(state, todayParts.year)
        parseIsoMonthTokens(state)
        parseRelativeTerms(state, todayParts, today)
        return state.found.sortedBy { it.index }.map { it.period }.distinct()
    }

    private fun parseIsoDateRanges(state: ParserState) {
        ISO_DATE_RANGE.findAll(state.working.toString()).forEach { match ->
            val start = date(match.groupValues[1].toIntOrNull(), match.groupValues[2].toIntOrNull(), match.groupValues[3].toIntOrNull())
            val end = date(match.groupValues[4].toIntOrNull(), match.groupValues[5].toIntOrNull(), match.groupValues[6].toIntOrNull())
            val period = if (start != null && end != null) validPeriod(start, end) else null
            state.mask(match.range)
            if (period != null) state.found.add(Found(match.range.first, period))
        }
    }

    private fun parseChineseDateRanges(state: ParserState, todayYear: Int) {
        CHINESE_DATE_RANGE.findAll(state.working.toString()).forEach { match ->
            val startYear = resolveChineseYear(match.groupValues[1], todayYear)
            val startMonth = match.groupValues[2].toIntOrNull()
            val startDay = match.groupValues[3].toIntOrNull()
            val endYearToken = match.groupValues[4].trim().takeIf { it.isNotEmpty() }
            var endYear = endYearToken?.let { resolveChineseYear(it, todayYear) } ?: startYear
            val endMonth = match.groupValues[5].toIntOrNull() ?: startMonth
            val endDay = match.groupValues[6].toIntOrNull()
            if (endYearToken == null && startMonth != null && endMonth != null && endMonth < startMonth) {
                endYear = startYear?.plus(1)
            }
            val start = date(startYear, startMonth, startDay)
            val end = date(endYear, endMonth, endDay)
            val period = if (start != null && end != null) validPeriod(start, end) else null
            state.mask(match.range)
            if (period != null) state.found.add(Found(match.range.first, period))
        }
    }

    private fun parseEnglishDateRanges(state: ParserState, todayYear: Int) {
        ENGLISH_FULL_DATE_RANGE.findAll(state.working.toString()).forEach { match ->
            val start = date(
                match.groupValues[3].toIntOrNull(), englishMonth(match.groupValues[1]), match.groupValues[2].toIntOrNull()
            )
            val end = date(
                match.groupValues[6].toIntOrNull(), englishMonth(match.groupValues[4]), match.groupValues[5].toIntOrNull()
            )
            val period = if (start != null && end != null) validPeriod(start, end) else null
            state.mask(match.range)
            if (period != null) state.found.add(Found(match.range.first, period))
        }
        ENGLISH_DAY_RANGE.findAll(state.working.toString()).forEach { match ->
            val month = englishMonth(match.groupValues[1])
            val explicitYear = match.groupValues[4].takeIf { it.isNotEmpty() }?.toIntOrNull()
            val relativeYear = match.groupValues[5].takeIf { it.isNotEmpty() }
                ?.let { resolveEnglishYear(it, todayYear) }
            val year = explicitYear ?: relativeYear
            val start = date(year, month, match.groupValues[2].toIntOrNull())
            val end = date(year, month, match.groupValues[3].toIntOrNull())
            val period = if (start != null && end != null) validPeriod(start, end) else null
            state.mask(match.range)
            if (period != null) state.found.add(Found(match.range.first, period))
        }
    }

    private fun parseIsoMonthRanges(state: ParserState) {
        ISO_MONTH_RANGE.findAll(state.working.toString()).forEach { match ->
            val start = monthPeriod(match.groupValues[1].toIntOrNull(), match.groupValues[2].toIntOrNull())
            val end = monthPeriod(match.groupValues[3].toIntOrNull(), match.groupValues[4].toIntOrNull())
            val period = if (start != null && end != null) validPeriod(start.start, end.end) else null
            state.mask(match.range)
            if (period != null) state.found.add(Found(match.range.first, period))
        }
    }

    private fun parseChineseMonthRanges(state: ParserState, todayYear: Int) {
        CHINESE_MONTH_RANGE.findAll(state.working.toString()).forEach { match ->
            val startYear = resolveChineseYear(match.groupValues[1], todayYear)
            val startMonth = match.groupValues[2].toIntOrNull()
            val endYearToken = match.groupValues[3].trim().takeIf { it.isNotEmpty() }
            val endMonth = match.groupValues[4].toIntOrNull()
            var endYear = endYearToken?.let { resolveChineseYear(it, todayYear) } ?: startYear
            if (endYearToken == null && startMonth != null && endMonth != null && endMonth < startMonth) {
                endYear = startYear?.plus(1)
            }
            val start = monthPeriod(startYear, startMonth)
            val end = monthPeriod(endYear, endMonth)
            val period = if (start != null && end != null) validPeriod(start.start, end.end) else null
            state.mask(match.range)
            if (period != null) state.found.add(Found(match.range.first, period))
        }
    }

    private fun parseEnglishSingleDates(state: ParserState) {
        // A single calendar day is not a spending interval; mask it so a trailing "last year"
        // cannot be mistaken for a whole-year period.
        ENGLISH_SINGLE_DATE.findAll(state.working.toString()).forEach { match ->
            state.mask(match.range)
        }
    }

    private fun parseEnglishMonthLists(state: ParserState, todayYear: Int) {
        ENGLISH_MONTH_LIST.findAll(state.working.toString()).forEach { match ->
            val year = match.groupValues[4].takeIf { it.isNotEmpty() }?.toIntOrNull()
                ?: resolveEnglishYear(match.groupValues[3], todayYear)
            val months = ENGLISH_MONTH_NAME.findAll(match.groupValues[1] + match.groupValues[2])
                .mapNotNull { englishMonth(it.value) }
                .toList()
            state.mask(match.range)
            if (year != null) {
                months.forEach { month -> monthPeriod(year, month)?.let { state.found.add(Found(match.range.first, it)) } }
            }
        }
    }

    private fun parseChineseMonthTokens(state: ParserState, todayYear: Int) {
        val snapshot = state.working.toString()
        val matches = CHINESE_MONTH_TOKEN.findAll(snapshot).toList()
        var previousYear: Int? = null
        var previousEnd = -1
        for (match in matches) {
            val yearToken = match.groupValues[1].trim().takeIf { it.isNotEmpty() }
            val month = match.groupValues[2].toIntOrNull()
            val gap = if (previousEnd >= 0) snapshot.substring(previousEnd, match.range.first) else ""
            val year = when {
                yearToken != null -> resolveChineseYear(yearToken, todayYear)
                previousYear != null && CHINESE_LIST_GAP.matches(gap) -> previousYear
                else -> todayYear
            }
            if (year != null) monthPeriod(year, month)?.let { state.found.add(Found(match.range.first, it)) }
            previousYear = year
            previousEnd = match.range.last + 1
        }
        matches.forEach { state.mask(it.range) }
    }

    private fun parseIsoMonthTokens(state: ParserState) {
        ISO_MONTH_TOKEN.findAll(state.working.toString()).forEach { match ->
            val period = monthPeriod(match.groupValues[1].toIntOrNull(), match.groupValues[2].toIntOrNull())
            state.mask(match.range)
            if (period != null) state.found.add(Found(match.range.first, period))
        }
    }

    private fun parseRelativeTerms(state: ParserState, todayParts: DateParts, today: String) {
        fun addRelative(pattern: String, option: RegexOption = RegexOption.IGNORE_CASE, period: (String) -> Period?) {
            val snapshot = state.working.toString()
            Regex(pattern, option).findAll(snapshot).forEach { match ->
                val value = period(match.value)
                if (value != null) state.found.add(Found(match.range.first, value))
                state.mask(match.range)
            }
        }
        addRelative("""上个月|上月""") { previousMonth(todayParts.year, todayParts.month)?.let { ym ->
            Period(date(ym.first, ym.second, 1)!!, date(ym.first, ym.second, lastDay(ym.first, ym.second))!!)
        } }
        addRelative("""本月|这个月|这一个月|当月""") {
            Period(date(todayParts.year, todayParts.month, 1)!!, today)
        }
        addRelative("""去年(?!\s*\d{1,2}月)""") {
            previousYear(todayParts.year)?.let { Period(date(it, 1, 1)!!, date(it, 12, 31)!!) }
        }
        addRelative("""前年(?!\s*\d{1,2}月)""") {
            (todayParts.year - 2).takeIf { it >= 1 }?.let { Period(date(it, 1, 1)!!, date(it, 12, 31)!!) }
        }
        addRelative("""(?:今年|本年度?)(?!\s*\d{1,2}月)""") {
            Period(date(todayParts.year, 1, 1)!!, today)
        }
        addRelative("""\blast month\b|\bprevious month\b""") {
            previousMonth(todayParts.year, todayParts.month)?.let { ym ->
                Period(date(ym.first, ym.second, 1)!!, date(ym.first, ym.second, lastDay(ym.first, ym.second))!!)
            }
        }
        addRelative("""\b(?:this|current) month\b""") {
            Period(date(todayParts.year, todayParts.month, 1)!!, today)
        }
        addRelative("""\blast year\b|\bprevious year\b""") { _ ->
            previousYear(todayParts.year)?.let { Period(date(it, 1, 1)!!, date(it, 12, 31)!!) }
        }
        addRelative("""\b(?:this|current) year\b""") {
            Period(date(todayParts.year, 1, 1)!!, today)
        }
        addRelative("""今天|今日|\btoday\b""") {
            Period(today, today)
        }
    }

    private data class Found(val index: Int, val period: Period)

    private class ParserState(original: String) {
        val working = StringBuilder(original)
        val found = mutableListOf<Found>()

        fun mask(range: IntRange) {
            for (index in range) if (index in working.indices) working.setCharAt(index, ' ')
        }
    }

    private fun resolveChineseYear(token: String, todayYear: Int): Int? {
        val value = token.trim()
        if (value.isEmpty()) return null
        val resolved = when (value) {
            "去年" -> todayYear - 1
            "前年" -> todayYear - 2
            "今年", "本年", "本年度" -> todayYear
            "明年" -> todayYear + 1
            "后年" -> todayYear + 2
            else -> value.removeSuffix("年").toIntOrNull()
        }
        return resolved?.takeIf { it in 1..9999 }
    }

    private fun resolveEnglishYear(token: String, todayYear: Int): Int? {
        val resolved = when (token.trim().lowercase(Locale.ROOT)) {
            "last year", "previous year" -> todayYear - 1
            "this year", "current year" -> todayYear
            "next year" -> todayYear + 1
            else -> token.trim().toIntOrNull()
        }
        return resolved?.takeIf { it in 1..9999 }
    }

    private fun englishMonth(name: String): Int? = when (name.lowercase(Locale.ROOT)) {
        "january", "jan" -> 1
        "february", "feb" -> 2
        "march", "mar" -> 3
        "april", "apr" -> 4
        "may" -> 5
        "june", "jun" -> 6
        "july", "jul" -> 7
        "august", "aug" -> 8
        "september", "sept", "sep" -> 9
        "october", "oct" -> 10
        "november", "nov" -> 11
        "december", "dec" -> 12
        else -> null
    }

    private data class DateParts(val year: Int, val month: Int, val day: Int)

    private fun parts(value: String): DateParts? {
        val match = Regex("""(\d{4})-(\d{2})-(\d{2})""").matchEntire(value) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        if (year !in 1..9999 || month !in 1..12 || day !in 1..lastDay(year, month)) return null
        return DateParts(year, month, day)
    }

    private fun date(year: Int?, month: Int?, day: Int?): String? {
        if (year == null || month == null || day == null) return null
        if (year !in 1..9999 || month !in 1..12 || day !in 1..lastDay(year, month)) return null
        return String.format(Locale.ROOT, "%04d-%02d-%02d", year, month, day)
    }

    private fun validPeriod(start: String, end: String): Period? {
        val startDay = day(start) ?: return null
        val endDay = day(end) ?: return null
        return if (startDay <= endDay) Period(start, end) else null
    }

    private fun monthPeriod(year: Int?, month: Int?): Period? {
        if (year == null || month == null || year !in 1..9999 || month !in 1..12) return null
        return Period(date(year, month, 1)!!, date(year, month, lastDay(year, month))!!)
    }

    private fun previousMonth(year: Int, month: Int): Pair<Int, Int>? =
        if (month > 1) year to (month - 1) else if (year > 1) (year - 1) to 12 else null

    private fun previousYear(year: Int): Int? = if (year > 1) year - 1 else null

    private fun lastDay(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        else -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
    }

    private fun day(value: String): Int? {
        val parsed = parts(value) ?: return null
        var year = parsed.year
        year -= if (parsed.month <= 2) 1 else 0
        val era = (if (year >= 0) year else year - 399) / 400
        val yearOfEra = year - era * 400
        val dayOfYear = (153 * (parsed.month + if (parsed.month > 2) -3 else 9) + 2) / 5 + parsed.day - 1
        val dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
        return era * 146097 + dayOfEra - 719468
    }

    private const val YEAR_TOKEN = """(?:(?:去年|前年|今年|本年度?|明年|后年)|\d{4}年)"""
    private const val MONTH_NAME = """(?:January|February|March|April|May|June|July|August|September|October|November|December|Sept|Sep|Jan|Feb|Mar|Apr|Jun|Jul|Aug|Oct|Nov|Dec)"""
    private const val YEAR_SUFFIX = """(?:last year|previous year|this year|current year|next year)"""

    private val ISO_DATE_RANGE = Regex(
        """(?<!\d)(\d{4})-(\d{2})-(\d{2})\s*(?:至|到|~|—|–|-|\bto\b|\bthrough\b|\buntil\b)\s*(\d{4})-(\d{2})-(\d{2})(?!\d)""",
        RegexOption.IGNORE_CASE
    )
    private val CHINESE_DATE_RANGE = Regex(
        """(?<!\d)($YEAR_TOKEN)\s*(\d{1,2})月(\d{1,2})[日号]?\s*(?:至|到|~|—|–|-)\s*(?:($YEAR_TOKEN)\s*)?(?:(\d{1,2})月\s*)?(\d{1,2})[日号]?(?!\d)"""
    )
    private val ENGLISH_FULL_DATE_RANGE = Regex(
        """\b($MONTH_NAME)\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(\d{4})\s*(?:to|through|until|-|—|–|至|到)\s*($MONTH_NAME)\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(\d{4})\b""",
        RegexOption.IGNORE_CASE
    )
    private val ENGLISH_DAY_RANGE = Regex(
        """\b($MONTH_NAME)\s+(\d{1,2})(?:st|nd|rd|th)?\s*(?:to|through|until|-|—|–)\s*(\d{1,2})(?:st|nd|rd|th)?,?\s+(?:(\d{4})|($YEAR_SUFFIX))\b""",
        RegexOption.IGNORE_CASE
    )
    private val ISO_MONTH_RANGE = Regex(
        """(?<!\d)(\d{4})-(\d{2})\s*(?:至|到|~|—|–|-|\bto\b|\bthrough\b|\buntil\b)\s*(\d{4})-(\d{2})(?!-\d)(?!\d)""",
        RegexOption.IGNORE_CASE
    )
    private val CHINESE_MONTH_RANGE = Regex(
        """(?<!\d)($YEAR_TOKEN)\s*(\d{1,2})月\s*(?:至|到|~|—|–|-)\s*(?:($YEAR_TOKEN)\s*)?(\d{1,2})月(?!\s*\d{1,2}\s*[日号])"""
    )
    private val ENGLISH_SINGLE_DATE = Regex(
        """\b($MONTH_NAME)\s+(\d{1,2})(?:st|nd|rd|th)?(?:,?\s+(?:(\d{4})|($YEAR_SUFFIX)))?\b""",
        RegexOption.IGNORE_CASE
    )
    private val ENGLISH_MONTH_LIST = Regex(
        """\b($MONTH_NAME)((?:\s*(?:,|&|/|\band\b|\bvs\.?\b|\bversus\b|\bto\b|\bthrough\b|—|–|-)\s*$MONTH_NAME)*)\s*,?\s*(?:in\s+|of\s+)?($YEAR_SUFFIX|(\d{4}))\b""",
        RegexOption.IGNORE_CASE
    )
    private val ENGLISH_MONTH_NAME = Regex("""\b($MONTH_NAME)\b""", RegexOption.IGNORE_CASE)
    private val CHINESE_MONTH_TOKEN = Regex(
        """(?<!\d)((?:$YEAR_TOKEN)\s*)?(\d{1,2})月(?!\s*\d{1,2}\s*[日号])"""
    )
    private val CHINESE_LIST_GAP = Regex(
        """^\s*(?:(?:和|与|及|以及|、|,|，|/|&|vs\.?|对比|到|至|-|—|–)\s*)*$""",
        RegexOption.IGNORE_CASE
    )
    private val ISO_MONTH_TOKEN = Regex("""(?<!\d)(\d{4})-(\d{2})(?!-\d)(?!\d)""")

    private val MIN_DAY = day("0001-01-01")!!
    private val MAX_DAY = day("9999-12-31")!!
}
