package com.istvanmakary.homatic.plugins.render

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The SVG path-data subset `Path.d` allows: M/L/H/V/C/Q/A/Z, absolute and relative, implicit repeats. Parsing stops at
 * the first malformed token (what came before is kept, like browsers do). Pure geometry (iOS `SVGPath`): the renderer
 * turns [Data] into its own path type; arcs are already cubic Béziers of at most 90° each.
 */
object SvgPath {
    sealed interface Seg {
        data class Move(val x: Double, val y: Double) : Seg
        data class Line(val x: Double, val y: Double) : Seg
        data class Quad(val cx: Double, val cy: Double, val x: Double, val y: Double) : Seg
        data class Cubic(val c1x: Double, val c1y: Double, val c2x: Double, val c2y: Double, val x: Double, val y: Double) : Seg
        data object Close : Seg
    }

    class Bounds(val minX: Double, val minY: Double, val maxX: Double, val maxY: Double) {
        val width get() = maxX - minX
        val height get() = maxY - minY
    }

    class Data(val segments: List<Seg>) {
        val isEmpty: Boolean get() = segments.isEmpty()

        /** The box around every point and control point (a curve never leaves its control hull), null when empty. */
        val bounds: Bounds?
            get() {
                var x0 = Double.POSITIVE_INFINITY; var y0 = Double.POSITIVE_INFINITY
                var x1 = Double.NEGATIVE_INFINITY; var y1 = Double.NEGATIVE_INFINITY
                fun add(x: Double, y: Double) { x0 = min(x0, x); y0 = min(y0, y); x1 = max(x1, x); y1 = max(y1, y) }
                for (s in segments) when (s) {
                    is Seg.Move -> add(s.x, s.y)
                    is Seg.Line -> add(s.x, s.y)
                    is Seg.Quad -> { add(s.cx, s.cy); add(s.x, s.y) }
                    is Seg.Cubic -> { add(s.c1x, s.c1y); add(s.c2x, s.c2y); add(s.x, s.y) }
                    Seg.Close -> {}
                }
                return if (x0 > x1) null else Bounds(x0, y0, x1, y1)
            }
    }

    private class Builder {
        val segs = ArrayList<Seg>()
        fun move(x: Double, y: Double) { segs += Seg.Move(x, y) }
        fun line(x: Double, y: Double) { segs += Seg.Line(x, y) }
        fun quad(cx: Double, cy: Double, x: Double, y: Double) { segs += Seg.Quad(cx, cy, x, y) }
        fun cubic(a: Double, b: Double, c: Double, d: Double, x: Double, y: Double) { segs += Seg.Cubic(a, b, c, d, x, y) }
        fun close() { segs += Seg.Close }
        val isEmpty get() = segs.isEmpty()
    }

    fun parse(d: String): Data {
        val p = Builder()
        val sc = Scanner(d.encodeToByteArray())
        var curX = 0.0; var curY = 0.0; var startX = 0.0; var startY = 0.0
        var cmd: Int? = null
        while (true) {
            val before = sc.i
            val l = sc.letter()
            if (l != null) cmd = l else if (cmd == null || !sc.atNumber()) break
            val c = cmd ?: break
            val rel = c >= 97
            fun pt(): Pair<Double, Double>? {
                val x = sc.number() ?: return null
                val y = sc.number() ?: return null
                return if (rel) (curX + x) to (curY + y) else x to y
            }
            when (c or 0x20) {
                'm'.code -> {
                    val q = pt() ?: return Data(p.segs)
                    p.move(q.first, q.second); curX = q.first; curY = q.second; startX = q.first; startY = q.second
                    cmd = if (rel) 'l'.code else 'L'.code
                }
                'l'.code -> {
                    val q = pt() ?: return Data(p.segs)
                    if (p.isEmpty) p.move(curX, curY)
                    p.line(q.first, q.second); curX = q.first; curY = q.second
                }
                'h'.code -> {
                    val x = sc.number() ?: return Data(p.segs)
                    if (p.isEmpty) p.move(curX, curY)
                    curX = if (rel) curX + x else x; p.line(curX, curY)
                }
                'v'.code -> {
                    val y = sc.number() ?: return Data(p.segs)
                    if (p.isEmpty) p.move(curX, curY)
                    curY = if (rel) curY + y else y; p.line(curX, curY)
                }
                'c'.code -> {
                    val c1 = pt() ?: return Data(p.segs); val c2 = pt() ?: return Data(p.segs); val q = pt() ?: return Data(p.segs)
                    if (p.isEmpty) p.move(curX, curY)
                    p.cubic(c1.first, c1.second, c2.first, c2.second, q.first, q.second); curX = q.first; curY = q.second
                }
                'q'.code -> {
                    val c1 = pt() ?: return Data(p.segs); val q = pt() ?: return Data(p.segs)
                    if (p.isEmpty) p.move(curX, curY)
                    p.quad(c1.first, c1.second, q.first, q.second); curX = q.first; curY = q.second
                }
                'a'.code -> {
                    val rx = sc.number() ?: return Data(p.segs); val ry = sc.number() ?: return Data(p.segs)
                    val rot = sc.number() ?: return Data(p.segs)
                    val large = sc.flag() ?: return Data(p.segs); val sweep = sc.flag() ?: return Data(p.segs)
                    val q = pt() ?: return Data(p.segs)
                    if (p.isEmpty) p.move(curX, curY)
                    arc(p, curX, curY, rx, ry, rot, large, sweep, q.first, q.second); curX = q.first; curY = q.second
                }
                'z'.code -> { p.close(); curX = startX; curY = startY; cmd = null }
                else -> return Data(p.segs)
            }
            if (sc.i == before) break
        }
        return Data(p.segs)
    }

