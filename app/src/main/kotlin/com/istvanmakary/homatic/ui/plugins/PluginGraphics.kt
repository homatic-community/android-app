package com.istvanmakary.homatic.ui.plugins

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.charts.sec
import com.istvanmakary.homatic.core.numberText
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.host.PluginImageSource
import com.istvanmakary.homatic.plugins.render.ChartGeometry
import com.istvanmakary.homatic.plugins.render.PluginText
import com.istvanmakary.homatic.plugins.render.PrimitiveSchema
import com.istvanmakary.homatic.plugins.render.SvgPath
import com.istvanmakary.homatic.plugins.render.maxImageBytes
import com.istvanmakary.homatic.ui.LocalStillFrames
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.camera.LiveCameraView
import com.istvanmakary.homatic.ui.charts.ChartText
import com.istvanmakary.homatic.ui.charts.Interpolation
import com.istvanmakary.homatic.ui.charts.Plot
import com.istvanmakary.homatic.ui.charts.autoTimeTicks
import com.istvanmakary.homatic.ui.charts.barMark
import com.istvanmakary.homatic.ui.charts.linePath
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.images.ImageLoader
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// MARK: - Progress

/** `Progress`: a bar or a ring, with the value part in `color`, `segments` as tinted ranges behind it. */
@Composable
internal fun PluginProgress(p: Map<String, JSON>) {
    val palette = LocalPalette.current
    val value = (p["value"].double ?: 0.0).coerceIn(0.0, 1.0).toFloat()
    val color = PluginColors.color(p["color"], palette) ?: Theme.accent
    val track = PluginColors.color(p["trackColor"], palette) ?: palette.primary.copy(alpha = 0.12f)
    val t = (p["thickness"].double ?: 6.0).toFloat()
    val segments = p["segments"].array.orEmpty().mapNotNull { s ->
        val a = s["from"].double ?: return@mapNotNull null
        val b = s["to"].double ?: return@mapNotNull null
        val c = PluginColors.color(s["color"], palette) ?: return@mapNotNull null
        Triple(min(a, b).toFloat(), max(a, b).toFloat(), c)
    }
    val label = p.a11y
    val semantic = Modifier.semantics { contentDescription = (label ?: "") + " " + (value * 100).roundToInt() + " %" }
    if (p["kind"].string == "circular") {
        Canvas(Modifier.then(semantic).defaultMinSize24().aspectRatio(1f).fillMaxWidthIfUnsized(p)) {
            val tw = t.dp.toPx()
            val inset = tw / 2
            val arc = Size(size.width - tw, size.height - tw)
            val tl = Offset(inset, inset)
            drawArc(track, 0f, 360f, false, tl, arc, style = Stroke(tw))
            for ((a, b, c) in segments) drawArc(c.copy(alpha = 0.35f), -90f + a * 360f, (b - a) * 360f, false, tl, arc, style = Stroke(tw))
            drawArc(color, -90f, value * 360f, false, tl, arc, style = Stroke(tw, cap = StrokeCap.Round))
        }
    } else {
        Canvas(Modifier.then(semantic).fillMaxWidth().height(t.dp).clip(RoundedCornerShape(50))) {
            val r = size.height / 2
            drawRoundRect(track, size = size, cornerRadius = CornerRadius(r))
            for ((a, b, c) in segments) drawRect(c.copy(alpha = 0.35f), Offset(size.width * a, 0f), Size(size.width * (b - a), size.height))
            if (value > 0) drawRoundRect(color, size = Size(max(size.height, size.width * value), size.height), cornerRadius = CornerRadius(r))
        }
    }
}

private fun Modifier.defaultMinSize24(): Modifier = this.then(Modifier.heightIn(min = 24.dp))
/** A ring without a frame gets the iOS ideal 44 pt; the styled frame (`width` / `height`) overrides it. */
private fun Modifier.fillMaxWidthIfUnsized(p: Map<String, JSON>): Modifier =
    if (p["width"] == null && p["height"] == null) this.then(Modifier.size(44.dp)) else this.then(Modifier.fillMaxSize())

