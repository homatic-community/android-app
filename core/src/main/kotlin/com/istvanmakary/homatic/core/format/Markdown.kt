package com.istvanmakary.homatic.core.format

/** Column alignment of a pipe table (SwiftUI `HorizontalAlignment` on iOS). */
enum class MarkdownAlign { LEADING, CENTER, TRAILING }

/**
 * Markdown the way HA's markdown card shows it: paragraphs (a single newline is a line break), headings, lists,
 * quotes, rules, pipe tables and the common inline HTML (`<small>`, `<b>`, `<i>`, `<br>`). Inline formatting
 * (bold, italic, code, links) is parsed by [inline] into [MarkdownSpan]s; rendering is the UI's job.
 */
sealed interface MarkdownBlock {
    data class Paragraph(val lines: List<String>) : MarkdownBlock
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Quote(val lines: List<String>) : MarkdownBlock
    data object Rule : MarkdownBlock
    data class Table(val header: List<String>, val align: List<MarkdownAlign>, val rows: List<List<String>>) : MarkdownBlock

    companion object {
        private val BR = Regex("<br\\s*/?>", setOf(RegexOption.IGNORE_CASE))
        private val HEADING = Regex("^(#{1,6})\\s+(.*)$")
        private val RULE = Regex("-{3,}|\\*{3,}|_{3,}")
        private val LIST = Regex("^[-*+]\\s+(.*)$")
        private val SEPARATOR_CELL = Regex(":?-+:?")

        /** Swift's `CharacterSet.whitespaces`: tab and Unicode space separators (no line breaks). */
        private fun isHSpace(c: Char) = c == '\t' || Character.getType(c) == Character.SPACE_SEPARATOR.toInt()
        private fun String.trimH(): String = trim(::isHSpace)

        fun parse(source: String): List<MarkdownBlock> {
            val normalized = source.replace(BR, "\n").replace("&nbsp;", " ")
            val lines = normalized.split("\n")
            val out = mutableListOf<MarkdownBlock>()
            var para = mutableListOf<String>()
            var quote = mutableListOf<String>()
            fun flushPara() { if (para.isNotEmpty()) { out += Paragraph(para); para = mutableListOf() } }
            fun flushQuote() { if (quote.isNotEmpty()) { out += Quote(quote); quote = mutableListOf() } }
            fun flush() { flushPara(); flushQuote() }
            var i = 0
            while (i < lines.size) {
                val line = lines[i]
                val t = line.trimH()
                val align = if (t.startsWith("|") && i + 1 < lines.size) separator(lines[i + 1]) else null
                if (t.isEmpty()) {
                    flush()
                } else if (align != null) {
                    flush()
                    val header = cells(t)
                    val rows = mutableListOf<List<String>>()
                    i += 2
                    while (i < lines.size && lines[i].trimH().startsWith("|")) { rows += cells(lines[i]); i++ }
                    val n = header.size
                    out += Table(header, (0 until n).map { if (it < align.size) align[it] else MarkdownAlign.LEADING }, rows)
                    continue
                } else if (HEADING.find(t) != null) {
                    val m = HEADING.find(t)!!
                    flush()
                    out += Heading(m.groupValues[1].length, m.groupValues[2])
                } else if (RULE.matches(t)) {
                    flush()
                    out += Rule
                } else if (t.startsWith(">")) {
                    flushPara()
                    quote += t.drop(1).trimH()
                } else if (LIST.find(t) != null) {
                    flushQuote()
                    val indent = if (line.takeWhile { it == ' ' }.length >= 2) "    " else ""
                    para += indent + "•  " + LIST.find(t)!!.groupValues[1]
                } else {
                    flushQuote()
                    para += t
                }
                i++
            }
            flush()
            return out
        }

        /** "|:--|--:|:-:|" → column alignments; null if the line isn't a table separator. */
        private fun separator(line: String): List<MarkdownAlign>? {
            val parts = cells(line)
            if (parts.isEmpty() || !parts.all { SEPARATOR_CELL.matches(it) }) return null
            return parts.map { p ->
                when (p.startsWith(":") to p.endsWith(":")) {
                    true to true -> MarkdownAlign.CENTER
                    false to true -> MarkdownAlign.TRAILING
                    else -> MarkdownAlign.LEADING
                }
            }
        }

        private fun cells(line: String): List<String> {
            var t = line.trimH()
            if (t.startsWith("|")) t = t.drop(1)
            if (t.endsWith("|")) t = t.dropLast(1)
            return t.split("|").map { it.trimH() }
        }

        private val TAG_BOLD = Regex("</?(b|strong)>", setOf(RegexOption.IGNORE_CASE))
        private val TAG_ITALIC = Regex("</?(i|em)>", setOf(RegexOption.IGNORE_CASE))
        private val TAG_STRIP = Regex("</?(span|div|font|center|p|u|sup|sub|ha-icon|ha-alert)\\b[^>]*>", setOf(RegexOption.IGNORE_CASE))

        /**
         * Lines → styled spans: inline Markdown per line, `<small>…</small>` (may span lines) smaller and dimmer.
         * Adjacent spans with the same style are merged; line breaks are plain `"\n"` text.
         */
        fun inline(lines: List<String>): List<MarkdownSpan> {
            val out = mutableListOf<MarkdownSpan>()
            var small = false
            for ((n, raw) in lines.withIndex()) {
                if (n > 0) out += MarkdownSpan("\n")
                val line = raw.replace(TAG_BOLD, "**").replace(TAG_ITALIC, "*").replace(TAG_STRIP, "")
                var rest = line
                while (rest.isNotEmpty()) {
                    val tag = if (small) "</small>" else "<small>"
                    val at = rest.indexOf(tag, ignoreCase = true)
                    val piece = if (at >= 0) rest.substring(0, at) else rest
                    if (piece.isNotEmpty()) InlineParser.parse(piece, MarkdownSpan("", small = small), out)
                    if (at < 0) break
                    small = !small
                    rest = rest.substring(at + tag.length)
                }
            }
            return merge(out)
        }

        /** The plain text of [inline]. */
        fun plainText(spans: List<MarkdownSpan>): String = spans.joinToString("") { it.text }

        private fun merge(spans: List<MarkdownSpan>): List<MarkdownSpan> {
            val out = mutableListOf<MarkdownSpan>()
            for (s in spans) {
                if (s.text.isEmpty()) continue
                val last = out.lastOrNull()
                if (last != null && last.copy(text = "") == s.copy(text = "")) out[out.lastIndex] = last.copy(text = last.text + s.text) else out += s
            }
            return out
        }
    }
}

