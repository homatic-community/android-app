package com.istvanmakary.homatic.plugins.render

import java.text.BreakIterator
import java.util.Locale

/**
 * Untrusted text from a plugin or a manifest: bidi overrides and control characters out (newlines and tabs stay
 * in body text), cut to `max` characters. Rendered verbatim, never as markdown.
 */
object PluginText {
    fun sanitize(s: String, max: Int, keepNewlines: Boolean = true): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            when (cp) {
                0x0A, 0x09 -> out.append(if (keepNewlines) cp.toChar() else ' ')
                in 0x00..0x1F, in 0x7F..0x9F, 0x200E, 0x200F, in 0x202A..0x202E, in 0x2066..0x2069, 0x061C -> {}
                else -> out.appendCodePoint(cp)
            }
        }
        return prefix(out.toString(), max)
    }

    /** Swift's `String.count` (extended grapheme clusters). */
    fun count(s: String): Int {
        if (s.length <= 1) return s.length
        if (s.all { it.code < 0x300 && it != '\r' }) return s.length
        val it = BreakIterator.getCharacterInstance(Locale.ROOT)
        it.setText(s)
        var n = 0
        while (it.next() != BreakIterator.DONE) n++
        return n
    }

    /** At most `max` characters (grapheme clusters), never splitting one. */
    fun prefix(s: String, max: Int): String {
        if (s.length <= max) return s
        val it = BreakIterator.getCharacterInstance(Locale.ROOT)
        it.setText(s)
        var n = 0
        var end = 0
        while (n < max) {
            val next = it.next()
            if (next == BreakIterator.DONE) return s
            end = next
            n++
        }
        return s.substring(0, end)
    }
}