// MARK: - Path

/** `Path`: the SVG subset in a viewBox, stroked and / or filled, trimmed, dashed; `flowSpeed` animates the dash. */
@Composable
internal fun PluginPathView(p: Map<String, JSON>) {
    val palette = LocalPalette.current
    val vb = remember(p["viewBox"]) { viewBox(p["viewBox"].string) }
    val data = remember(p["d"]) { SvgPath.parse(p["d"].string ?: "") }
    val speed = p["flowSpeed"].double ?: 0.0
    val still = LocalStillFrames.current
    var time by remember { mutableLongStateOf(0L) }
    if (speed != 0.0 && !still) LaunchedEffect(Unit) {
        while (isActive) androidx.compose.runtime.withFrameNanos { time = it }
    }
    val fill = PluginColors.color(p["fill"], palette)
    val stroke = PluginColors.color(p["stroke"], palette)
    val strokeWidth = (p["strokeWidth"].double ?: 1.0).toFloat()
    val dash = p["dash"].array.orEmpty().mapNotNull { it.double?.toFloat() }
    val ts = (p["trimStart"].double ?: 0.0).toFloat()
    val te = (p["trimEnd"].double ?: 1.0).toFloat()
    val cap = when (p["lineCap"].string) { "round" -> StrokeCap.Round; "square" -> StrokeCap.Square; else -> StrokeCap.Butt }
    val join = when (p["lineJoin"].string) { "round" -> StrokeJoin.Round; "bevel" -> StrokeJoin.Bevel; else -> StrokeJoin.Miter }
    val base = remember(data) { toComposePath(data) }
    val path = remember(base, ts, te) { if (ts > 0f || te < 1f) trimmed(base, ts, max(ts, te)) else base }
    val label = p.a11y
    // Width and height given: that frame. Otherwise the viewBox's aspect ratio, like an SVG.
    val m = if (p["width"] == null || p["height"] == null) Modifier.fillMaxWidth().aspectRatio((vb.width / max(vb.height, 0.0001f))) else Modifier.fillMaxSize()
    Canvas(m.then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)) {
        if (vb.width <= 0 || vb.height <= 0) return@Canvas
        val s = min(size.width / vb.width.toFloat(), size.height / vb.height.toFloat())
        val tx = (size.width - vb.width.toFloat() * s) / 2 - vb.left.toFloat() * s
        val ty = (size.height - vb.height.toFloat() * s) / 2 - vb.top.toFloat() * s
        withTransform({ translate(tx, ty); scale(s, s, Offset.Zero) }) {
            if (fill != null) drawPath(path, fill, style = Fill)
            if (stroke != null && strokeWidth > 0) {
                var d = dash
                if (speed != 0.0 && d.all { it == 0f }) d = listOf(strokeWidth * 2, strokeWidth * 2)
                val total = d.sum()
                val effect = if (total > 0f) {
                    val iv = (if (d.size % 2 == 1) d + d else d).toFloatArray()
                    val sum = iv.sum()
                    val phase = if (sum > 0f) ((-(time / 1e9) * speed) % sum).toFloat().let { if (it < 0) it + sum else it } else 0f
                    PathEffect.dashPathEffect(iv, phase)
                } else null
                drawPath(path, stroke, style = Stroke(strokeWidth, cap = cap, join = join, pathEffect = effect))
            }
        }
    }
}

private fun viewBox(s: String?): Rect {
    val n = (s ?: "").split(' ', ',').filter { it.isNotEmpty() }.mapNotNull { it.toDoubleOrNull() }
    if (n.size != 4 || n[2] <= 0 || n[3] <= 0) return Rect(0f, 0f, 100f, 100f)
    return Rect(n[0].toFloat(), n[1].toFloat(), (n[0] + n[2]).toFloat(), (n[1] + n[3]).toFloat())
}

