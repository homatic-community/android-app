package com.istvanmakary.homatic.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.charts.CalUnit
import com.istvanmakary.homatic.core.charts.ChartCalendar
import com.istvanmakary.homatic.core.charts.ChartTime
import com.istvanmakary.homatic.core.charts.ChartZoom
import com.istvanmakary.homatic.core.charts.TimeFormat
import com.istvanmakary.homatic.core.charts.TimeTicks
import com.istvanmakary.homatic.core.charts.instantOfSec
import com.istvanmakary.homatic.core.charts.plusSec
import com.istvanmakary.homatic.core.charts.sec
import com.istvanmakary.homatic.core.charts.secondsBetween
import com.istvanmakary.homatic.ui.theme.LocalPalette
import java.time.Instant
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pinch-zoom / scroll state of a time axis: one holder can be shared by every chart of a screen so they zoom and
 * scroll together (iOS `ChartZoom` @State). `maxScale` is the pinch limit (1 = no zoom).
 */
@Stable
class ChartZoomState(val maxScale: Double = 1.0) {
    var zoom by mutableStateOf(ChartZoom())

    /** The visible part of start...end. */
    fun window(start: Instant, end: Instant): Pair<Instant, Instant> = zoom.window(start, end)

    /** Pinch: magnify by `factor` around the window's centre. */
    fun pinch(factor: Double, start: Instant, end: Instant) {
        if (maxScale <= 1.0) return
        zoom = zoom.rescaled(zoom.scale * factor, start, end, maxScale)
    }

    /** Scroll the window by `seconds` (positive: later). */
    fun scroll(seconds: Double, start: Instant, end: Instant) {
        if (!zoom.isZoomed) return
        val (a, _) = zoom.window(start, end)
        zoom = zoom.copy(origin = a.plusSec(seconds))
    }

    fun reset() { zoom = ChartZoom() }
}

/** A labelled position on the x axis. */
/** `labelAt`: where the label is centred; null: it starts just right of the tick. */
data class XTick(val at: Instant, val label: String?, val line: Boolean = true, val labelAt: Instant? = null)

/** Automatic time ticks for a window, labelled by its span (Swift `timeAxis`), minus the label the edge would cut off. */
fun autoTimeTicks(start: Instant, end: Instant, cal: ChartCalendar = ChartCalendar()): List<XTick> {
    val fmt = ChartTime.axisFormat(secondsBetween(start, end))
    return TimeTicks.ticks(start, end, 5, cal).map {
        XTick(it, if (ChartTime.labelFits(it, start, end)) ChartText.time(fmt, it, cal) else null)
    }
}

/**
 * The frame every Canvas chart draws in: value axis (grid lines + labels, trailing like Swift Charts or leading),
 * time axis with dashed grid lines, the plot area, and optionally zoom / scroll and a selection rule with a bubble.
 * `marks` draws the data clipped to the plot area; [Plot] maps instants and values to pixels.
 *
 * `xTicks` null: automatic round time ticks of the (zoomed) window. `selection` / `onSelect` give "values on tap":
 * tap or drag selects an instant (drag scrolls instead while zoomed), `bubble` shows above the rule.
 */
