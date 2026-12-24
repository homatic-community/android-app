package com.istvanmakary.homatic.ui.cards

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import com.istvanmakary.homatic.core.charts.TargetDial
import com.istvanmakary.homatic.core.charts.fraction
import com.istvanmakary.homatic.ui.LocalStillFrames
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.core.charts.DialRing as DialMath

/**
 * 270 degree ring (open at the bottom) for a 0...1 [value]; drag along it to change. The coloured arc is the value, no
 * knob. [onChange] fires for every finger move, [onEnd] once on release (both with the 0...1 ring value). A drag only
 * counts when it starts on the ring (not in the middle / outside, e.g. while scrolling past); then it is consumed.
 * [center] is laid out in the middle. Square: give it the width you want and it keeps its aspect ratio.
 */
@Composable
fun DialRing(
    value: Double,
    color: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onChange: (Double) -> Unit = {},
    onEnd: (Double) -> Unit = {},
    center: @Composable BoxScope.() -> Unit = {},
) {
    val palette = LocalPalette.current
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val end by rememberUpdatedState(onEnd)
    val on by rememberUpdatedState(enabled)
    val v = value.coerceIn(0.0, 1.0).toFloat()
    val shown by animateFloatAsState(v, tween(if (LocalStillFrames.current) 0 else 250), label = "dial")
    Box(
        modifier.aspectRatio(1f).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (!on) return@awaitEachGesture
                val cx = size.width / 2.0
                val cy = size.height / 2.0
                val side = minOf(size.width, size.height).toDouble()
                if (!DialMath.grabbed(down.position.x.toDouble(), down.position.y.toDouble(), cx, cy, side)) return@awaitEachGesture
                var last = current
                fun move(p: Offset) {
                    DialMath.value(p.x.toDouble(), p.y.toDouble(), cx, cy, last)?.let { last = it; change(it) }
                }
                val slop = awaitTouchSlopOrCancellation(down.id) { ch, _ -> ch.consume() } ?: return@awaitEachGesture
                move(slop.position)
                if (drag(slop.id) { ch -> ch.consume(); move(ch.position) }) end(last)
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            val side = minOf(size.width, size.height)
            val line = DialMath.lineWidth(side.toDouble()).toFloat()
            // iOS strokes the circle that fills the box, so the visible ring pokes line / 2 out of it.
            val r = side / 2
            val topLeft = Offset(size.width / 2 - r, size.height / 2 - r)
            val box = Size(2 * r, 2 * r)
            val stroke = Stroke(line, cap = StrokeCap.Round)
            drawArc(palette.separator, DialMath.START.toFloat(), DialMath.SWEEP.toFloat(), false, topLeft, box, style = stroke)
            // A zero sweep with a round cap would still draw a dot.
            if (shown > 0f) drawArc(color, DialMath.START.toFloat(), DialMath.arcSweep(shown.toDouble()).toFloat(), false, topLeft, box, style = stroke)
        }
        center()
    }
}

/**
 * [DialRing] for a value in a [range] snapped to [step] (thermostat / humidifier target): [onChange] gets the snapped
 * value while dragging, [onCommit] the snapped value on release. A null [value] shows an empty, inert ring.
 */
@Composable
fun SteppedDialRing(
    value: Double?,
    range: ClosedFloatingPointRange<Double>,
    step: Double,
    color: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onChange: (Double) -> Unit = {},
    onCommit: (Double) -> Unit = {},
    center: @Composable BoxScope.() -> Unit = {},
) {
    val dial = androidx.compose.runtime.remember { TargetDial(TargetDial.Kind.CLIMATE) }
    val r = TargetDial.Range(range.start, range.endInclusive, step)
    DialRing(
        value = value?.let { range.fraction(it) } ?: 0.0,
        color = color, modifier = modifier, enabled = enabled && value != null,
        onChange = { onChange(dial.valueAt(it, r)) },
        onEnd = { onCommit(dial.valueAt(it, r)) },
        center = center,
    )
}