/** Pure path data → a Compose path. */
internal fun toComposePath(data: SvgPath.Data): Path {
    val p = Path()
    for (s in data.segments) when (s) {
        is SvgPath.Seg.Move -> p.moveTo(s.x.toFloat(), s.y.toFloat())
        is SvgPath.Seg.Line -> p.lineTo(s.x.toFloat(), s.y.toFloat())
        is SvgPath.Seg.Quad -> p.quadraticTo(s.cx.toFloat(), s.cy.toFloat(), s.x.toFloat(), s.y.toFloat())
        is SvgPath.Seg.Cubic -> p.cubicTo(s.c1x.toFloat(), s.c1y.toFloat(), s.c2x.toFloat(), s.c2y.toFloat(), s.x.toFloat(), s.y.toFloat())
        SvgPath.Seg.Close -> p.close()
    }
    return p
}

/** SwiftUI's `trimmedPath(from:to:)`: the part between two fractions of the whole path's length (over every subpath). */
private fun trimmed(path: Path, from: Float, to: Float): Path {
    val ap = path.asAndroidPath()
    val lengths = ArrayList<Float>()
    val m = android.graphics.PathMeasure(ap, false)
    do { lengths += m.length } while (m.nextContour())
    val total = lengths.sum()
    val out = android.graphics.Path()
    if (total > 0f) {
        val a = from * total
        val b = to * total
        val m2 = android.graphics.PathMeasure(ap, false)
        var offset = 0f
        for (len in lengths) {
            val s = max(a - offset, 0f)
            val e = min(b - offset, len)
            if (e > s) m2.getSegment(s, e, out, true)
            offset += len
            m2.nextContour()
        }
    }
    return out.asComposePath()
}

// MARK: - Chart

private class ChartPt(val series: Int, val index: Int, val x: Double, val y: Double, val run: Int, val kind: String, val color: Color) {
    val geo get() = ChartGeometry.Point(series, index, x, y, run)
}

/**
 * `Chart`: line / step / area / bar / scatter / heatStrip series over numeric or time x, thresholds, `onSelect` on tap and
 * drag. Drawn on the app's chart marks ([Plot], [linePath], [barMark]) in the card's size.
 */
