package com.istvanmakary.homatic.ui.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.charts.ApexAxis
import com.istvanmakary.homatic.core.charts.ApexMark
import com.istvanmakary.homatic.core.charts.ApexSpec
import com.istvanmakary.homatic.core.charts.CalUnit
import com.istvanmakary.homatic.core.charts.ChartCalendar
import com.istvanmakary.homatic.core.charts.EntityRef
import com.istvanmakary.homatic.core.charts.TimedValue
import com.istvanmakary.homatic.core.charts.plusSec
import com.istvanmakary.homatic.core.charts.secondsBetween
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.charts.ChartFrame
import com.istvanmakary.homatic.ui.charts.ChartLegend
import com.istvanmakary.homatic.ui.charts.ChartLoading
import com.istvanmakary.homatic.ui.charts.ChartText
import com.istvanmakary.homatic.ui.charts.ChartAxes
import com.istvanmakary.homatic.ui.charts.Interpolation
import com.istvanmakary.homatic.ui.charts.LegendItem
import com.istvanmakary.homatic.ui.charts.OpensStatistics
import com.istvanmakary.homatic.ui.charts.Plot
import com.istvanmakary.homatic.ui.charts.SelectionBubble
import com.istvanmakary.homatic.ui.charts.XTick
import com.istvanmakary.homatic.ui.charts.areaMark
import com.istvanmakary.homatic.ui.charts.barColumn
import com.istvanmakary.homatic.ui.charts.barMark
import com.istvanmakary.homatic.ui.charts.chartColor
import com.istvanmakary.homatic.ui.charts.clickableNoRipple
import com.istvanmakary.homatic.ui.charts.lineMark
import com.istvanmakary.homatic.ui.charts.pointMarks
import com.istvanmakary.homatic.ui.charts.px
import com.istvanmakary.homatic.ui.charts.stackedBars
import com.istvanmakary.homatic.ui.charts.BarEntry
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import kotlinx.coroutines.CancellationException
import java.time.Instant

/**
 * apexcharts-card with long-term statistics: one panel per y axis (a shared time axis instead of a second scale),
 * columns grouped side by side (or stacked), lines with points, a tappable legend / header states. Tapping a bucket
 * shows a bubble with every series' value in it; the statistics screen opens from the title.
 */
@Composable
fun ApexChartsCard(config: JSON) {
    val store = LocalStore.current
    val epoch by store.epoch.collectAsState()
    val spec = remember(config) { ApexSpec(config) }
    var data by remember(config) { mutableStateOf<Map<Int, List<TimedValue>>>(emptyMap()) }
    var loaded by remember(config) { mutableStateOf(false) }
    var hidden by remember(config) { mutableStateOf<Set<Int>>(emptySet()) }
    var selected by remember(config) { mutableStateOf<Instant?>(null) }
    LaunchedEffect(epoch, config) {
        try { data = ApexSpec.load(store, spec) } catch (e: CancellationException) { throw e } catch (e: Exception) { /* keep */ }
        loaded = true
    }
    val palette = LocalPalette.current
    val nameOf = { id: String -> store.entity(id).value.name }
    val unitOf = { id: String -> store.entity(id).value.unit }
    val toggle = { i: Int -> hidden = if (i in hidden) hidden - i else hidden + i }
    val dark = palette.dark
    val color = { i: Int -> spec.series[i].color?.let { Color(it) } ?: com.istvanmakary.homatic.ui.charts.ChartPalette.color(i, dark) }

    Card {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            spec.title?.let { t ->
                // the chart itself answers taps with the value bubble; the statistics screen opens from the title
                val (ws, we) = spec.window()
                OpensStatistics(t, spec.series.map { EntityRef(it.entity, it.name) }, secondsBetween(ws, we) / 3600, config, Modifier.fillMaxWidth()) {
                    Text(t, Modifier.fillMaxWidth(), style = Typo.cardTitle, color = palette.primary)
                }
            }
            if (spec.showStates && loaded) {
                HeaderStates(spec.headerStates(data, nameOf, unitOf), hidden, toggle, color, Modifier.padding(bottom = 10.dp))
            } else {
                ChartLegend(
                    spec.legendSeries().map { LegendItem(spec.series[it].name ?: nameOf(spec.series[it].entity), color(it), line = spec.series[it].kind == "line", hidden = it in hidden) },
                    onToggle = { toggle(spec.legendSeries()[it]) },
                )
            }
            if (!loaded) ChartLoading(140.dp) else {
                spec.panels().forEachIndexed { n, p ->
                    ApexPanel(spec, p.axis, p.series, n == 0, data, hidden, selected, { selected = it }, nameOf, unitOf, color)
                }
            }
        }
    }
}

