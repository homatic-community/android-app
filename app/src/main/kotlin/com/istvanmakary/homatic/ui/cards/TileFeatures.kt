package com.istvanmakary.homatic.ui.cards

import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.obj

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.cards.SliderModel
import com.istvanmakary.homatic.core.cards.SliderSpec
import com.istvanmakary.homatic.core.cards.TileLogic
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import kotlinx.coroutines.delay

/**
 * A [SliderModel] the UI can observe: the model's own state is plain (and changes from timers), so [touch] bumps a
 * Compose counter after every change and a short settle loop follows the timers (4 s local value, 3 s steppers).
 */
@Stable
class SliderState(val model: SliderModel) {
    private var tick by mutableIntStateOf(0)
    private var frame by mutableIntStateOf(0)

    fun touch() { tick++ }

    /** Reads model values so the caller recomposes when they change. */
    fun <T> read(f: SliderModel.() -> T): T { tick; frame; return model.f() }

    /** Keeps [frame] ticking while a timer in the model is pending. */
    @Composable
    fun Settle() {
        LaunchedEffect(tick) {
            while (model.local != null || model.steppers) {
                delay(100)
                frame++
            }
        }
    }
}

@Composable
fun rememberSliderState(): SliderState {
    val scope = rememberCoroutineScope()
    val s = remember { SliderState(SliderModel(scope)) }
    s.Settle()
    return s
}

/**
 * One tile feature. The first one's state is owned by the tile, so a hold-and-drag anywhere on the card can drive it.
 * (Community plugin `custom:` features have no Android host yet.)
 */
@Composable
fun TileFeatureView(feature: JSON, entity: Entity, color: Color, state: SliderState?, modifier: Modifier = Modifier) {
    // A community plugin's tile feature (`custom:` type), drawn inside the tile.
    val type = feature["type"].string
    if (type != null && type.startsWith("custom:")) {
        val plugin = com.istvanmakary.homatic.ui.plugins.rememberInstalledPlugin(type, com.istvanmakary.homatic.plugins.install.PluginMount.feature) ?: return
        androidx.compose.foundation.layout.Box(modifier) {
            // The tile's entity goes into the feature's config when it has none (iOS `TileFeatures.pluginConfig`).
            val cfg = if (feature["entity"] != null) feature else kotlinx.serialization.json.JsonObject(feature.obj.orEmpty() + ("entity" to kotlinx.serialization.json.JsonPrimitive(entity.id)))
            com.istvanmakary.homatic.ui.plugins.PluginCardView(cfg, plugin, placement = com.istvanmakary.homatic.plugins.install.PluginMount.feature, entity = entity.id)
        }
        return
    }
    val spec = remember(feature) { SliderSpec.of(feature) } ?: return
    FeatureSlider(entity, spec, color, state ?: rememberSliderState(), modifier)
}

private val sliderShape = RoundedCornerShape(12.dp)

/** Chunky slider: drag along it (relative), tap shows the +/- buttons. */
@Composable
fun FeatureSlider(entity: Entity, spec: SliderSpec, color: Color, state: SliderState, modifier: Modifier = Modifier) {
    val store = LocalStore.current
    val palette = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    val current = spec.read(entity)
    val v = state.read { value(current) }
    val steppers = state.read { steppers }
    var width by remember { mutableIntStateOf(1) }
    val dragStart = remember { DoubleArray(1) }
    LaunchedEffect(current) { state.model.entityChanged(); state.touch() }
    // The latest state: the drag handler keeps running across recompositions and must not write from a stale entity.
    val liveEntity by androidx.compose.runtime.rememberUpdatedState(entity)
    val send: (Double) -> Unit = { v -> spec.write(liveEntity, v).let { store.callService(it.domain, it.service, it.entityID, it.data) } }
    Box(
        modifier
            .fillMaxWidth().height(36.dp).clip(sliderShape)
            .alpha(if (entity.isUnavailable) 0.4f else 1f)
            .background(palette.primary.copy(alpha = 0.08f))
            .onSizeChanged { width = maxOf(it.width, 1) }
            .pointerInput(entity.isUnavailable) {
                if (entity.isUnavailable) return@pointerInput
                detectTapGestures(onTap = {
                    if (state.model.steppers) state.model.hideSteppers() else state.model.showSteppers()
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    state.touch()
                })
            }
            .pointerInput(entity.id, spec, entity.isUnavailable) {
                if (entity.isUnavailable) return@pointerInput
                var dx = 0f
                detectHorizontalDragGestures(
                    onDragStart = {
                        dx = 0f
                        dragStart[0] = state.model.value(spec.read(liveEntity))
                        state.model.adjusting = true
                        state.touch()
                    },
                    onHorizontalDrag = { _, d ->
                        dx += d
                        state.model.set(dragStart[0] + dx / width)
                        if (spec.live) state.model.sendLive { send(it) }
                        state.touch()
                    },
                    onDragEnd = {
                        state.model.adjusting = false
                        state.model.commit { send(it) }
                        state.touch()
                    },
                    onDragCancel = {
                        state.model.adjusting = false
                        state.model.commit { send(it) }
                        state.touch()
                    },
                )
            },
    ) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(v.toFloat().coerceIn(0f, 1f)).background(color.copy(alpha = if (steppers) 0.45f else 0.85f)))
        if (steppers) {
            Row(Modifier.fillMaxWidth().fillMaxHeight().padding(horizontal = 3.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                StepButton("mdi:minus", tr("Decrease")) { step(state, spec, entity, -1.0, send, haptics) }
                Text(TileLogic.percentText(v), style = Typo.tileValue, color = palette.primary)
                StepButton("mdi:plus", tr("Increase")) { step(state, spec, entity, 1.0, send, haptics) }
            }
        }
    }
}

private fun step(state: SliderState, spec: SliderSpec, entity: Entity, dir: Double, send: (Double) -> Unit, haptics: androidx.compose.ui.hapticfeedback.HapticFeedback) {
    val v = state.model.value(spec.read(entity))
    state.model.set((Math.round(v / spec.step) + dir) * spec.step)
    state.model.showSteppers()
    state.model.commit(0.5) { send(it) }
    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    state.touch()
}

@Composable
private fun StepButton(icon: String, description: String, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Box(
        Modifier.size(30.dp).clip(CircleShape).background(palette.primary.copy(alpha = 0.14f))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { MdiIcon(icon, palette.primary, 16.dp) }
}