@Composable
internal fun PluginChart(p: Map<String, JSON>, dispatch: PluginDispatch?) {
    val palette = LocalPalette.current
    val measurer = rememberTextMeasurer()
    val series = p["series"].array.orEmpty()
    val defaultKind = p["kind"].string ?: "line"
    val colors = PluginColors.series(palette)
    val pts = ArrayList<ChartPt>()
    val seriesColors = ArrayList<Color>()
    val kinds = HashSet<String>()
    series.forEachIndexed { s, ser ->
        val ys = ser["y"].array.orEmpty()
        val xs = ser["x"].array
        val kind = ser["kind"].string ?: defaultKind
        val color = PluginColors.color(ser["color"], palette) ?: colors[s % colors.size]
        kinds += kind; seriesColors += color
        var run = 0
        ys.forEachIndexed { i, y ->
            val v = (y as? JsonPrimitive)?.takeIf { !it.isString && it.content != "null" }?.let { it.double }
            if (v == null) { run++; return@forEachIndexed }
            val x = xs?.getOrNull(i)?.double ?: i.toDouble()
            pts += ChartPt(s, i, x, v, run, kind, color)
        }
    }
    val thresholds = p["thresholds"].array.orEmpty().mapNotNull { t ->
        val v = t["value"].double ?: return@mapNotNull null
        Triple(v, PluginColors.color(t["color"], palette) ?: palette.secondary, t["label"].string?.let { PluginText.sanitize(it, 32, keepNewlines = false) })
    }.sortedBy { it.first }
    val time = p["xKind"].string == "time"
    val smooth = p["smooth"].bool == true
    val lw = (p["lineWidth"].double ?: 2.0).toFloat()
    val axes = p["axes"].string ?: "both"
    val bars = "bar" in kinds
    val heatOnly = kinds == setOf("heatStrip")
    val thValues = if ("heatStrip" in kinds) emptyList() else thresholds.map { it.first }
    val dom = ChartGeometry.yDomain(pts.map { it.y }, thValues, bars, p["yMin"].double, p["yMax"].double)
    val (lo, hi) = if (heatOnly) 0.0 to max(1, seriesColors.size).toDouble() else if (dom.start < dom.endInclusive) dom.start to dom.endInclusive else dom.start to dom.start + 1.0
    val geo = pts.map { it.geo }
    val xLo = pts.minOfOrNull { it.x } ?: 0.0
    val xHi = pts.maxOfOrNull { it.x } ?: 1.0
    val xPad = ChartGeometry.barPad(pts.filter { it.kind == "bar" }.map { it.x })
    val xEnd = max(xHi, pts.filter { it.kind == "heatStrip" }.maxOfOrNull { ChartGeometry.heatEnd(it.geo, geo) } ?: xHi)
    val x0 = xLo - xPad
    val x1 = max(xHi + xPad, max(xEnd, xLo + 1e-9))
    val heatLevels = thresholds.map { it.first }
    val showX = axes == "x" || axes == "both"
    val showY = !heatOnly && (axes == "y" || axes == "both")
    val onSelect = p.cb("onSelect")
    var selection by remember { mutableStateOf<Double?>(null) }
    var lastSent by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val label = p.a11y
    val density = LocalDensity.current
    val grid = palette.secondary.copy(alpha = 0.35f)
    val labelStyle = ChartText.axis.copy(color = palette.secondary)
    val timeTicks = remember(x0, x1, time) {
        if (time && showX) autoTimeTicks(com.istvanmakary.homatic.core.charts.instantOfSec(x0 / 1000), com.istvanmakary.homatic.core.charts.instantOfSec(x1 / 1000)) else emptyList()
    }
    val xTicks: List<Pair<Double, String>> = when {
        !showX -> emptyList()
        time -> timeTicks.mapNotNull { t -> t.label?.let { (t.at.sec * 1000) to it } }
        else -> ChartGeometry.niceTicks(x0, x1, 4).map { it to numberText(it) }
    }

    val sized = p["height"] != null
    val minH = if (heatOnly) 24.dp else 80.dp
    val idealH = if (heatOnly) 32.dp else 140.dp
    val m = Modifier.fillMaxWidth().then(if (sized) Modifier.fillMaxSize() else Modifier.height(idealH)).heightIn(min = minH)
        .onSizeChanged { size = it }
        .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
        .then(
            if (onSelect != null && dispatch != null) Modifier.pointerInput(x0, x1, size) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val slop = viewConfiguration.touchSlop
                    val pad = 8.dp.toPx()
                    val plotLeft = pad; val plotW = max(1f, size.width - 2 * pad)
                    fun xAt(px: Float) = x0 + ((px - plotLeft) / plotW).coerceIn(0f, 1f) * (x1 - x0)
                    fun pick(px: Float) {
                        val sx = xAt(px)
                        selection = sx
                        val best = ChartGeometry.nearest(geo, sx) ?: return
                        val key = best.series to best.index
                        if (key != lastSent) {
                            lastSent = key
                            dispatch(onSelect, jsonOf("series" to best.series, "index" to best.index))
                        }
                    }
                    var acc = Offset.Zero
                    var active = false
                    val ok = drag(down.id) { c ->
                        acc += c.position - c.previousPosition
                        if (!active && abs(acc.x) > slop && abs(acc.x) > abs(acc.y)) active = true
                        if (active) { c.consume(); pick(c.position.x) }
                    }
                    if (!active && ok) pick(down.position.x)
                }
            } else Modifier,
        )
    Canvas(m) {
        drawChart(
            measurer, labelStyle, grid, palette.secondary, pts, seriesColors, thresholds, heatLevels, kinds,
            x0, x1, lo, hi, xTicks, showX, showY, heatOnly, smooth, lw.dp.toPx(), selection,
        )
    }
}