    /** SVG elliptical arc (endpoint parameterization, spec F.6.5) as cubic Béziers of ≤ 90° each. */
    private fun arc(p: Builder, fx: Double, fy: Double, rx0: Double, ry0: Double, rotation: Double, large: Boolean, sweep: Boolean, tx: Double, ty: Double) {
        if (fx == tx && fy == ty) return
        var rx = abs(rx0); var ry = abs(ry0)
        if (rx == 0.0 || ry == 0.0) { p.line(tx, ty); return }
        val phi = rotation * Math.PI / 180; val cosP = cos(phi); val sinP = sin(phi)
        val dx2 = (fx - tx) / 2; val dy2 = (fy - ty) / 2
        val x1p = cosP * dx2 + sinP * dy2; val y1p = -sinP * dx2 + cosP * dy2
        val lambda = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry)
        if (lambda > 1) { rx *= sqrt(lambda); ry *= sqrt(lambda) }
        val num = rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p
        val den = rx * rx * y1p * y1p + ry * ry * x1p * x1p
        val coef = (if (large != sweep) 1.0 else -1.0) * (if (den == 0.0) 0.0 else sqrt(max(0.0, num / den)))
        val cxp = coef * rx * y1p / ry; val cyp = coef * -ry * x1p / rx
        val cx = cosP * cxp - sinP * cyp + (fx + tx) / 2; val cy = sinP * cxp + cosP * cyp + (fy + ty) / 2
        fun angle(ux: Double, uy: Double, vx: Double, vy: Double) = atan2(ux * vy - uy * vx, ux * vx + uy * vy)
        val theta1 = angle(1.0, 0.0, (x1p - cxp) / rx, (y1p - cyp) / ry)
        var delta = angle((x1p - cxp) / rx, (y1p - cyp) / ry, (-x1p - cxp) / rx, (-y1p - cyp) / ry)
        if (!sweep && delta > 0) delta -= 2 * Math.PI else if (sweep && delta < 0) delta += 2 * Math.PI
        val n = max(1, ceil(abs(delta) / (Math.PI / 2)).toInt())
        val step = delta / n; val k = 4.0 / 3 * tan(step / 4)
        fun mx(x: Double, y: Double) = cx + rx * x * cosP - ry * y * sinP
        fun my(x: Double, y: Double) = cy + rx * x * sinP + ry * y * cosP
        for (i in 0 until n) {
            val a1 = theta1 + i * step; val a2 = a1 + step
            val c1 = cos(a1); val s1 = sin(a1); val c2 = cos(a2); val s2 = sin(a2)
            val last = i == n - 1
            p.cubic(
                mx(c1 - k * s1, s1 + k * c1), my(c1 - k * s1, s1 + k * c1),
                mx(c2 + k * s2, s2 - k * c2), my(c2 + k * s2, s2 - k * c2),
                if (last) tx else mx(c2, s2), if (last) ty else my(c2, s2),
            )
        }
    }

    private class Scanner(private val c: ByteArray) {
        var i = 0

        private fun isSep(b: Byte) = b.toInt() == 32 || b.toInt() == 44 || b.toInt() == 10 || b.toInt() == 9 || b.toInt() == 13
        private fun digit(b: Byte) = b.toInt() in 48..57
        fun skip() { while (i < c.size && isSep(c[i])) i++ }

        fun letter(): Int? {
            skip()
            if (i >= c.size) return null
            val ch = c[i].toInt() or 0x20
            if (ch < 97 || ch > 122 || ch == 'e'.code) return null
            i++
            return c[i - 1].toInt()
        }

        fun atNumber(): Boolean {
            skip()
            if (i >= c.size) return false
            val ch = c[i].toInt()
            return ch in 48..57 || ch == 46 || ch == 45 || ch == 43
        }

        fun flag(): Boolean? {
            skip()
            if (i >= c.size || (c[i].toInt() != 48 && c[i].toInt() != 49)) return null
            i++
            return c[i - 1].toInt() == 49
        }

        fun number(): Double? {
            skip()
            val s = i
            if (i < c.size && (c[i].toInt() == 45 || c[i].toInt() == 43)) i++
            var digits = 0
            while (i < c.size && digit(c[i])) { i++; digits++ }
            if (i < c.size && c[i].toInt() == 46) {
                i++
                while (i < c.size && digit(c[i])) { i++; digits++ }
            }
            if (digits == 0) { i = s; return null }
            if (i < c.size && (c[i].toInt() == 101 || c[i].toInt() == 69)) {
                var j = i + 1
                if (j < c.size && (c[j].toInt() == 45 || c[j].toInt() == 43)) j++
                if (j < c.size && digit(c[j])) {
                    i = j
                    while (i < c.size && digit(c[i])) i++
                }
            }
            val v = String(c, s, i - s, Charsets.UTF_8).toDoubleOrNull()
            if (v == null || !v.isFinite()) { i = s; return null }
            return v
        }
    }
}
