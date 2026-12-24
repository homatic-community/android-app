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
            val house = Path().apply {
                moveTo(w * 0.14f, h * 0.48f); lineTo(w * 0.5f, h * 0.12f); lineTo(w * 0.86f, h * 0.48f)
                moveTo(w * 0.24f, h * 0.40f); lineTo(w * 0.24f, h * 0.88f); lineTo(w * 0.76f, h * 0.88f); lineTo(w * 0.76f, h * 0.40f)
            }
            val shift = w * 2 * phase
            val brush = Brush.linearGradient(listOf(Theme.cyan, Theme.violet, Theme.cyan), start = Offset(-w + shift, 0f), end = Offset(shift + w, h))
            drawPath(house, brush, style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        Text(text, style = Typo.header, color = LocalPalette.current.secondary, textAlign = TextAlign.Center)
    }
}
