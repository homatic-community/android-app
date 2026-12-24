package com.istvanmakary.homatic.ui.charts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.core.charts.ApexSpec
import com.istvanmakary.homatic.core.charts.AxisScale
import com.istvanmakary.homatic.core.charts.ChartColors
import com.istvanmakary.homatic.core.charts.ChartTime
import com.istvanmakary.homatic.core.charts.ClimateSeries
import com.istvanmakary.homatic.core.charts.EntityRef
import com.istvanmakary.homatic.core.charts.HistoryChart as HistoryMath
import com.istvanmakary.homatic.core.charts.HistoryRow
import com.istvanmakary.homatic.core.charts.StateStyle
import com.istvanmakary.homatic.core.charts.TimeFormat
import com.istvanmakary.homatic.core.charts.TimedValue
import com.istvanmakary.homatic.core.charts.TimelineChart as TimelineMath
import com.istvanmakary.homatic.core.charts.TimelineSpan
import com.istvanmakary.homatic.core.charts.plusSec
import com.istvanmakary.homatic.core.charts.secondsBetween
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import kotlinx.coroutines.CancellationException
import java.time.Instant

/** The timeline's state text / activity / colours from :core `Format` (the full set, not [StateStyle.Basic]). */
object FormatStateStyle : StateStyle {
    override fun stateText(e: Entity, state: String): String = Format.stateText(e, state)
    override fun isActive(snapshot: Entity): Boolean = Format.isActive(snapshot)
    override fun domainColor(snapshot: Entity): Int? = Format.domainColor(snapshot)?.argb
    override fun isAlwaysActive(domain: String): Boolean = domain in Format.alwaysActiveDomains
}

/** Value axes: a nice scale over the data plus a label function that prints exactly the ticks' decimals. */
object ChartAxes {
    /** `includeZero` adds 0 to the range (bars); `count` is the desired number of tick intervals. */
    fun scale(values: List<Double>, includeZero: Boolean, count: Int = 3): AxisScale {
        var lo = values.minOrNull() ?: 0.0
        var hi = values.maxOrNull() ?: 1.0
        if (includeZero) { lo = minOf(lo, 0.0); hi = maxOf(hi, 0.0) }
        if (lo == hi) { lo -= 1; hi += 1 }
        return ApexSpec.niceAxis(lo..hi, count, null, false, false)
    }

    fun labels(decimals: Int): (Double) -> String = { if (it == 0.0) "0" else ApexSpec.fractionText(it, decimals) }
}

/** One named line of a chart. */
class LineSeries(val name: String, val color: Color, val points: List<TimedValue>)

/** Lines over time with a trailing value axis and (several series) a legend (history-graph, statistics-graph). */
@Composable
fun LineChartView(
    series: List<LineSeries>,
    start: Instant,
    end: Instant,
    modifier: Modifier = Modifier,
    height: Dp = 170.dp,
    legend: Boolean = series.size > 1,
    zoom: ChartZoomState? = null,
    lineWidth: Dp = 1.6.dp,
    mode: Interpolation = Interpolation.MONOTONE,
) {
    val scale = remember(series) { ChartAxes.scale(series.flatMap { s -> s.points.map { it.value } }, includeZero = false, count = 3) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ChartFrame(
            start, end, scale.domain, scale.ticks.values, ChartAxes.labels(scale.ticks.decimals), height = height, zoom = zoom,
        ) { plot ->
            for (s in series) lineMark(plot, s.points, s.color, lineWidth.toPx(), mode)
        }
        if (legend) ChartLegend(series.map { LegendItem(it.name, it.color) })
    }
}

/**
 * Two children side by side: a label column at its natural width but at most `fraction` of the row, then the rest
 * (iOS `LabelColumnLayout`). Plain custom layout, so it works under intrinsic measurement too.
 */
@Composable
fun LabelColumnLayout(labels: @Composable () -> Unit, content: @Composable () -> Unit, modifier: Modifier = Modifier, fraction: Float = 0.35f, spacing: Dp = 8.dp) {
    androidx.compose.ui.layout.Layout({ Box { labels() }; Box { content() } }, modifier) { ms, c ->
        val gap = spacing.roundToPx()
        val total = c.maxWidth
        val l = ms[0].measure(androidx.compose.ui.unit.Constraints(0, (total * fraction).toInt(), 0, c.maxHeight))
        val r = ms[1].measure(androidx.compose.ui.unit.Constraints(0, maxOf(0, total - l.width - gap), 0, c.maxHeight))
        layout(total, maxOf(l.height, r.height)) { l.place(0, 0); r.place(l.width + gap, 0) }
    }
}

/** One timeline row: entity id (rows are keyed by it, names may repeat) and its label. */
data class TimelineRow(val id: String, val label: String)

/**
 * State timeline: one row of coloured spans per entity. Names sit in their own column (not the axis), so long names
 * truncate instead of sliding onto the bars. With `onSelect` a tap / drag lists the states at that time below.
 */
