package com.istvanmakary.homatic.ui.common

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStillFrames
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import kotlinx.coroutines.delay

/** The icon's house with the cyan → violet gradient flowing through it, then the text; fades in after 300 ms. */
@Composable
fun LoadingView(text: String = tr("Loading…"), modifier: Modifier = Modifier) {
    val still = LocalStillFrames.current
    var shown by remember { mutableStateOf(still) }
    LaunchedEffect(Unit) { if (!shown) { delay(300); shown = true } }
    val phase = if (still) 0f else rememberInfiniteTransition(label = "flow")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart), label = "flow").value
    Column(modifier.alpha(if (shown) 1f else 0f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Canvas(Modifier.size(112.dp, 96.dp)) {
            val w = size.width; val h = size.height
            val shift = w * 2 * phase
            val brush = Brush.linearGradient(listOf(Theme.cyan, Theme.violet, Theme.cyan), start = Offset(-w + shift, 0f), end = Offset(shift + w, h))
            drawHouseMark(brush)
        }
        Text(text, style = Typo.header, color = LocalPalette.current.secondary, textAlign = TextAlign.Center)
    }
}

/**
 * The app icon's house (iOS `HouseMark`): outline, chimney and heartbeat traced from the 1024 px icon (mark bounds
 * 118,178 788×666), scaled to fit and centred; same stroke widths as the icon (outline 68, heartbeat 44).
 */
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawHouseMark(brush: Brush) {
    val bx = 118f; val by = 178f; val bw = 788f; val bh = 666f
    val s = minOf(size.width / bw, size.height / bh)
    val ox = size.width / 2 - (bx + bw / 2) * s
    val oy = size.height / 2 - (by + bh / 2) * s
    fun x(v: Float) = ox + v * s
    fun y(v: Float) = oy + v * s

    val outline = Path().apply {
        moveTo(x(150f), y(518f)); lineTo(x(512f), y(210f)); lineTo(x(874f), y(518f))
        // Walls with the icon's rounded bottom corners (radius 64).
        moveTo(x(232f), y(450f)); lineTo(x(232f), y(812f - 64f))
        quadraticTo(x(232f), y(812f), x(232f + 64f), y(812f))
        lineTo(x(792f - 64f), y(812f))
        quadraticTo(x(792f), y(812f), x(792f), y(812f - 64f))
        lineTo(x(792f), y(450f))
    }
    val heartbeat = Path().apply {
        moveTo(x(300f), y(607f))
        listOf(395f to 598f, 435f to 645f, 508f to 465f, 575f to 710f, 622f to 622f, 728f to 607f).forEach { (px, py) -> lineTo(x(px), y(py)) }
    }
    // Block on the right slope: rounded top corners (radius 24), the bottom follows the roof line.
    val chimney = Path().apply {
        moveTo(x(705f), y(380f)); lineTo(x(705f), y(225f + 24f))
        quadraticTo(x(705f), y(225f), x(705f + 24f), y(225f))
        lineTo(x(815f - 24f), y(225f))
        quadraticTo(x(815f), y(225f), x(815f), y(225f + 24f))
        lineTo(x(815f), y(470f)); close()
    }
    drawPath(chimney, brush)
    drawPath(outline, brush, style = Stroke(width = 68f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(heartbeat, brush, style = Stroke(width = 44f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
