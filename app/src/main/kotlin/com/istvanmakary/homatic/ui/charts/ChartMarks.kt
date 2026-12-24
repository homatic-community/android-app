package com.istvanmakary.homatic.ui.charts

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.istvanmakary.homatic.core.charts.TimedValue
import com.istvanmakary.homatic.core.charts.sec
import java.time.Instant

/** How consecutive points are joined. */
enum class Interpolation { LINEAR, MONOTONE, STEP_END }

/** Points as pixel coordinates (NaN-free): `pts` in data space mapped through the plot. */
private fun pixels(plot: Plot, pts: List<TimedValue>): List<Offset> = pts.map { Offset(plot.x(it.time), plot.y(it.value)) }

/**
 * A line path through `p`: straight, step (value holds until the next point) or monotone cubic (Fritsch-Carlson, like
 * Swift Charts' `.monotone`: never overshoots between points).
 */
fun linePath(p: List<Offset>, mode: Interpolation): Path {
    val path = Path()
    if (p.isEmpty()) return path
    path.moveTo(p[0].x, p[0].y)
    when {
        p.size == 1 -> path.lineTo(p[0].x + 0.01f, p[0].y)
        mode == Interpolation.LINEAR || p.size == 2 -> for (i in 1 until p.size) path.lineTo(p[i].x, p[i].y)
        mode == Interpolation.STEP_END -> for (i in 1 until p.size) { path.lineTo(p[i].x, p[i - 1].y); path.lineTo(p[i].x, p[i].y) }
        else -> {
            val n = p.size
            val dx = FloatArray(n - 1) { p[it + 1].x - p[it].x }
            val slope = FloatArray(n - 1) { if (dx[it] == 0f) 0f else (p[it + 1].y - p[it].y) / dx[it] }
            val m = FloatArray(n)
            m[0] = slope[0]
            m[n - 1] = slope[n - 2]
            for (i in 1 until n - 1) m[i] = if (slope[i - 1] * slope[i] <= 0f) 0f else (slope[i - 1] + slope[i]) / 2f
            for (i in 0 until n - 1) {
                if (slope[i] == 0f) { m[i] = 0f; m[i + 1] = 0f; continue }
                val a = m[i] / slope[i]
                val b = m[i + 1] / slope[i]
                val h = a * a + b * b
                if (h > 9f) { val t = 3f / kotlin.math.sqrt(h); m[i] = t * a * slope[i]; m[i + 1] = t * b * slope[i] }
            }
            for (i in 0 until n - 1) {
                val d = dx[i] / 3f
                path.cubicTo(p[i].x + d, p[i].y + m[i] * d, p[i + 1].x - d, p[i + 1].y - m[i + 1] * d, p[i + 1].x, p[i + 1].y)
            }
        }
    }
    return path
}

/** A line mark over time (`LineMark`). `dash` draws dashed (target lines). */
fun DrawScope.lineMark(
    plot: Plot, pts: List<TimedValue>, color: Color, widthPx: Float,
    mode: Interpolation = Interpolation.MONOTONE, dash: FloatArray? = null,
) {
    if (pts.isEmpty()) return
    drawPath(
        linePath(pixels(plot, pts), mode), color,
        style = Stroke(widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dash?.let { PathEffect.dashPathEffect(it) }),
    )
}

/** Round dots on the points (`PointMark`). */
fun DrawScope.pointMarks(plot: Plot, pts: List<TimedValue>, color: Color, radiusPx: Float) {
    for (p in pts) drawCircle(color, radiusPx, Offset(plot.x(p.time), plot.y(p.value)))
}

/** Area under a line down to `baseline` (an `AreaMark`), filled with `fill`. */
fun DrawScope.areaMark(plot: Plot, pts: List<TimedValue>, baseline: Double, fill: Brush, mode: Interpolation = Interpolation.MONOTONE) {
    if (pts.size < 2) return
    val px = pixels(plot, pts)
    val path = linePath(px, mode)
    val by = plot.y(baseline)
    path.lineTo(px.last().x, by)
    path.lineTo(px.first().x, by)
    path.close()
    drawPath(path, fill)
}

/** The band between two lines of the same times (statistics min-max). */
fun DrawScope.bandMark(plot: Plot, lower: List<TimedValue>, upper: List<TimedValue>, color: Color, mode: Interpolation = Interpolation.MONOTONE) {
    if (lower.size < 2 || lower.size != upper.size) return
    val path = linePath(pixels(plot, upper), mode)
    val low = linePath(pixels(plot, lower.reversed()), mode)
    path.lineTo(plot.x(lower.last().time), plot.y(lower.last().value))
    path.addPath(low)
    path.close()
    drawPath(path, color)
}

/** A full-height shaded stretch (`RectangleMark(xStart:xEnd:)`). */
fun DrawScope.timeSpanMark(plot: Plot, start: Instant, end: Instant, color: Color) {
    val x0 = plot.x(start).coerceIn(plot.left, plot.right)
    val x1 = plot.x(end).coerceIn(plot.left, plot.right)
    if (x1 > x0) drawRect(color, Offset(x0, plot.top), androidx.compose.ui.geometry.Size(x1 - x0, plot.height))
}

/**
 * A bar of `[from, to]` (values) spanning the pixel columns `x0..x1`; `topOnly` rounds just the end away from the
 * baseline (grouped columns), else all corners.
 */
fun DrawScope.barMark(plot: Plot, x0: Float, x1: Float, from: Double, to: Double, color: Color, radiusPx: Float, topOnly: Boolean = false) {
    val ya = plot.y(from)
    val yb = plot.y(to)
    val top = minOf(ya, yb)
    val bottom = maxOf(ya, yb)
    if (bottom - top < 0.5f || x1 - x0 < 0.5f) return
    val r = minOf(radiusPx, (x1 - x0) / 2f, (bottom - top) / 2f)
    val up = to >= from
    val rr = if (topOnly) {
        if (up) RoundRect(Rect(x0, top, x1, bottom), CornerRadius(r), CornerRadius(r), CornerRadius.Zero, CornerRadius.Zero)
        else RoundRect(Rect(x0, top, x1, bottom), CornerRadius.Zero, CornerRadius.Zero, CornerRadius(r), CornerRadius(r))
    } else RoundRect(Rect(x0, top, x1, bottom), CornerRadius(r))
    drawPath(Path().apply { addRoundRect(rr) }, color)
}

/** Bar pixel extent for a bucket `[start, end)`: centred, `ratio` of the bucket wide; `slot` of `slots` for grouped bars. */
fun barColumn(plot: Plot, start: Instant, end: Instant, ratio: Float = 0.7f, slot: Int = 0, slots: Int = 1): Pair<Float, Float> {
    val a = plot.x(start)
    val b = plot.x(end)
    val w = (b - a) * ratio
    val left = a + ((b - a) - w) / 2f
    val sw = w / slots
    return (left + sw * slot) to (left + sw * (slot + 1))
}

/** Strokes of the usual widths in px for `density`. */
fun DrawScope.px(v: Float): Float = v * density