/** Each series' last value, big and in its colour, its name under it; tap toggles the series like the legend does. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeaderStates(states: List<com.istvanmakary.homatic.core.charts.ApexHeaderState>, hidden: Set<Int>, toggle: (Int) -> Unit, color: (Int) -> Color, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (s in states) {
            Column(
                Modifier.alpha(if (s.series in hidden) 0.35f else 1f).clickableNoRipple { toggle(s.series) },
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(s.value, style = Typo.bigValue, color = color(s.series), maxLines = 1)
                    s.unit?.let { Text(it, Modifier.padding(bottom = 3.dp), style = Typo.caption, color = palette.secondary, maxLines = 1) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(color(s.series), CircleShape))
                    Spacer(Modifier.width(4.dp))
                    Text(s.name, style = Typo.caption, color = palette.secondary, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun ApexPanel(
    spec: ApexSpec, axis: ApexAxis?, series: List<Int>, first: Boolean, data: Map<Int, List<TimedValue>>, hidden: Set<Int>,
    selected: Instant?, select: (Instant?) -> Unit, nameOf: (String) -> String, unitOf: (String) -> String?, color: (Int) -> Color,
) {
    val palette = LocalPalette.current
    val cal = remember { ChartCalendar() }
    val measurer = rememberTextMeasurer()
    val (start, end) = spec.window()
    val shown = series.filter { it !in hidden }
    val log = axis?.log == true
    val marks = spec.marks(shown, data, log, nameOf)
    val unit = spec.barUnit(series)
    val scale = spec.scale(axis, marks, first)
    val x = ApexSpec.xDomain(start, end, unit, cal)
    val units = series.map { spec.series[it].unit ?: unitOf(spec.series[it].entity) ?: "" }.toSet()
    val unitLabel = if (units.size == 1) units.first().ifEmpty { null } else null
    val base = if (log) scale.domain.start else 0.0
    val sel = selected?.takeIf { it >= x.start && it < x.endInclusive }
    val selCentre = sel?.let { b -> cal.interval(unit, b).let { i -> i.start.plusSec(i.duration / 2) } }
    val labelStyle = TextStyle(fontSize = 8.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
    Column(Modifier.padding(top = if (first) 0.dp else 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        unitLabel?.let { Text(it, style = ChartText.bubbleDate, color = palette.tertiary) }
        ChartFrame(
            x.start, x.endInclusive, scale.domain, scale.ticks.values, ChartAxes.labels(scale.ticks.decimals),
            height = if (first) 180.dp else 110.dp, yLeading = true, logY = log,
            xTicks = { _, _ -> bucketTicks(x.start, x.endInclusive, unit, cal) },
            selection = selCentre, onTap = { t -> val b = ApexSpec.floor(t, unit, cal); select(if (selected == b) null else b) },
            ruleColor = palette.secondary.copy(alpha = 0.5f),
            bubble = { _ ->
                if (sel != null) SelectionBubble(
                    sel, 0.0, spec.bubbleLines(shown, data, sel, unit, nameOf, unitOf, cal).map { (c, t) -> Color(c) to t },
                    format = ApexSpec.xFormat(unit),
                )
            },
        ) { plot ->
            drawApexMarks(plot, spec, series.filter { it !in hidden }, data, marks, unit, cal, base, log, color, measurer, labelStyle, palette.secondary)
        }
    }
}

/** A grid line at every bucket boundary and the bucket's label centred in it. */
private fun bucketTicks(start: Instant, end: Instant, unit: CalUnit, cal: ChartCalendar): List<XTick> {
    val out = ArrayList<XTick>()
    var t = start
    var guard = 0
    while (t < end && guard++ < 400) {
        val next = cal.add(unit, 1, t)
        out += XTick(t, null)
        val mid = t.plusSec(secondsBetween(t, next) / 2)
        out += XTick(mid, ChartText.time(ApexSpec.xFormat(unit), t, cal), line = false, labelAt = mid)
        t = next
    }
    out += XTick(end, null)
    return out
}