@Composable
fun ChartFrame(
    start: Instant,
    end: Instant,
    yDomain: ClosedFloatingPointRange<Double>,
    yTicks: List<Double>,
    yLabel: (Double) -> String,
    modifier: Modifier = Modifier,
    /** Total height, or the plot's own (`plotHeight`: axes come on top). */
    height: androidx.compose.ui.unit.Dp? = null,
    plotHeight: androidx.compose.ui.unit.Dp? = null,
    logY: Boolean = false,
    yLeading: Boolean = false,
    xTicks: ((Instant, Instant) -> List<XTick>)? = null,
    zoom: ChartZoomState? = null,
    selection: Instant? = null,
    onSelect: ((Instant?) -> Unit)? = null,
    /** Called on a plain tap with the tapped instant (e.g. to toggle the selection of a bucket); replaces `onSelect` for taps. */
    onTap: ((Instant) -> Unit)? = null,
    ruleColor: Color? = null,
    bubble: (@Composable (Instant) -> Unit)? = null,
    marks: DrawScope.(Plot) -> Unit,
) {
    val palette = LocalPalette.current
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val cal = remember { ChartCalendar() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val (vs, ve) = zoom?.window(start, end) ?: (start to end)
    val ticks = remember(vs, ve, xTicks) { xTicks?.invoke(vs, ve) ?: autoTimeTicks(vs, ve, cal) }
    val yTexts = yTicks.map(yLabel)
    val labelStyle = ChartText.axis.copy(color = palette.secondary)
    val yLabelW = remember(yTexts, labelStyle) { yTexts.maxOfOrNull { measurer.measure(it, labelStyle).size.width } ?: 0 }
    val labelH = remember(labelStyle) { measurer.measure("0", labelStyle).size.height }
    val gap = with(density) { 6.dp.toPx() }
    val topPad = if (yTicks.isEmpty()) 0f else labelH / 2f
    val bottomPad = labelH + gap + with(density) { 2.dp.toPx() }
    val axisW = if (yTicks.isEmpty()) 0f else yLabelW + gap
    val totalHeight = height ?: with(density) { (topPad + (plotHeight ?: 120.dp).toPx() + bottomPad).toDp() }
    val plotRect = Rect(
        if (yLeading) axisW else 0f, topPad, size.width - (if (yLeading) 0f else axisW), (size.height - bottomPad).coerceAtLeast(topPad + 1f),
    )
    val plot = Plot(plotRect, vs.sec, ve.sec, yDomain.start, yDomain.endInclusive, logY)
    val dashed = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 5f)) }
    val grid = palette.secondary.copy(alpha = 0.35f)

    Box(
        modifier.fillMaxWidth().height(totalHeight).onSizeChanged { size = it }
            .chartGestures(plot, zoom, start, end, onSelect != null || onTap != null, onSelect, onTap),
    ) {
        Canvas(Modifier.fillMaxWidth().height(totalHeight)) {
            val r = plot.rect
            // value axis: grid line + label per tick
            for ((i, v) in yTicks.withIndex()) {
                if (v < minOf(yDomain.start, yDomain.endInclusive) - 1e-9 || v > maxOf(yDomain.start, yDomain.endInclusive) + 1e-9) continue
                val y = plot.y(v)
                drawLine(grid, Offset(r.left, y), Offset(r.right, y), strokeWidth = 1f)
                val layout = measurer.measure(yTexts[i], labelStyle)
                val lx = if (yLeading) r.left - gap - layout.size.width else r.right + gap
                drawText(layout, topLeft = Offset(lx, y - layout.size.height / 2f))
            }
            // time axis: dashed vertical lines, labels under the plot
            var lastLabelRight = Float.NEGATIVE_INFINITY
            for (t in ticks) {
                val x = plot.x(t.at)
                if (x < r.left - 0.5f || x > r.right + 0.5f) continue
                if (t.line) drawLine(grid, Offset(x, r.top), Offset(x, r.bottom + gap * 0.6f), strokeWidth = 1f, pathEffect = dashed)
                t.label?.let {
                    val layout = measurer.measure(it, labelStyle)
                    // Time labels start just right of their tick (Swift Charts); bucket labels are centred in the bucket.
                    val want = if (t.labelAt != null) plot.x(t.labelAt) - layout.size.width / 2f else x + gap * 0.7f
                    val left = want.coerceIn(0f, max(0f, size.width - layout.size.width.toFloat()))
                    // Overlapping labels are dropped (Swift Charts resolves collisions the same way).
                    if (left >= lastLabelRight + gap) {
                        drawText(layout, topLeft = Offset(left, r.bottom + gap))
                        lastLabelRight = left + layout.size.width
                    }
                }
            }
            clipRect(r.left, r.top - 1f, r.right, r.bottom + 1f) { marks(plot) }
            selection?.takeIf { it.sec in plot.x0..plot.x1 && ruleColor != null }?.let {
                val x = plot.x(it)
                drawLine(ruleColor!!, Offset(x, r.top), Offset(x, r.bottom), strokeWidth = 1.2f)
            }
        }
        if (bubble != null && selection != null && selection.sec in plot.x0..plot.x1) {
            val cx = plot.x(selection)
            Box(
                Modifier.layout { m, c ->
                    val p = m.measure(c.copy(minWidth = 0, minHeight = 0))
                    layout(c.maxWidth, c.maxHeight) {
                        p.place(IntOffset((cx - p.width / 2f).roundToInt().coerceIn(0, max(0, c.maxWidth - p.width)), 0))
                    }
                },
            ) { bubble(selection) }
        }
    }
}

