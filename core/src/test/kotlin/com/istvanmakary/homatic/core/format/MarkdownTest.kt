package com.istvanmakary.homatic.core.format

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MarkdownParseTest {
    /** A compact, comparable form of the blocks. */
    fun shape(blocks: List<MarkdownBlock>): List<String> = blocks.map {
        when (it) {
            is MarkdownBlock.Paragraph -> "p:" + it.lines.joinToString("|")
            is MarkdownBlock.Heading -> "h${it.level}:${it.text}"
            is MarkdownBlock.Quote -> "q:" + it.lines.joinToString("|")
            MarkdownBlock.Rule -> "hr"
            is MarkdownBlock.Table -> "t:" + it.header.joinToString(",") + "/" + it.rows.joinToString(";") { r -> r.joinToString(",") }
        }
    }

    @Test fun paragraphsHeadingsRules() {
        val md = "# Cím\nelső sor\nmásodik sor\n\n### Alcím\n---\nvége"
        assertEquals(listOf("h1:Cím", "p:első sor|második sor", "h3:Alcím", "hr", "p:vége"), shape(MarkdownBlock.parse(md)))
    }

    @Test fun listsAreBulletedAndIndented() {
        val md = "- egy\n* kettő\n  + belső"
        assertEquals(listOf("p:•  egy|•  kettő|    •  belső"), shape(MarkdownBlock.parse(md)))
    }

    @Test fun quotesEndAtOtherContent() {
        val md = "> idézet\n>második\nutána"
        assertEquals(listOf("q:idézet|második", "p:utána"), shape(MarkdownBlock.parse(md)))
    }

    @Test fun brAndNbsp() {
        assertEquals(listOf("p:a|b|c d"), shape(MarkdownBlock.parse("a<br>b<BR/>c&nbsp;d")))
    }

    @Test fun tables() {
        val md = "| Név | Érték | Közép |\n|:--|--:|:-:|\n| a | 1 | x |\n| b | 2 |\nutána"
        val blocks = MarkdownBlock.parse(md)
        assertEquals(listOf("t:Név,Érték,Közép/a,1,x;b,2", "p:utána"), shape(blocks))
        val table = blocks.first() as MarkdownBlock.Table
        assertEquals(listOf(MarkdownAlign.LEADING, MarkdownAlign.TRAILING, MarkdownAlign.CENTER), table.align)
    }

    @Test fun pipeLineWithoutSeparatorIsText() {
        assertEquals(listOf("p:| nem tábla ||sima"), shape(MarkdownBlock.parse("| nem tábla |\nsima")))
    }

    @Test fun inlineMarkupAndSmall() {
        val s = MarkdownBlock.inline(listOf("<b>Fontos</b> szöveg <small>apró</small>", "<span style=x>második</span>"))
        assertEquals("Fontos szöveg apró\nmásodik", MarkdownBlock.plainText(s))
        val bold = s.first { it.text == "Fontos" }
        assertTrue(bold.bold)
        val small = s.first { it.text == "apró" }
        assertTrue(small.small) // secondary colour, footnote size
        assertFalse(s.first { it.text.startsWith(" szöveg") }.small)
    }

    @Test fun smallSpansLines() {
        val s = MarkdownBlock.inline(listOf("<small>egy", "kettő</small> három"))
        val three = s.first { it.text.contains("három") }
        val two = s.first { it.text == "kettő" }
        assertTrue(two.small)
        assertFalse(three.small)
    }

    /** Expectations recorded from `AttributedString(markdown:)` (inline-only, whitespace preserved) on iOS. */
    @Test fun inlineFormatting() {
        fun runs(line: String) = MarkdownBlock.inline(listOf(line)).map {
            it.text to (listOfNotNull("b".takeIf { _ -> it.bold }, "i".takeIf { _ -> it.italic }, "c".takeIf { _ -> it.code },
                "s".takeIf { _ -> it.strike }).joinToString("") + (it.link?.let { l -> " L=$l" } ?: ""))
        }
        assertEquals(listOf("a " to "", "b" to "b", " c " to "", "d" to "i", " " to "", "e" to "c"), runs("a **b** c *d* `e`"))
        assertEquals(listOf("x" to "bi"), runs("***x***"))
        assertEquals(listOf("a" to "", "link" to " L=https://x.y", "." to ""), runs("a[link](https://x.y)."))
        assertEquals(listOf("1 * 2 * 3" to ""), runs("1 * 2 * 3")) // spaces: no emphasis
        assertEquals(listOf("snake_case_name" to ""), runs("snake_case_name"))
        assertEquals(listOf("*lit*" to ""), runs("\\*lit\\*"))
        assertEquals(listOf("x" to "s"), runs("~~x~~"))
        assertEquals(listOf("x " to "", "y" to "s", " z" to ""), runs("x ~y~ z"))
        assertEquals(listOf("A & B" to ""), runs("A &amp; B"))
        assertEquals(listOf("it" to "i", " and " to "", "bo" to "b"), runs("_it_ and __bo__"))
        assertEquals(listOf("a " to "b", "b" to "bi", " c" to "b"), runs("**a *b* c**"))
        assertEquals(listOf("a " to "i", "b" to "bi", " c" to "i"), runs("*a **b** c*"))
        assertEquals(listOf("a " to "", "alt" to "", " b" to ""), runs("a ![alt](http://i.png) b"))
        assertEquals(listOf("https://x.y" to " L=https://x.y"), runs("<https://x.y>"))
        assertEquals(listOf("** x**" to ""), runs("** x**"))
        assertEquals(listOf("foo" to "", "bar" to "i", "baz" to ""), runs("foo*bar*baz"))
        assertEquals(listOf("a_b_ c" to ""), runs("a_b_ c"))
        assertEquals(listOf("a`b" to "c"), runs("`` a`b ``"))
        assertEquals(listOf("a [b] c" to " L=u"), runs("[a [b] c](u \"t\")"))
        assertEquals(listOf("unclosed **bold" to ""), runs("unclosed **bold"))
    }
}