private fun DrawScope.drawApexMarks(
    plot: Plot, spec: ApexSpec, shown: List<Int>, data: Map<Int, List<TimedValue>>, marks: List<ApexMark>, unit: CalUnit, cal: ChartCalendar,
    base: Double, log: Boolean, color: (Int) -> Color, measurer: TextMeasurer, labelStyle: TextStyle, labelColor: Color,
) {
    val columns = shown.filter { spec.series[it].kind == "column" }
    val others = shown.filter { spec.series[it].kind != "column" }
    // columns: stacked by bucket, or side by side
    if (columns.isNotEmpty()) {
        val colMarks = marks.filter { it.kind == "column" }
        if (spec.stacked) {
            val bars = colMarks.map { BarEntry(ApexSpec.floor(it.time, unit, cal), it.series, it.value) }
            stackedBars(plot, bars, List(spec.series.size) { color(it) }, unit, cal, ratio = 0.7f)
        } else {
            for (m in colMarks) {
                val bucket = ApexSpec.floor(m.time, unit, cal)
                val slots = columns.size
                val slot = columns.indexOf(m.series)
                val (gx0, gx1) = barColumn(plot, bucket, cal.add(unit, 1, bucket), 0.85f)
                val sw = (gx1 - gx0) / slots
                val pad = sw * 0.15f
                val x0 = gx0 + sw * slot + pad
                val x1 = gx0 + sw * (slot + 1) - pad
                barMark(plot, x0, x1, base, m.value, color(m.series), px(3f), topOnly = true)
                m.label?.let { drawBarLabel(plot, m, x0, x1, it, measurer, labelStyle, labelColor, base, log) }
            }
        }
    }
    for (i in others) {
        val s = spec.series[i]
        val pts = marks.filter { it.series == i }.map { TimedValue(it.time, it.value) }
        when (s.kind) {
            "area" -> areaMark(plot, pts, base.coerceAtLeast(minOf(plot.y0, plot.y1)), SolidColor(color(i).copy(alpha = 0.35f)), Interpolation.LINEAR)
            else -> {
                // line + points sit in the middle of their bucket
                val centred = pts.map { p ->
                    val b = cal.interval(unit, p.time)
                    TimedValue(b.start.plusSec(b.duration / 2), p.value)
                }
                lineMark(plot, centred, color(i), px(2f), Interpolation.LINEAR)
                pointMarks(plot, centred, color(i), px(2.6f))
            }
        }
    }
}

/** A column's value: inside the bar (rotated, white) when the bar is tall enough, else above it. */
private fun DrawScope.drawBarLabel(
    plot: Plot, m: ApexMark, x0: Float, x1: Float, label: String, measurer: TextMeasurer, style: TextStyle, color: Color,
    base: Double, log: Boolean,
) {
    val frac = ApexSpec.fraction(m.value, plot.y0..plot.y1, log)
    val inside = ApexSpec.labelInside(label, frac)
    val top = plot.y(m.value)
    val layout = measurer.measure(label, style)
    val cx = (x0 + x1) / 2f
    if (inside) {
        val c = Offset(cx, top + px(2f) + layout.size.width / 2f)
        rotate(-90f, c) { drawText(layout, color = Color.White, topLeft = Offset(c.x - layout.size.width / 2f, c.y - layout.size.height / 2f)) }
    } else {
        drawText(layout, color = color, topLeft = Offset(cx - layout.size.width / 2f, top - px(2f) - layout.size.height))
    }
}
