package com.example.cardtally.util

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan

/** Safe display-only Markdown for AI model text. Raw content and model context are never changed. */
object AiReplyMarkdown {
    private val headingLine = Regex("""^(\s{0,3})(#{1,6})\s+(.*)$""")
    private val quoteLine = Regex("""^(\s{0,3})>\s?(.*)$""")
    private val unorderedLine = Regex("""^(\s*)[-*+•·]\s+(.*)$""")
    private val orderedLine = Regex("""^(\s*)(\d+)[.)、]\s+(.*)$""")
    private val horizontalRule = Regex("""^\s*(?:-{3,}|\*{3,}|_{3,})\s*$""")
    private val fenceLine = Regex("""^\s*```""")
    private val inline = Regex(
        """`([^`\n]+)`|\*\*(?=\S)([^*\n]*?\S)\*\*|__(?=\S)([^_\n]*?\S)__|~~(?=\S)([^~\n]*?\S)~~|(?<!\*)\*(?!\s)([^*\n]+?)(?<!\s)\*(?!\*)|(?<![\w_])_(?!\s)([^_\n]+?)(?<!\s)_(?![\w_])"""
    )

    fun format(text: String): CharSequence = format(null, text)

    fun format(context: Context?, text: String): CharSequence {
        if (text.isEmpty()) return text
        val rendered = SpannableStringBuilder()
        val lines = text.split('\n')
        var inFence = false
        var index = 0
        while (index < lines.size) {
            val rawLine = lines[index]
            if (fenceLine.containsMatchIn(rawLine)) {
                inFence = !inFence
                if (index < lines.lastIndex) rendered.append('\n')
                index++
                continue
            }
            if (!inFence) {
                val tableEnd = tableBlockEnd(lines, index)
                if (tableEnd > index) {
                    appendTableBlock(rendered, lines.subList(index, tableEnd), context)
                    if (tableEnd - 1 < lines.lastIndex) rendered.append('\n')
                    index = tableEnd
                    continue
                }
            }
            if (inFence) {
                val start = rendered.length
                rendered.append(rawLine)
                applyCodeSpan(rendered, start, rendered.length, context)
            } else {
                appendMarkdownLine(rendered, rawLine, context)
            }
            if (index < lines.lastIndex) rendered.append('\n')
            index++
        }
        if (rendered.toString() == text) return text
        return rendered
    }

