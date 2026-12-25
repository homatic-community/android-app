package com.istvanmakary.homatic.plugins.render

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round

/**
 * Pure geometry behind the `Chart` primitive (iOS `PluginChart`): automatic axis values, heat-strip cells, bar widths
 * and the nearest point for `onSelect`. The drawing lives in the app.
 */
object ChartGeometry {
    /** One plotted value: series `series`, its `index` in `y`, at `x` / `y`; `run` counts the gaps (`null`) before it. */
    class Point(val series: Int, val index: Int, val x: Double, val y: Double, val run: Int)

    /** Round tick values inside `lo...hi`, about `desired` of them (1, 2, 2.5 or 5 × 10ⁿ steps, like Swift Charts' automatic axis). */
    fun niceTicks(lo: Double, hi: Double, desired: Int): List<Double> {
        if (!(hi > lo) || desired < 1 || !lo.isFinite() || !hi.isFinite()) return emptyList()
        val raw = (hi - lo) / desired
        val mag = 10.0.pow(floor(log10(raw)))
        val f = raw / mag
        val step = mag * when { f <= 1.0 -> 1.0; f <= 2.0 -> 2.0; f <= 2.5 -> 2.5; f <= 5.0 -> 5.0; else -> 10.0 }
        val out = ArrayList<Double>()
        var v = ceil(lo / step - 1e-9) * step
        var guard = 0
        while (v <= hi + step * 1e-9 && guard++ < 64) {
            out += round(v / step * 1e6) / 1e6 * step + 0.0 // + 0.0: no negative zero
            v += step
        }
        return out
    }

    /** heatStrip: where `p`'s cell ends – the next point's x, or for the last one the previous step again (1 if alone). */
    fun heatEnd(p: Point, pts: List<Point>): Double {
        pts.firstOrNull { it.series == p.series && it.index == p.index + 1 }?.let { return it.x }
        val prev = pts.lastOrNull { it.series == p.series && it.index < p.index }
        return p.x + (prev?.let { p.x - it.x } ?: 1.0)
    }

    /** heatStrip: the index (into `thresholds`, sorted ascending) of the highest threshold at or below `v`; -1 if none. */
    fun heatLevel(v: Double, thresholds: List<Double>): Int = thresholds.indexOfLast { it <= v }

    /** Bars are centred on their x: half the smallest step of room at both ends keeps the first and last whole. */
    fun barPad(barXs: Collection<Double>): Double {
        val xs = barXs.toSortedSet().toList()
        if (xs.size < 2) return 0.0
        return xs.zipWithNext { a, b -> b - a }.min() / 2
    }

    /** The point whose x is nearest to `x` (the first one on a tie), null for no points. */
    fun nearest(pts: List<Point>, x: Double): Point? = pts.minWithOrNull(compareBy { abs(it.x - x) })

    /** The y domain: explicit `yMin` / `yMax`, else the data's (and the thresholds', and 0 for bars) extent. */
    fun yDomain(ys: List<Double>, thresholds: List<Double>, bars: Boolean, yMin: Double?, yMax: Double?): ClosedFloatingPointRange<Double> {
        val lo = yMin ?: min(ys.minOrNull() ?: 0.0, min(thresholds.minOrNull() ?: Double.POSITIVE_INFINITY, if (bars) 0.0 else Double.POSITIVE_INFINITY))
        val hi = yMax ?: max(ys.maxOrNull() ?: 1.0, thresholds.maxOrNull() ?: Double.NEGATIVE_INFINITY)
        return lo..hi
    }
}
