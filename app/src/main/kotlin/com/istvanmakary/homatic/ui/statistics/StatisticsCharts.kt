package com.istvanmakary.homatic.ui.statistics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.charts.CalUnit
import com.istvanmakary.homatic.core.charts.ChartCalendar
import com.istvanmakary.homatic.core.charts.MeasPoint
import com.istvanmakary.homatic.core.charts.StatisticsScreen as StatsLogic
import com.istvanmakary.homatic.core.charts.StatsRange
import com.istvanmakary.homatic.core.charts.TimedValue
import com.istvanmakary.homatic.core.charts.plusSec
import com.istvanmakary.homatic.core.charts.secondsBetween
import com.istvanmakary.homatic.ui.charts.ChartAxes
import com.istvanmakary.homatic.ui.charts.ChartFrame
import com.istvanmakary.homatic.ui.charts.ChartText
import com.istvanmakary.homatic.ui.charts.ChartZoomState
import com.istvanmakary.homatic.ui.charts.SelectionBubble
import com.istvanmakary.homatic.ui.charts.XTick
import com.istvanmakary.homatic.ui.charts.bandMark
import com.istvanmakary.homatic.ui.charts.barColumn
import com.istvanmakary.homatic.ui.charts.barMark
import com.istvanmakary.homatic.ui.charts.lineMark
import com.istvanmakary.homatic.ui.charts.px
import com.istvanmakary.homatic.ui.theme.LocalPalette
import java.time.Instant

/** One bar series of a counter / per-day chart: its id (for the colour and name), colour and the buckets. */
internal class BarSeries(val id: String, val color: Color, val bars: List<TimedValue>)

/**
 * x axis labels for bars per hour / day / month (iOS `bucketAxis`): every `count` buckets one label, centred under the
 * bucket when it is every one. Stays on the bucket grid of the (zoomed) window.
 */
internal fun bucketTicks(unit: CalUnit, range: StatsRange, cal: ChartCalendar = ChartCalendar()): (Instant, Instant) -> List<XTick> = { a, b ->
    val axis = StatsLogic.bucketAxis(unit, range)
    var t = cal.start(unit, a)
    if (t < a) t = cal.add(unit, 1, t)
    val out = ArrayList<XTick>()
    while (t <= b) {
        val next = cal.add(unit, 1, t)
        val mid = t.plusSec(secondsBetween(t, next) / 2)
        out += XTick(t, ChartText.time(axis.format, t, cal), line = true, labelAt = if (axis.centered) mid else null)
        t = cal.add(unit, axis.count, t)
    }
    out
}

/** Measurement lines (mean) with a min-max band for a single series (long-term statistics). */
@Composable
internal fun MeasurementChart(
    series: List<Triple<String, Color, List<MeasPoint>>>,
    start: Instant,
    end: Instant,
    zoom: ChartZoomState,
    selection: Instant?,
    onSelect: (Instant?) -> Unit,
    spanSeconds: Double,
    valueText: (String, Double) -> String,
    shortName: (String) -> String,
    height: Dp = 220.dp,
) {
    val palette = LocalPalette.current
    val band = series.size == 1
    val values = series.flatMap { (_, _, pts) -> pts.flatMap { p -> listOfNotNull(p.mean, if (band) p.min else null, if (band) p.max else null) } }
    val scale = remember(series) { ChartAxes.scale(values, includeZero = false, count = 3) }
    ChartFrame(
        start, end, scale.domain, scale.ticks.values, ChartAxes.labels(scale.ticks.decimals), height = height, zoom = zoom,
        selection = selection, onSelect = onSelect, ruleColor = palette.secondary,
        bubble = { d ->
            SelectionBubble(d, spanSeconds, series.mapNotNull { (id, c, pts) ->
                StatsLogic.nearest(pts, d)?.let { c to "${shortName(id)}${valueText(id, it.mean)}" }
            })
        },
    ) { plot ->
        for ((_, color, pts) in series) {
            if (band && pts.all { it.min != null && it.max != null }) {
                bandMark(plot, pts.map { TimedValue(it.date, it.min!!) }, pts.map { TimedValue(it.date, it.max!!) }, color.copy(alpha = 0.18f))
            }
            lineMark(plot, pts.map { TimedValue(it.date, it.mean) }, color, px(1.7f))
        }
    }
}

/** Counter bars (grouped per bucket by series) with the bucket axis (the time axis once zoomed). */
@Composable
internal fun BarsChart(
    series: List<BarSeries>,
    unit: CalUnit,
    range: StatsRange,
    start: Instant,
    end: Instant,
    zoom: ChartZoomState,
    selection: Instant?,
    onSelect: (Instant?) -> Unit,
    valueText: (String, Double) -> String,
    shortName: (String) -> String,
    height: Dp,
    dayOnly: Boolean = false,
    yLabel: ((Double) -> String)? = null,
) {
    val palette = LocalPalette.current
    val cal = remember { ChartCalendar() }
    val scale = remember(series) { ChartAxes.scale(series.flatMap { s -> s.bars.map { it.value } } + 0.0, includeZero = true, count = if (yLabel != null) 2 else 4) }
    val zoomed = zoom.zoom.isZoomed
    ChartFrame(
        start, end, scale.domain, scale.ticks.values, yLabel ?: ChartAxes.labels(scale.ticks.decimals), height = height, zoom = zoom,
        xTicks = if (zoomed) null else bucketTicks(unit, range, cal), selection = selection, onSelect = onSelect, ruleColor = palette.secondary,
        bubble = { d ->
            SelectionBubble(d, range.seconds, series.mapNotNull { s ->
                StatsLogic.bucket(s.bars, d, unit, cal)?.let { s.color to "${if (series.size > 1) shortName(s.id) else ""}${valueText(s.id, it)}" }
            }, dayOnly = dayOnly)
        },
    ) { plot ->
        for ((slot, s) in series.withIndex()) for (b in s.bars) {
            val bucket = cal.start(unit, b.time)
            val (x0, x1) = barColumn(plot, bucket, cal.add(unit, 1, bucket), 0.8f, slot, series.size)
            barMark(plot, x0, x1, 0.0, b.value, s.color, px(2.5f), topOnly = true)
        }
    }
}
