package com.istvanmakary.homatic.ui.moreinfo

import androidx.compose.foundation.background
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.moreinfo.LightColor
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStore
import kotlin.math.roundToInt

/**
 * Colour temperature and colour (hue + saturation) rows of a light that is on, each only when its
 * `supported_color_modes` allow it. A value is sent once, when the finger lifts.
 */
internal fun SectionScope.lightColorRows(e: Entity) {
    if (LightColor.supportsTemperature(e)) row { ColorTemperatureRow(e) }
    if (LightColor.supportsColor(e)) row { ColorRow(e) }
}

private fun kelvinColor(k: Double): Color = LightColor.kelvinRgb(k).let { (r, g, b) -> Color(r, g, b) }
private fun hueColor(h: Double, s: Double = 100.0): Color = Color.hsv(((h % 360) + 360).toFloat() % 360, (s / 100).toFloat().coerceIn(0f, 1f), 1f)

@Composable
private fun ColorTemperatureRow(e: Entity) {
    val store = LocalStore.current
    val range = LightColor.kelvinRange(e)
    val k = LightColor.kelvin(e)
    val span = range.endInclusive - range.start
    // In colour mode HA reports no temperature: the thumb waits in the middle.
    val fraction = k?.let { (it.coerceIn(range.start, range.endInclusive) - range.start) / span } ?: 0.5
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Color temperature"), style = ListText.body)
            Spacer(Modifier.weight(1f))
            if (k != null) Text("${k.roundToInt()} K", style = ListText.bodyValue, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        GradientSlider(
            fraction,
            colors = (0..4).map { kelvinColor(range.start + it / 4.0 * span) },
            label = tr("Color temperature"),
            thumb = { kelvinColor(range.start + it * span) },
        ) { f ->
            store.perform("light", "turn_on", e.id, mapOf("color_temp_kelvin" to json((range.start + f * span).roundToInt())))
        }
    }
}

@Composable
private fun ColorRow(e: Entity) {
    val store = LocalStore.current
    val (h, s) = LightColor.hs(e)
    fun send(hue: Double, sat: Double) =
        store.perform("light", "turn_on", e.id, mapOf("hs_color" to json(listOf(hue.roundToInt(), sat.roundToInt()))))
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Color"), style = ListText.body)
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(22.dp).background(hueColor(h, s), CircleShape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
        }
        GradientSlider(h / 360, colors = (0..6).map { hueColor(it * 60.0) }, label = tr("Hue"), thumb = { hueColor(it * 360) }) { f ->
            send(f * 360, LightColor.saturationForHue(s))
        }
        GradientSlider(s / 100, colors = listOf(Color.White, hueColor(h)), label = tr("Saturation"), thumb = { hueColor(h, it * 100) }) { f ->
            send(h, f * 100)
        }
    }
}

/**
 * A 0…1 slider over a gradient track; the thumb shows the colour under it. Holds the dropped value until HA's new
 * state arrives. TalkBack adjusts it like a Material slider (progress semantics).
 */
@Composable
private fun GradientSlider(value: Double, colors: List<Color>, label: String, thumb: (Double) -> Color, commit: (Double) -> Unit) {
    var local by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(value) { local = null }
    val v = (local ?: value).coerceIn(0.0, 1.0)
    val height = 30.dp
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(height)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(v.toFloat(), 0f..1f, steps = 19)
                setProgress { t -> local = t.toDouble().coerceIn(0.0, 1.0); commit(local!!); true }
            },
    ) {
        val thumbPx = constraints.maxHeight.toFloat()
        val travel = (constraints.maxWidth - thumbPx).coerceAtLeast(1f)
        fun at(x: Float) = ((x - thumbPx / 2) / travel).toDouble().coerceIn(0.0, 1.0)
        Box(
            Modifier.fillMaxSize()
                .pointerInput(travel) {
                    detectTapGestures { local = at(it.x); commit(local!!) }
                }
                .pointerInput(travel) {
                    detectHorizontalDragGestures(
                        onDragStart = { local = at(it.x) },
                        onDragEnd = { local?.let(commit) },
                    ) { change, _ -> local = at(change.position.x) }
                }
                .background(Brush.horizontalGradient(colors), CircleShape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
        )
        Box(
            Modifier.offset { IntOffset((v * travel).roundToInt(), 0) }.size(height)
                .shadow(2.dp, CircleShape).background(thumb(v), CircleShape).border(3.dp, Color.White, CircleShape),
        )
    }
}