/** Tap / drag → selection, pinch → zoom, drag while zoomed → scroll; single-finger moves stay free for vertical scrolling. */
private fun Modifier.chartGestures(
    plot: Plot, zoom: ChartZoomState?, start: Instant, end: Instant, selectable: Boolean,
    onSelect: ((Instant?) -> Unit)?, onTap: ((Instant) -> Unit)?,
): Modifier {
    if (!selectable && (zoom == null || zoom.maxScale <= 1.0)) return this
    return pointerInput(plot.rect, plot.x0, plot.x1, zoom, selectable) {
        awaitEachGesture {
            val slop = viewConfiguration.touchSlop
            val down = awaitFirstDown(requireUnconsumed = false)
            fun at(x: Float) = instantOfSec(plot.secAt(x.coerceIn(plot.left, plot.right)))
            var dragging = false
            var pinching = false
            var moved = Offset.Zero
            do {
                val event = awaitPointerEvent()
                val pressed = event.changes.filter { it.pressed }
                if (pressed.size >= 2 && zoom != null && zoom.maxScale > 1.0) {
                    pinching = true
                    val z = event.calculateZoom()
                    if (z != 1f) zoom.pinch(z.toDouble(), start, end)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                } else if (pressed.size == 1 && !pinching) {
                    val c = pressed[0]
                    if (c.isConsumed) break
                    val d = c.position - c.previousPosition
                    if (!dragging) {
                        moved += d
                        if (abs(moved.x) > slop && abs(moved.x) > abs(moved.y) * 1.2f) dragging = true
                    }
                    if (dragging) {
                        c.consume()
                        if (zoom != null && zoom.zoom.isZoomed) {
                            val (a, b) = zoom.window(start, end)
                            zoom.scroll(-d.x / plot.width * secondsBetween(a, b), start, end)
                        } else onSelect?.invoke(at(c.position.x))
                    }
                }
            } while (event.changes.any { it.pressed })
            if (!dragging && !pinching && moved.getDistance() <= slop) {
                if (onTap != null) onTap(at(down.position.x)) else onSelect?.invoke(at(down.position.x))
            }
        }
    }
}

/**
 * The little value box above a selection rule: a date line and one coloured dot + text per value (iOS
 * `SelectionBubble`). Opaque, so dragging it over a chart never flickers.
 */
@Composable
fun SelectionBubble(
    date: Instant,
    spanSeconds: Double,
    lines: List<Pair<Color, String>>,
    modifier: Modifier = Modifier,
    dayOnly: Boolean = false,
    format: TimeFormat? = null,
) {
    val palette = LocalPalette.current
    val fmt = ChartTime.bubbleFormat(spanSeconds, dayOnly, format)
    val shape = RoundedCornerShape(8.dp)
    Column(
        modifier.background(if (palette.dark) Color(0xFF2C2C2E) else Color(0xFFF2F2F7), shape)
            .border(0.5.dp, palette.separator, shape).padding(horizontal = 8.dp, vertical = 5.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
    ) {
        Text(ChartText.time(fmt, date), style = ChartText.bubbleDate, color = palette.secondary)
        for ((c, t) in lines) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).background(c, CircleShape))
                Box(Modifier.width(4.dp))
                Text(t, style = ChartText.bubbleLine, color = palette.primary, maxLines = 1)
            }
        }
    }
}
