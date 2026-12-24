package com.istvanmakary.homatic.ui.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.format.MarkdownAlign
import com.istvanmakary.homatic.core.format.MarkdownBlock
import com.istvanmakary.homatic.core.format.MarkdownSpan
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Palette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo

/**
 * Markdown the way HA's markdown card shows it (iOS `MarkdownText`): paragraphs (a single newline is a line break),
 * headings, lists, quotes, rules, pipe tables and the common inline HTML. Parsing is :core's [MarkdownBlock].
 */
@Composable
fun MarkdownText(source: String, modifier: Modifier = Modifier, font: TextStyle = Typo.header) {
    val palette = LocalPalette.current
    val blocks = remember(source) { MarkdownBlock.parse(source) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { b ->
            when (b) {
                is MarkdownBlock.Paragraph ->
                    Text(markdownText(MarkdownBlock.inline(b.lines), palette, palette.primary), style = font.copy(lineHeight = 20.sp), color = palette.primary, modifier = Modifier.fillMaxWidth())
                is MarkdownBlock.Heading -> {
                    val size = if (b.level <= 1) 20.sp else if (b.level == 2) 17.sp else 15.sp
                    Text(markdownText(MarkdownBlock.inline(listOf(b.text)), palette, palette.primary), style = TextStyle(fontSize = size, fontWeight = FontWeight.Bold),
                        color = palette.primary, modifier = Modifier.fillMaxWidth())
                }
                is MarkdownBlock.Quote ->
                    Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
                        Box(Modifier.fillMaxHeight().width(3.dp).background(palette.secondary.copy(alpha = 0.4f), CircleShape))
                        Text(markdownText(MarkdownBlock.inline(b.lines), palette, palette.secondary), style = font.copy(lineHeight = 20.sp), color = palette.secondary,
                            modifier = Modifier.padding(start = 7.dp))
                    }
                MarkdownBlock.Rule -> Box(Modifier.fillMaxWidth().height(0.5.dp).background(palette.separator))
                is MarkdownBlock.Table -> MarkdownTable(b, palette)
            }
        }
    }
}

/** Spans → styled text; `<small>` footnote size in the secondary colour, links underlined in the accent colour. */
fun markdownText(spans: List<MarkdownSpan>, palette: Palette, base: Color): AnnotatedString = buildAnnotatedString {
    for (s in spans) {
        var style = SpanStyle(color = if (s.small) palette.secondary else base)
        if (s.bold) style = style.copy(fontWeight = FontWeight.Bold)
        if (s.italic) style = style.copy(fontStyle = FontStyle.Italic)
        if (s.code) style = style.copy(fontFamily = FontFamily.Monospace)
        if (s.strike) style = style.copy(textDecoration = TextDecoration.LineThrough)
        if (s.small) style = style.copy(fontSize = 13.sp)
        val url = s.link
        if (url != null) {
            withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = Theme.accent, textDecoration = TextDecoration.Underline)))) {
                withStyle(style) { append(s.text) }
            }
        } else withStyle(style) { append(s.text) }
    }
}

/** A pipe table: columns as wide as their widest cell, a rule under the header, scrolls sideways when too wide. */
@Composable
private fun MarkdownTable(t: MarkdownBlock.Table, palette: Palette) {
    val style = TextStyle(fontSize = 15.sp, fontFeatureSettings = "tnum")
    val gap = 14.dp
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        t.header.indices.forEach { i ->
            val last = i == t.header.lastIndex
            val align = when (t.align.getOrNull(i)) {
                MarkdownAlign.TRAILING -> TextAlign.End
                MarkdownAlign.CENTER -> TextAlign.Center
                else -> TextAlign.Start
            }
            Column(Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max).padding(end = if (last) 0.dp else gap), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(markdownText(MarkdownBlock.inline(listOf(t.header[i])), palette, palette.secondary), style = style.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.secondary, textAlign = align, softWrap = false, modifier = Modifier.fillMaxWidth())
                Box(Modifier.fillMaxWidth().height(0.5.dp).drawBehind {
                    drawLine(palette.separator, Offset(0f, 0f), Offset(size.width + if (last) 0f else gap.toPx(), 0f), strokeWidth = 1f)
                })
                t.rows.forEach { row ->
                    Text(markdownText(MarkdownBlock.inline(listOf(row.getOrElse(i) { "" })), palette, palette.primary), style = style,
                        color = palette.primary, textAlign = align, softWrap = false, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}
