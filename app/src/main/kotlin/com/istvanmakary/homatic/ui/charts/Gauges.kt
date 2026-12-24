package com.istvanmakary.homatic.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import com.istvanmakary.homatic.core.charts.SemiGauge as SemiGaugeMath
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Half-circle gauge for a value in -1...1: left half `left`, right half `right`, a marker at the value, `label`
 * centred under the top of the arc (iOS `SemiGauge`). Takes the width it gets; height is 1/1.75 of it.
 */
@Composable
fun SemiGauge(value: Double, left: Color, right: Color, modifier: Modifier = Modifier, label: @Composable () -> Unit) {
    Box(modifier.padding(top = 4.dp).fillMaxWidth().aspectRatio(1.75f)) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val thickness = w * 0.14f
            val r = w / 2f - thickness / 2f
            val c = Offset(w / 2f, w / 2f)
            val arcSize = Size(r * 2, r * 2)
            val topLeft = Offset(c.x - r, c.y - r)
            drawArc(left, 180f, 90f, false, topLeft, arcSize, style = Stroke(thickness))
            drawArc(right, 270f, 90f, false, topLeft, arcSize, style = Stroke(thickness))
            val angle = SemiGaugeMath.markerAngle(value, w.toDouble()) * PI / 180.0
            val marker = thickness * 0.75f
            val m = Offset(c.x + r * cos(angle).toFloat(), c.y + r * sin(angle).toFloat())
            drawCircle(Color.Black.copy(alpha = 0.25f), marker / 2f + 1f, m + Offset(0f, 2f))
            drawCircle(Color.White, marker / 2f, m)
            drawCircle(Color.Black.copy(alpha = 0.35f), marker / 2f, m, style = Stroke(1.5f * density))
        }
        Box(
            Modifier.fillMaxWidth().layout { mm, cc ->
                val p = mm.measure(cc.copy(minWidth = 0, minHeight = 0))
                val thickness = cc.maxWidth * 0.14f
                layout(cc.maxWidth, cc.maxHeight) {
                    p.place(IntOffset(((cc.maxWidth - p.width) / 2f).roundToInt(), (cc.maxWidth / 2f - thickness * 0.9f - p.height / 2f).roundToInt()))
                }
            },
        ) { label() }
    }
}

/**
 * Circular percentage gauge (SwiftUI `.accessoryCircular`): a 270 degree ring in a red, amber, green gradient with a
 * marker dot at `percent` (0...100) and `label` in the middle.
 */
@Composable
fun RingGauge(percent: Double, modifier: Modifier = Modifier, size: Dp = 78.dp, colors: List<Color>, label: @Composable () -> Unit) {
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val stroke = this.size.minDimension * 0.09f
            val d = this.size.minDimension - stroke
            val topLeft = Offset(stroke / 2f, stroke / 2f)
            val arc = Size(d, d)
            rotate(135f, center) {
                drawArc(
                    Brush.sweepGradient(*(colors.mapIndexed { i, c -> (0.75f * i / (colors.size - 1)) to c } + (1f to colors.first())).toTypedArray(), center = center),
                    0f, 270f, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
            val f = (percent / 100.0).coerceIn(0.0, 1.0)
            val a = (135.0 + 270.0 * f) * PI / 180.0
            val rr = d / 2f
            val p = Offset(center.x + rr * cos(a).toFloat(), center.y + rr * sin(a).toFloat())
            val seg = f * (colors.size - 1)
            val i = seg.toInt().coerceAtMost(colors.size - 2)
            val mix = androidx.compose.ui.graphics.lerp(colors[i], colors[i + 1], (seg - i).toFloat())
            drawCircle(Color.Black.copy(alpha = 0.55f), stroke * 0.95f, p)
            drawCircle(mix, stroke * 0.7f, p)
        }
        label()
    }
}