/** A run of inline text with one style. */
data class MarkdownSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val strike: Boolean = false,
    /** `<small>`: footnote size, secondary colour. */
    val small: Boolean = false,
    val link: String? = null,
    /** The URL of an inline image: [text] is its alt text (the UI may draw the image or just the text). */
    val image: String? = null,
)

/** The inline subset of CommonMark that `AttributedString(markdown:)` handles for these cards: emphasis, strong, strike, code, links, escapes. */
private object InlineParser {
    private const val PUNCT = "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~"

    fun parse(s: String, style: MarkdownSpan, out: MutableList<MarkdownSpan>) {
        val sb = StringBuilder()
        fun flush() { if (sb.isNotEmpty()) { out += style.copy(text = sb.toString()); sb.setLength(0) } }
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length && s[i + 1] in PUNCT) { sb.append(s[i + 1]); i += 2; continue }
            if (c == '&') {
                val m = ENTITY.matchAt(s, i)
                if (m != null) { sb.append(ENTITIES[m.value]); i += m.value.length; continue }
            }
            if (c == '`') {
                var n = 0
                while (i + n < s.length && s[i + n] == '`') n++
                val close = findBacktickRun(s, i + n, n)
                if (close >= 0) {
                    flush()
                    var code = s.substring(i + n, close).replace('\n', ' ')
                    if (code.length > 2 && code.startsWith(" ") && code.endsWith(" ") && code.isNotBlank()) code = code.substring(1, code.length - 1)
                    out += style.copy(text = code, code = true)
                    i = close + n
                } else { sb.append(s, i, i + n); i += n }
                continue
            }
            if (c == '*' || c == '_' || c == '~') {
                var n = 0
                while (i + n < s.length && s[i + n] == c) n++
                var done = false
                var k = if (c == '~') (if (n <= 2) n else 0) else minOf(n, 3)
                while (k >= 1 && !done) {
                    val close = findClose(s, i, c, k)
                    if (close >= 0) {
                        flush()
                        val inner = s.substring(i + k, close)
                        val st = when {
                            c == '~' -> style.copy(strike = true)
                            k == 1 -> style.copy(italic = true)
                            k == 2 -> style.copy(bold = true)
                            else -> style.copy(bold = true, italic = true)
                        }
                        parse(inner, st, out)
                        i = close + k
                        done = true
                    } else k = if (c == '~') 0 else k - 1
                }
                if (!done) { sb.append(s, i, i + n); i += n }
                continue
            }
            if (c == '[' || (c == '!' && i + 1 < s.length && s[i + 1] == '[')) {
                val image = c == '!'
                val open = if (image) i + 1 else i
                val link = parseLink(s, open)
                if (link != null) {
                    flush()
                    val (label, url, end) = link
                    if (image) { if (label.isNotEmpty()) parse(label, style.copy(image = url), out) } else parse(label, style.copy(link = url), out)
                    i = end
                    continue
                }
            }
            if (c == '<') {
                val m = AUTOLINK.matchAt(s, i)
                if (m != null) {
                    flush()
                    val url = m.groupValues[1]
                    out += style.copy(text = url, link = if (url.contains('@') && !url.contains(':')) "mailto:$url" else url)
                    i += m.value.length
                    continue
                }
            }
            sb.append(c); i++
        }
        flush()
    }

    private fun findBacktickRun(s: String, from: Int, n: Int): Int {
        var j = from
        while (j < s.length) {
            if (s[j] == '`') {
                var m = 0
                while (j + m < s.length && s[j + m] == '`') m++
                if (m == n) return j
                j += m
            } else j++
        }
        return -1
    }

    /** The index of the delimiter that closes the `k`-long run of [c] opened at [open], or -1. */
    private fun findClose(s: String, open: Int, c: Char, k: Int): Int {
        val start = open + k
        if (start >= s.length || s[start].isWhitespace()) return -1
        if (c == '_' && open > 0 && s[open - 1].isLetterOrDigit()) return -1
        var j = start + 1
        while (j <= s.length - k) {
            if (s[j] == '\\') { j += 2; continue }
            if (s[j] == '`') { // skip code spans
                var n = 0
                while (j + n < s.length && s[j + n] == '`') n++
                val close = findBacktickRun(s, j + n, n)
                j = if (close >= 0) close + n else j + n
                continue
            }
            var match = true
            for (x in 0 until k) if (s[j + x] != c) { match = false; break }
            if (match && !s[j - 1].isWhitespace()) {
                val before = s[j - 1]
                val after = s.getOrNull(j + k)
                // a single delimiter is not part of a longer run
                val ok = if (k == 1) before != c && after != c else true
                val flank = if (c == '_') after == null || !after.isLetterOrDigit() else true
                if (ok && flank) return j
            }
            j++
        }
        return -1
    }

    private fun parseLink(s: String, open: Int): Triple<String, String, Int>? {
        var depth = 0
        var j = open
        while (j < s.length) {
            when (s[j]) {
                '\\' -> j++
                '[' -> depth++
                ']' -> { depth--; if (depth == 0) break }
            }
            j++
        }
        if (j >= s.length || s[j] != ']' || j + 1 >= s.length || s[j + 1] != '(') return null
        val close = s.indexOf(')', j + 2)
        if (close < 0) return null
        val url = s.substring(j + 2, close).trim().substringBefore(' ').trim('<', '>')
        return Triple(s.substring(open + 1, j), url, close + 1)
    }

    private val ENTITY = Regex("&(amp|lt|gt|quot|#39);")
    private val ENTITIES = mapOf("&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&#39;" to "'")
    private val AUTOLINK = Regex("<((?:https?|mailto):[^\\s<>]+|[^\\s<>@]+@[^\\s<>@]+)>")
}
