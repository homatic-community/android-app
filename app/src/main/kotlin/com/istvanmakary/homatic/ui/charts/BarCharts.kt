package com.istvanmakary.homatic.ui.charts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.charts.CalUnit
import com.istvanmakary.homatic.core.charts.ChartCalendar
import java.time.Instant

/** One bar segment: the bucket it belongs to (start of its hour / day / month), its series index and value. */
data class BarEntry(val bucket: Instant, val series: Int, val value: Double)

/**
 * Stacks the `bars` of every bucket: positive values upward from zero, negative ones downward, in series order
 * (Swift Charts' default `BarMark` stacking). `ratio` is the bar width as a fraction of the bucket.
 */
fun DrawScope.stackedBars(
    plot: Plot, bars: List<BarEntry>, colors: List<Color>, unit: CalUnit, cal: ChartCalendar,
    ratio: Float = 0.7f, radiusPx: Float = px(3f),
) {
    for ((bucket, list) in bars.groupBy { it.bucket }) {
        val (x0, x1) = barColumn(plot, bucket, cal.add(unit, 1, bucket), ratio)
        var up = 0.0
        var down = 0.0
        for (e in list.sortedBy { it.series }) {
            val c = colors.getOrElse(e.series) { Color.Gray }
            if (e.value >= 0) { barMark(plot, x0, x1, up, up + e.value, c, radiusPx); up += e.value }
            else { barMark(plot, x0, x1, down, down + e.value, c, radiusPx); down += e.value }
        }
    }
}

/** The value range stacked bars occupy (always includes zero). */
fun stackedExtent(bars: List<BarEntry>): List<Double> =
    bars.groupBy { it.bucket }.flatMap { (_, l) -> listOf(l.filter { it.value > 0 }.sumOf { it.value }, l.filter { it.value < 0 }.sumOf { it.value }) } + 0.0

/**
 * Stacked bars per time bucket with a trailing value axis, time labels centred in their bucket and an optional legend
 * (energy graphs, statistics-graph columns). The window runs from `start` to `end` (whole buckets).
 */
@Composable
fun BucketBarChart(
    bars: List<BarEntry>,
    colors: List<Color>,
    unit: CalUnit,
    start: Instant,
    end: Instant,
    modifier: Modifier = Modifier,
    height: Dp = 180.dp,
    legend: List<LegendItem> = emptyList(),
    zoom: ChartZoomState? = null,
) {
    val cal = remember { ChartCalendar() }
    val scale = remember(bars) { ChartAxes.scale(stackedExtent(bars), includeZero = true, count = 4) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ChartFrame(
            start, end, scale.domain, scale.ticks.values, ChartAxes.labels(scale.ticks.decimals), height = height, zoom = zoom,
            
        ) { plot -> stackedBars(plot, bars, colors, unit, cal) }
        if (legend.isNotEmpty()) ChartLegend(legend)
    }
}