@Composable
fun TimelineChartView(
    rows: List<TimelineRow>,
    spans: List<TimelineSpan>,
    start: Instant,
    end: Instant,
    modifier: Modifier = Modifier,
    selection: Instant? = null,
    onSelect: ((Instant?) -> Unit)? = null,
    zoom: ChartZoomState? = null,
) {
    val palette = LocalPalette.current
    val rowH = TimelineMath.ROW_HEIGHT.dp
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val chart = @Composable { m: Modifier ->
            ChartFrame(
                start, end, 0.0..1.0, emptyList(), { "" }, modifier = m, plotHeight = rowH * rows.size, zoom = zoom,
                selection = selection, onSelect = onSelect, ruleColor = palette.secondary,
            ) { plot ->
                val barH = px(18f)
                val r = CornerRadius(px(3f))
                val rowPx = px(TimelineMath.ROW_HEIGHT.toFloat())
                for (s in spans) {
                    val i = rows.indexOfFirst { it.id == s.row }
                    if (i < 0) continue
                    val x0 = plot.x(s.start)
                    val x1 = plot.x(s.end)
                    if (x1 < plot.left || x0 > plot.right) continue
                    val y = plot.top + i * rowPx + (rowPx - barH) / 2f
                    drawRoundRect(Color(s.color), Offset(x0, y), Size(maxOf(x1 - x0, 1f), barH), r)
                }
            }
        }
        if (rows.size == 1) chart(Modifier) else LabelColumnLayout(
            labels = {
                Column {
                    for (row in rows) Box(Modifier.height(rowH), contentAlignment = Alignment.CenterStart) {
                        Text(row.label, style = Typo.caption, color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            },
            content = { chart(Modifier) },
        )
        if (selection != null && selection >= start && selection <= end) TimelineDetail(rows, spans, selection, start, end)
    }
}

/** "14:20", then "Lámpa: On  1h 20m (13:05–14:25)" per row. */
@Composable
private fun TimelineDetail(rows: List<TimelineRow>, spans: List<TimelineSpan>, at: Instant, start: Instant, end: Instant) {
    val palette = LocalPalette.current
    val fmt = if (secondsBetween(start, end) > 36 * 3600) TimeFormat.MONTH_DAY_HOUR_MINUTE else TimeFormat.HOUR_MINUTE
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(ChartText.time(fmt, at), style = ChartText.bubbleDate, color = palette.secondary)
        for (row in rows) {
            val s = TimelineMath.spanAt(spans, row.id, at) ?: continue
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Spacer(Modifier.size(10.dp).background(Color(s.color), RoundedCornerShape(2.dp)))
                Text(if (rows.size > 1) "${row.label}: ${s.state}" else s.state, style = Typo.caption, color = palette.primary, maxLines = 1)
                Text(
                    "${ChartTime.durationText(secondsBetween(s.start, s.end))} (${ChartText.time(fmt, s.start)}–${ChartText.time(fmt, s.end)})",
                    style = ChartText.bubbleLine, color = palette.secondary, maxLines = 1,
                )
            }
        }
    }
}

/** The loaded history of a [HistoryChart]. */
private class HistoryData(val rows: Map<String, List<HistoryRow>>, val start: Instant, val end: Instant)

/**
 * Frameless history chart: numeric entities become lines, the others timeline bars (history-graph, apexcharts
 * fallback; also the more-info sheet). Smoothing is computed once per load, not on every draw.
 */
@Composable
fun HistoryChart(entities: List<EntityRef>, hours: Double, modifier: Modifier = Modifier) {
    val store = LocalStore.current
    val epoch by store.epoch.collectAsState()
    var data by remember(entities, hours) { mutableStateOf<HistoryData?>(null) }
    var loaded by remember(entities, hours) { mutableStateOf(entities.isEmpty()) }
    LaunchedEffect(epoch, entities, hours) {
        if (entities.isEmpty()) { loaded = true; return@LaunchedEffect }
        try {
            val end = Clock.now()
            val start = end.plusSec(-hours * 3600)
            data = HistoryData(store.history(entities.map { it.id }, hours), start, end)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { /* keep what we have */ }
        loaded = true
    }
    fun label(id: String) = entities.firstOrNull { it.id == id }?.name ?: store.entity(id).value.name
    val d = data
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!loaded) ChartLoading(120.dp)
        else if (d != null) {
            val ids = entities.map { it.id }
            val numeric = HistoryMath.numericIDs(ids, d.rows)
            val timeline = HistoryMath.timelineIDs(ids, d.rows)
            if (numeric.isNotEmpty()) {
                val series = remember(d, numeric) {
                    numeric.map { id ->
                        val pts = HistoryMath.smooth(HistoryMath.numericPoints(d.rows[id].orEmpty()), d.start, d.end)
                        id to pts
                    }
                }
                LineChartView(
                    series.mapIndexed { i, (id, pts) -> LineSeries(label(id), chartColor(i), pts) },
                    d.start, d.end, legend = numeric.size > 1,
                )
            }
            if (timeline.isNotEmpty()) {
                val spans = remember(d, timeline) {
                    timeline.flatMap { id -> TimelineMath.spans(store.entity(id).value, d.rows[id].orEmpty(), d.start, d.end, FormatStateStyle) }
                }
                TimelineChartView(timeline.map { TimelineRow(it, label(it)) }, spans, d.start, d.end)
            }
        }
    }
}