private fun DrawScope.drawChart(
    measurer: TextMeasurer, labelStyle: androidx.compose.ui.text.TextStyle, grid: Color, secondary: Color,
    pts: List<ChartPt>, seriesColors: List<Color>, thresholds: List<Triple<Double, Color, String?>>, heatLevels: List<Double>,
    kinds: Set<String>, x0: Double, x1: Double, lo: Double, hi: Double, xTicks: List<Pair<Double, String>>,
    showX: Boolean, showY: Boolean, heatOnly: Boolean, smooth: Boolean, lineWidth: Float, selection: Double?,
) {
    val gap = 6.dp.toPx()
    // About one value per 22 dp of height (Swift Charts' automatic axis); no time / value labels on a strip.
    val tall = size.height / density >= 48f
    val yTicks = if (showY) ChartGeometry.niceTicks(lo, hi, (size.height / density / 22f).roundToInt().coerceIn(2, 8)) else emptyList()
    val showX = showX && tall
    val yTexts = yTicks.map { numberText(it) }
    val yLabelW = yTexts.maxOfOrNull { measurer.measure(it, labelStyle).size.width } ?: 0
    val labelH = measurer.measure("0", labelStyle).size.height
    val top = if (showY) labelH / 2f else 2f
    val bottom = size.height - (if (showX) labelH + gap + 2.dp.toPx() else 2f)
    val right = size.width - (if (showY) yLabelW + gap else 0f)
    val plot = Plot(Rect(0f, top, max(right, 1f), max(bottom, top + 1f)), x0, x1, lo, hi)
    val dashed = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))
    // grid + axis labels
    for ((i, v) in yTicks.withIndex()) {
        val y = plot.y(v)
        drawLine(grid, Offset(plot.left, y), Offset(plot.right, y), strokeWidth = 1f)
        val l = measurer.measure(yTexts[i], labelStyle)
        drawText(l, topLeft = Offset(plot.right + gap, y - l.size.height / 2f))
    }
    var lastRight = Float.NEGATIVE_INFINITY
    for ((xv, text) in xTicks) {
        val x = plot.x(xv)
        if (x < plot.left - 0.5f || x > plot.right + 0.5f) continue
        drawLine(grid, Offset(x, plot.top), Offset(x, plot.bottom + gap * 0.6f), strokeWidth = 1f, pathEffect = dashed)
        val l = measurer.measure(text, labelStyle)
        val left = (x + gap * 0.7f).coerceIn(0f, max(0f, size.width - l.size.width))
        if (left >= lastRight + gap) { drawText(l, topLeft = Offset(left, plot.bottom + gap)); lastRight = left + l.size.width }
    }
    clipRect(plot.left, plot.top - 1f, plot.right, plot.bottom + 1f) {
        val geoAll = pts.map { it.geo }
        val seriesCount = (pts.maxOfOrNull { it.series } ?: -1) + 1
        val barXs = pts.filter { it.kind == "bar" }.map { it.x }.toSortedSet().toList()
        val barStep = if (barXs.size > 1) barXs.zipWithNext { a, b -> b - a }.min() else (x1 - x0)
        for (s in 0 until seriesCount) {
            val mine = pts.filter { it.series == s }
            if (mine.isEmpty()) continue
            val color = mine.first().color
            val kind = mine.first().kind
            when (kind) {
                "heatStrip" -> for (pt in mine) {
                    val end = ChartGeometry.heatEnd(pt.geo, geoAll)
                    val level = ChartGeometry.heatLevel(pt.y, heatLevels)
                    val c = if (level >= 0) thresholds[level].second
                    else if (thresholds.isEmpty()) color.copy(alpha = 0.3f + 0.7f * pt.y.coerceIn(0.0, 1.0).toFloat())
                    else thresholds[0].second.copy(alpha = 0.5f)
                    val xa = plot.x(pt.x); val xb = plot.x(end)
                    val ya = plot.y(s + 0.9); val yb = plot.y(s.toDouble())
                    drawRect(c, Offset(xa, min(ya, yb)), Size(max(0f, xb - xa), abs(yb - ya)))
                }
                "bar" -> {
                    val half = (plot.x(x0 + barStep) - plot.x(x0)) * 0.3f / 2
                    for (pt in mine) {
                        val cx = plot.x(pt.x)
                        barMark(plot, cx - half, cx + half, max(lo, min(0.0, hi)), pt.y, color, 2.dp.toPx(), topOnly = true)
                    }
                }
                "scatter" -> for (pt in mine) drawCircle(color, sqrtScatter(lineWidth), Offset(plot.x(pt.x), plot.y(pt.y)))
                else -> {
                    val runs = mine.groupBy { it.run }.values
                    for (r in runs) {
                        val px = r.map { Offset(plot.x(it.x), plot.y(it.y)) }
                        val mode = if (kind == "step") Interpolation.STEP_END else if (smooth) Interpolation.MONOTONE else Interpolation.LINEAR
                        val line = linePath(px, mode)
                        if (kind == "area" && px.size >= 2) {
                            val area = Path().also { it.addPath(line) }
                            val by = plot.y(max(lo, min(0.0, hi)))
                            area.lineTo(px.last().x, by); area.lineTo(px.first().x, by); area.close()
                            drawPath(area, color.copy(alpha = 0.3f))
                        }
                        drawPath(line, color, style = Stroke(lineWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
            }
        }
        if (!heatOnly) for ((v, c, label) in thresholds) {
            val y = plot.y(v)
            drawLine(c.copy(alpha = 0.7f), Offset(plot.left, y), Offset(plot.right, y), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
            if (label != null) {
                val l = measurer.measure(label, labelStyle.copy(color = secondary))
                drawText(l, topLeft = Offset(plot.left + 2.dp.toPx(), y - l.size.height - 1.dp.toPx()))
            }
        }
        if (selection != null) {
            val x = plot.x(selection)
            drawLine(secondary.copy(alpha = 0.5f), Offset(x, plot.top), Offset(x, plot.bottom), strokeWidth = 1.dp.toPx())
        }
    }
}

/** Scatter dots: Swift's `symbolSize(lw * 12)` is an area in pt²; the radius that gives. */
private fun DrawScope.sqrtScatter(lineWidthPx: Float): Float = kotlin.math.sqrt(lineWidthPx / density * 12f / Math.PI.toFloat()) * density

// MARK: - Image

/**
 * An image the host loads: a readable entity's picture (camera snapshots only for granted cameras), a `/local/` file, a
 * Frigate event's thumbnail / snapshot (its clip plays) and, with `live`, a granted camera's stream over the still.
 * Bigger than `maxImageBytes` → the fallback.
 */
@Composable
internal fun PluginImage(p: Map<String, JSON>) {
    val palette = LocalPalette.current
    val store = LocalStore.current
    val ctx = LocalPluginContext.current
    val context = LocalContext.current
    val still = LocalStillFrames.current
    val frigate = PluginImageSource.frigate(p, ctx.caps, store)
    val live = PluginImageSource.liveCamera(p, ctx.caps, store)
    val src = PluginImageSource.source(p, ctx.caps, store)
    val fill = p["contentMode"].string == "fill"
    val sized = p["width"] != null || p["height"] != null
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    val key = src?.let { "${it.path}|${it.refreshSeconds}" } ?: ""
    LaunchedEffect(key, still) {
        if (src == null) { bitmap = null; return@LaunchedEffect }
        var tick = 0
        do {
            if (!(playing && live != null)) {
                val path = if (src.refreshSeconds > 0) src.path + (if ("?" in src.path) "&" else "?") + "t=$tick" else src.path
                val resolved = if (src.signed) PluginImageSource.sign(path, store, 30) ?: path else path
                val b = loadImage(store, resolved, PrimitiveSchema.bundled.limits.maxImageBytes)
                if (b != null) { bitmap = b; failed = false } else failed = true
            }
            tick++
            if (src.refreshSeconds <= 0 || still) break
            delay((src.refreshSeconds * 1000).toLong())
        } while (isActive)
    }
    val radius = (p["cornerRadius"].double ?: 0.0).toFloat().dp
    val a11y = p.a11y
    Box(
        Modifier.clip(RoundedCornerShape(radius))
            .then(if (a11y != null) Modifier.semantics { contentDescription = a11y } else Modifier),
    ) {
        val clip = frigate?.takeIf { it.isClip }
        val img = bitmap
        when {
            clip != null -> FrigateClipPlayer(clip)
            img != null && sized -> Box(Modifier.fillMaxSize()) {
                Image(img.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = if (fill) ContentScale.Crop else ContentScale.Fit)
            }
            img != null -> Image(img.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.Fit)
            else -> Box(
                (if (sized) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f)).background(palette.primary.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center,
            ) { if ((failed || src == null) && live == null) MdiIcon("mdi:image-outline", palette.secondary, 24.dp) }
        }
        if (live != null) Box(Modifier.matchParentSizeSafe()) { LiveCameraView(live, !fill, Modifier.fillMaxSize()) { playing = it } }
    }
}

private fun Modifier.matchParentSizeSafe(): Modifier = this.then(Modifier.fillMaxSize())

/** Fetches a picture through the app's HA client (client certificate for its own host), refusing more than `max` bytes. */
private suspend fun loadImage(store: com.istvanmakary.homatic.core.HAStore, path: String, max: Int): Bitmap? {
    val url = store.connection.absolute(path) ?: return null
    ImageLoader.loadLocal(url, 2048)?.let { return it }
    return withContext(Dispatchers.IO) {
        val u = url.toHttpUrlOrNull() ?: return@withContext null
        runCatching {
            store.connection.clientFor(u).newCall(Request.Builder().url(u).build()).execute().use { r ->
                if (!r.isSuccessful || r.body.contentLength() > max) return@use null
                val src = r.body.source()
                src.request(max + 1L)
                if (src.buffer.size > max) null else src.buffer.readByteArray().let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            }
        }.getOrNull()
    }
}

/**
 * `Image frigateEvent frigateMedia="clip"`: the event's clip through the Frigate integration's notifications proxy (the
 * only one serving a single mp4), played with the system controls (muted at first). The URL is signed for 10 minutes
 * (`auth/sign_path`); the token never reaches JS.
 */
@Composable
private fun FrigateClipPlayer(f: PluginImageSource.FrigateRef) {
    val store = LocalStore.current
    var url by remember(f.instance, f.eventID) { mutableStateOf<String?>(null) }
    var failed by remember(f.instance, f.eventID) { mutableStateOf(false) }
    LaunchedEffect(f.instance, f.eventID) {
        val signed = PluginImageSource.sign(PluginImageSource.clipPath(f), store, 600)
        val abs = signed?.let { store.connection.absolute(it) }
        if (abs == null) failed = true else url = abs
    }
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black), contentAlignment = Alignment.Center) {
        val u = url
        if (u != null) {
            AndroidView(factory = { c ->
                VideoView(c).also { v ->
                    v.setMediaController(MediaController(c).also { it.setAnchorView(v) })
                    v.setOnPreparedListener { mp -> mp.setVolume(0f, 0f); mp.start() }
                    v.setVideoPath(u)
                }
            }, modifier = Modifier.fillMaxSize())
        } else if (failed) MdiIcon("mdi:video-off-outline", Color.Gray, 24.dp)
    }
}