    /** True for a Markdown-style pipe table row; callers use it to route rows away from raw pipes. */
    fun isTableRow(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || fenceLine.containsMatchIn(trimmed)) return false
        if (!trimmed.contains('|')) return false
        return splitTableCells(trimmed).size >= 2
    }

    private fun tableBlockEnd(lines: List<String>, start: Int): Int {
        var end = start
        while (end < lines.size && isTableRow(lines[end])) end++
        if (end == start) return start
        val block = lines.subList(start, end)
        val hasEdgePipe = block.any {
            val trimmed = it.trim()
            trimmed.startsWith('|') || trimmed.endsWith('|')
        }
        val hasSeparator = block.any { splitTableCells(it.trim()).all(::isSeparatorCell) }
        // Treat consecutive or edge-piped rows as a table; a lone inline "a | b" sentence stays prose.
        return if (block.size >= 2 || hasEdgePipe || hasSeparator) end else start
    }

    private fun appendTableBlock(
        rendered: SpannableStringBuilder,
        block: List<String>,
        context: Context?
    ) {
        val rows = block.map { splitTableCells(it.trim()) }.filterNot { cells ->
            cells.isNotEmpty() && cells.all(::isSeparatorCell)
        }
        if (rows.isEmpty()) return
        val hasHeader = rows.size >= 2
        val headers = if (hasHeader) rows.first() else emptyList()
        val dataRows = if (hasHeader) rows.drop(1) else rows
        dataRows.forEachIndexed { rowIndex, cells ->
            if (rowIndex > 0) rendered.append('\n')
            rendered.append("• ")
            val width = maxOf(cells.size, if (hasHeader) headers.size else 0)
            var wroteField = false
            for (column in 0 until width) {
                val value = cells.getOrNull(column)?.trim().orEmpty()
                val header = headers.getOrNull(column)?.trim().orEmpty()
                if (value.isEmpty() && header.isEmpty()) continue
                if (wroteField) rendered.append("；")
                if (hasHeader && header.isNotEmpty()) {
                    appendInline(rendered, header, context)
                    rendered.append("：")
                }
                if (value.isNotEmpty()) appendInline(rendered, value, context)
                wroteField = true
            }
        }
    }

    private fun splitTableCells(line: String): List<String> {
        var body = line
        if (body.startsWith("|")) body = body.substring(1)
        if (body.endsWith("|") && !body.endsWith("\\|")) body = body.dropLast(1)
        val cells = mutableListOf<String>()
        val current = StringBuilder()
        var escaped = false
        body.forEach { ch ->
            when {
                escaped -> {
                    // Keep visible content free of raw Markdown table delimiters.
                    current.append(if (ch == '|') '｜' else ch)
                    escaped = false
                }
                ch == '\\' -> escaped = true
                ch == '|' -> {
                    cells.add(current.toString().trim())
                    current.clear()
                }
                else -> current.append(ch)
            }
        }
        if (escaped) current.append('\\')
        cells.add(current.toString().trim())
        return cells
    }

    private fun isSeparatorCell(cell: String): Boolean =
        cell.isNotEmpty() && cell.matches(Regex(""":?-{1,}:?"""))

    private fun appendMarkdownLine(
        rendered: SpannableStringBuilder,
        rawLine: String,
        context: Context?
    ) {
        if (horizontalRule.matches(rawLine)) {
            rendered.append("────────")
            return
        }
        val heading = headingLine.matchEntire(rawLine)
        if (heading != null) {
            val level = heading.groupValues[2].length
            val content = heading.groupValues[3]
            val start = rendered.length
            appendInline(rendered, content, context)
            val end = rendered.length
            if (end > start) {
                rendered.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                rendered.setSpan(
                    RelativeSizeSpan(if (level <= 2) 1.16f else 1.08f),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            return
        }
        val quote = quoteLine.matchEntire(rawLine)
        if (quote != null) {
            rendered.append("│ ")
            val start = rendered.length
            appendInline(rendered, quote.groupValues[2], context)
            val end = rendered.length
            if (end > start) {
                rendered.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            return
        }
        val unordered = unorderedLine.matchEntire(rawLine)
        if (unordered != null) {
            rendered.append(unordered.groupValues[1]).append("• ")
            appendInline(rendered, unordered.groupValues[2], context)
            return
        }
        val ordered = orderedLine.matchEntire(rawLine)
        if (ordered != null) {
            rendered.append(ordered.groupValues[1])
                .append(ordered.groupValues[2]).append(". ")
            appendInline(rendered, ordered.groupValues[3], context)
            return
        }
        appendInline(rendered, rawLine, context)
    }

    private fun appendInline(
        rendered: SpannableStringBuilder,
        text: String,
        context: Context?
    ) {
        var cursor = 0
        inline.findAll(text).forEach { match ->
            if (match.range.first < cursor) return@forEach
            rendered.append(text, cursor, match.range.first)
            val start = rendered.length
            when {
                match.groups[1] != null -> {
                    rendered.append(match.groupValues[1])
                    applyCodeSpan(rendered, start, rendered.length, context)
                }
                match.groups[2] != null -> {
                    rendered.append(match.groupValues[2])
                    rendered.setSpan(
                        StyleSpan(Typeface.BOLD), start, rendered.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                match.groups[3] != null -> {
                    rendered.append(match.groupValues[3])
                    rendered.setSpan(
                        StyleSpan(Typeface.BOLD), start, rendered.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                match.groups[4] != null -> {
                    rendered.append(match.groupValues[4])
                    rendered.setSpan(
                        StrikethroughSpan(), start, rendered.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                match.groups[5] != null -> {
                    rendered.append(match.groupValues[5])
                    rendered.setSpan(
                        StyleSpan(Typeface.ITALIC), start, rendered.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                match.groups[6] != null -> {
                    rendered.append(match.groupValues[6])
                    rendered.setSpan(
                        StyleSpan(Typeface.ITALIC), start, rendered.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                else -> rendered.append(match.value)
            }
            cursor = match.range.last + 1
        }
        rendered.append(text, cursor, text.length)
    }

    private fun applyCodeSpan(
        rendered: SpannableStringBuilder,
        start: Int,
        end: Int,
        context: Context?
    ) {
        if (end <= start) return
        rendered.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (context != null) {
            val background = ThemeColorHelper.resolveColor(
                context, com.google.android.material.R.attr.colorSurfaceContainerLow
            )
            rendered.setSpan(
                BackgroundColorSpan(background), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }
}