/** A thermostat's measured (blue), target (dashed, stepped) and heating spans (shaded), with optional drag-to-inspect. */
@Composable
fun ClimateChart(
    series: ClimateSeries,
    start: Instant,
    end: Instant,
    modifier: Modifier = Modifier,
    unit: String = "°C",
    selection: Instant? = null,
    onSelect: ((Instant?) -> Unit)? = null,
    zoom: ChartZoomState? = null,
) {
    val palette = LocalPalette.current
    val values = series.measured.map { it.value } + series.target.map { it.value }
    val scale = remember(series) { ChartAxes.scale(values, includeZero = false, count = 3) }
    val blue = Color(ChartColors.BLUE)
    val accent = Color(series.accent)
    val dash = remember { floatArrayOf(4f, 3f) }
    ChartFrame(
        start, end, scale.domain, scale.ticks.values, ChartAxes.labels(scale.ticks.decimals), modifier = modifier, height = 190.dp, zoom = zoom,
        selection = selection, onSelect = onSelect, ruleColor = palette.secondary,
        bubble = { d ->
            val v = series.valuesAt(d)
            SelectionBubble(
                d, secondsBetween(start, end),
                listOfNotNull(
                    v.measured?.let { blue to tr("Measured: %@ %@", Format.numberText(it, it.toString()), unit) },
                    v.target?.let { accent to tr("Target: %@ %@", Format.numberText(it, it.toString()), unit) },
                    if (v.active) Color(series.activeColor()) to series.activeWord else null,
                ),
            )
        },
    ) { plot ->
        for (a in series.active) timeSpanMark(plot, a.start, a.end, Color(series.activeColor(a.cooling)).copy(alpha = 0.18f))
        for (segment in series.target.groupBy { it.segment }.values) {
            lineMark(plot, segment.map { TimedValue(it.time, it.value) }, accent, px(1.4f), Interpolation.STEP_END, dash.map { px(it) }.toFloatArray())
        }
        lineMark(plot, series.measured, blue, px(1.8f), Interpolation.MONOTONE)
    }
}

/** "— Measured  - - Target  ▮ Heating 5h 20m" under a climate chart. */
@Composable
fun ClimateLegend(series: ClimateSeries, start: Instant, end: Instant, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val on = series.activeSeconds(start, end)
    val activeColor = Color(series.activeColor())
    androidx.compose.foundation.layout.FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LegendLine(tr("Measured"), Color(ChartColors.BLUE), dashed = false)
        LegendLine(tr("Target"), Color(series.accent), dashed = true)
        if (series.active.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(12.dp, 10.dp).background(activeColor.copy(alpha = 0.35f), RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(5.dp))
            Text(series.legendText(ChartTime.durationText(on)), style = Typo.caption, color = palette.secondary)
        }
    }
}

@Composable
private fun LegendLine(text: String, color: Color, dashed: Boolean) {
    val palette = LocalPalette.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.Canvas(Modifier.size(16.dp, 2.dp)) {
            drawLine(
                color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 2.dp.toPx(),
                pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null,
            )
        }
        Spacer(Modifier.width(5.dp))
        Text(text, style = Typo.caption, color = palette.secondary)
    }
}

/** Thermostat history (the more-info sheet): the last `hours` of measured / target / heating. */
@Composable
fun ClimateHistoryChart(entityID: String, hours: Double, modifier: Modifier = Modifier, humidity: Boolean = false) {
    val store = LocalStore.current
    val epoch by store.epoch.collectAsState()
    var series by remember(entityID, hours) { mutableStateOf(ClimateSeries()) }
    var window by remember(entityID, hours) { mutableStateOf(Clock.now() to Clock.now()) }
    var loaded by remember(entityID, hours) { mutableStateOf(false) }
    LaunchedEffect(epoch, entityID, hours) {
        val end = Clock.now()
        val start = end.plusSec(-hours * 3600)
        try {
            val rows = store.historyWithAttributes(entityID, start, end)
            series = ClimateSeries.parse(rows, start, end, humidity)
            window = start to end
        } catch (e: CancellationException) { throw e } catch (e: Exception) { /* keep what we have */ }
        loaded = true
    }
    var selection by remember { mutableStateOf<Instant?>(null) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            !loaded -> ChartLoading(170.dp)
            series.isEmpty -> Text(tr("No data"), Modifier.fillMaxWidth().heightIn(min = 60.dp), style = Typo.rowName, color = LocalPalette.current.secondary)
            else -> {
                ClimateChart(series, window.first, window.second, unit = if (humidity) "%" else "°C", selection = selection, onSelect = { selection = it })
                ClimateLegend(series, window.first, window.second)
            }
        }
    }
}
