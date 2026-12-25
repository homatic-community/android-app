package com.istvanmakary.homatic.ui.cards

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.charts.HistoryChart
import com.istvanmakary.homatic.core.charts.SeriesPoint
import com.istvanmakary.homatic.core.charts.SparkChart
import com.istvanmakary.homatic.core.charts.SparkScale
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.Theme
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import java.time.Instant

/** iOS `EntityIcon`: a glyph on a tinted circle (`filled`: stronger tint). */
@Composable
fun InfoIconBadge(icon: String, color: Color, size: Dp = 36.dp, filled: Boolean = false) {
    Box(Modifier.size(size).background(color.copy(alpha = if (filled) 0.2f else 0.12f), CircleShape), contentAlignment = Alignment.Center) {
        PendingIndicator { MdiIcon(icon, color, size * 0.55f) }
    }
}

/** Several entities' live states as one value: recomposes when any of them changes. */
@Composable
fun entitiesState(ids: List<String>): State<List<Entity>> {
    val store = LocalStore.current
    val flow = remember(store, ids) {
        if (ids.isEmpty()) flowOf(emptyList<Entity>())
        else combine(ids.map { store.entity(it).flow }) { it.toList() }
    }
    return flow.collectAsState(ids.map { store.entity(it).value })
}

/**
 * Small line chart of the last `hours` (sensor card graph, mini-graph-card): no axes, optional area fill (single
 * series only). `series` = (entity id, colour). iOS `SparkChart`.
 */
@Composable
fun SparkChartView(series: List<Pair<String, Color>>, hours: Double, modifier: Modifier = Modifier, fill: Boolean = true, height: Dp = 70.dp) {
    val store = LocalStore.current
    val epoch by store.epoch.collectAsState()
    var points by remember { mutableStateOf<List<SeriesPoint>>(emptyList()) }
    val key = series.map { it.first }
    LaunchedEffect(epoch, key, hours) {
        val d = runCatching { store.history(key, hours) }.getOrNull() ?: return@LaunchedEffect
        val (start, end) = HistoryChart.window(com.istvanmakary.homatic.core.Clock.now(), hours)
        points = SparkChart.points(series.map { it.first to 0 }, d, start, end)
    }
    val scale = SparkScale.of(points.map { it.value })
    Canvas(modifier.fillMaxWidth().height(height)) {
        if (points.isEmpty()) return@Canvas
        val t0 = points.minOf { it.time.toEpochMilli() }.toDouble()
        val t1 = points.maxOf { it.time.toEpochMilli() }.toDouble()
        val w = size.width
        val h = size.height
        fun x(t: Instant) = if (t1 > t0) ((t.toEpochMilli() - t0) / (t1 - t0) * w).toFloat() else 0f
        fun y(v: Double) = (h - (v - scale.lower) / (scale.upper - scale.lower) * h).toFloat()
        series.forEach { (id, color) ->
            val pts = points.filter { it.series == id }.map { Offset(x(it.time), y(it.value)) }
            if (pts.size < 2) return@forEach
            val line = monotonePath(pts)
            if (fill && series.size == 1) {
                val area = Path().apply { addPath(line); lineTo(pts.last().x, h); lineTo(pts.first().x, h); close() }
                drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), color.copy(alpha = 0.02f)), startY = 0f, endY = h))
            }
            drawPath(line, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** Fritsch-Carlson monotone cubic through the points (SwiftUI Charts' `.monotone`). */
internal fun monotonePath(p: List<Offset>): Path {
    val n = p.size
    val dx = FloatArray(n - 1) { p[it + 1].x - p[it].x }
    val sl = FloatArray(n - 1) { if (dx[it] == 0f) 0f else (p[it + 1].y - p[it].y) / dx[it] }
    val m = FloatArray(n)
    m[0] = sl[0]; m[n - 1] = sl[n - 2]
    for (i in 1 until n - 1) m[i] = if (sl[i - 1] * sl[i] <= 0f) 0f else (sl[i - 1] + sl[i]) / 2
    for (i in 0 until n - 1) {
        if (sl[i] == 0f) { m[i] = 0f; m[i + 1] = 0f; continue }
        val a = m[i] / sl[i]
        val b = m[i + 1] / sl[i]
        val s = a * a + b * b
        if (s > 9f) { val t = 3f / kotlin.math.sqrt(s); m[i] = t * a * sl[i]; m[i + 1] = t * b * sl[i] }
    }
    return Path().apply {
        moveTo(p[0].x, p[0].y)
        for (i in 0 until n - 1) {
            val d = dx[i] / 3f
            cubicTo(p[i].x + d, p[i].y + m[i] * d, p[i + 1].x - d, p[i + 1].y - m[i + 1] * d, p[i + 1].x, p[i + 1].y)
        }
    }
}

internal val infoAccent get() = Theme.accent

/**
 * Wrapping row with correct intrinsic heights (FlowRow reports a single line, so a parent that fixes the height from
 * intrinsics - grid rows - would clip the wrapped lines).
 */
@Composable
fun WrapRow(hGap: Dp, vGap: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content, modifier, object : androidx.compose.ui.layout.MeasurePolicy {
        private fun lines(widths: List<Int>, heights: List<Int>, max: Int, hg: Int, vg: Int): Triple<List<List<Int>>, Int, List<Int>> {
            val rows = mutableListOf<MutableList<Int>>()
            var x = 0
            widths.forEachIndexed { i, w ->
                if (rows.isEmpty() || (x + w > max && rows.last().isNotEmpty())) { rows.add(mutableListOf()); x = 0 }
                rows.last().add(i); x += w + hg
            }
            val rowH = rows.map { r -> r.maxOf { heights[it] } }
            return Triple(rows, rowH.sum() + vg * maxOf(rows.size - 1, 0), rowH)
        }

        override fun androidx.compose.ui.layout.MeasureScope.measure(measurables: List<androidx.compose.ui.layout.Measurable>, constraints: androidx.compose.ui.unit.Constraints): androidx.compose.ui.layout.MeasureResult {
            val hg = hGap.roundToPx(); val vg = vGap.roundToPx()
            val ps = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
            val (rows, h, rowH) = lines(ps.map { it.width }, ps.map { it.height }, constraints.maxWidth, hg, vg)
            val w = if (constraints.hasBoundedWidth) constraints.maxWidth else rows.maxOfOrNull { r -> r.sumOf { ps[it].width } + hg * (r.size - 1) } ?: 0
            return layout(w, h) {
                var y = 0
                rows.forEachIndexed { ri, r ->
                    var x = 0
                    r.forEach { i -> ps[i].place(x, y + (rowH[ri] - ps[i].height) / 2); x += ps[i].width + hg }
                    y += rowH[ri] + vg
                }
            }
        }

        override fun androidx.compose.ui.layout.IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>, width: Int) = maxIntrinsicHeight(measurables, width)
        override fun androidx.compose.ui.layout.IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>, width: Int): Int {
            val ws = measurables.map { it.maxIntrinsicWidth(Int.MAX_VALUE) }
            return lines(ws, measurables.mapIndexed { i, m -> m.minIntrinsicHeight(ws[i]) }, width, hGap.roundToPx(), vGap.roundToPx()).second
        }
        override fun androidx.compose.ui.layout.IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>, height: Int) = measurables.maxOfOrNull { it.minIntrinsicWidth(height) } ?: 0
        override fun androidx.compose.ui.layout.IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>, height: Int) = measurables.sumOf { it.maxIntrinsicWidth(height) } + hGap.roundToPx() * maxOf(measurables.size - 1, 0)
    })
}
