package com.istvanmakary.homatic.ui.cards

import com.istvanmakary.homatic.ui.common.dragStart
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.cards.SliderSpec
import com.istvanmakary.homatic.core.cards.TileFeatures
import com.istvanmakary.homatic.core.cards.TileLogic
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.format.Icons
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.lovelace.Actions
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.ui.LocalActionPending
import com.istvanmakary.homatic.ui.LocalDashboard
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.entityState
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.color
import com.istvanmakary.homatic.ui.theme.glass

/** The card surface with an optional state tint (iOS `.card(padding:interactive:tint:)`). */
@Composable
internal fun TintedCard(tint: Color?, modifier: Modifier = Modifier, padding: Dp = 10.dp, content: @Composable () -> Unit) {
    val palette = LocalPalette.current
    Box(modifier.fillMaxWidth().glass(palette, tint = tint).padding(padding)) { content() }
}

/** Entity icon on a tinted disc (iOS `EntityIcon`): the glyph in `color` (grey when null), disc stronger when `filled`. */
@Composable
fun TileIcon(icon: String?, entity: Entity?, color: Color?, modifier: Modifier = Modifier, size: Dp = 36.dp) {
    val palette = LocalPalette.current
    val c = color ?: palette.secondary
    Box(
        modifier.size(size).clip(CircleShape).background(c.copy(alpha = if (color != null) 0.2f else 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        PendingIndicator(size * 0.55f) { MdiIcon(Icons.mdiName(icon, entity), c, size * 0.58f) }
    }
}

/**
 * Tile and every mushroom / bubble card that maps to it (iOS `TileCard`): icon, name, secondary line, optional
 * `features` (sliders). With features, the first slider also reacts to a hold-and-drag anywhere on the card.
 */
@Composable
fun TileCard(config: JSON) {
    val store = LocalStore.current
    val id = config["entity"].string
    val e: Entity? = id?.let { entityState(it).value }
    val configColor = config["color"].string ?: config["icon_color"].string
    val stateColor = e?.let { Format.stateColor(it, configColor) }
    val tint = if (e != null && Format.tintsCard(e)) stateColor?.color else null
    val vertical = TileLogic.vertical(config)
    val pluginHost = com.istvanmakary.homatic.ui.plugins.rememberPluginHost()
    val installed by pluginHost.installedFlow.collectAsState()
    val features = if (e != null) remember(config, e, installed) {
        TileFeatures.list(config, e) { t -> pluginHost.status(t, com.istvanmakary.homatic.plugins.install.PluginMount.feature) is com.istvanmakary.homatic.plugins.host.PluginHost.CardStatus.Installed }
    } else emptyList()
    val inline = TileLogic.inline(config)
    val sliderColor = (stateColor ?: configColor?.let(Format::namedColor) ?: e?.let(Format::domainColorWhenOn))?.color ?: Theme.accent
    val source = remember(config, id) { Actions.sourceKey(config, id) }

    if (features.isEmpty() || e == null) {
        // On / off things toggle on tap (hold = details); locks, covers, gates keep more-info so a stray tap opens nothing.
        val tapToggles = e != null && e.domain in listOf("light", "switch", "input_boolean", "fan")
        ActionArea(config, id, Modifier.fillMaxWidth().glass(LocalPalette.current, tint = tint), if (tapToggles) "toggle" else "more-info") {
            Box(Modifier.padding(10.dp), contentAlignment = Alignment.Center) { TileHeader(config, e, id, stateColor?.color, vertical, null, source) } // centred in a square cell
        }
        return
    }

    val ctx = LocalDashboard.current
    val haptics = LocalHapticFeedback.current
    val slider = rememberSliderState()
    val slow by store.slow.collectAsState()
    var cardWidth by remember { mutableStateOf(1) }
    /** The latest state for the gesture handlers below (they outlive recompositions). */
    val live by rememberUpdatedState(e)
    var holdStart by remember { mutableStateOf<Double?>(null) }
    var holdMoved by remember { mutableStateOf(false) }
    var suppressTapUntil by remember { mutableStateOf(0L) }
    val scale by animateFloatAsState(if (holdStart != null) 0.97f else 1f, label = "hold")
    val icon = config["icon"].string
    CompositionLocalProvider(LocalActionPending provides (source in slow)) {
        TintedCard(
            tint,
            Modifier
                .scale(scale)
                .onSizeChanged { cardWidth = maxOf(it.width, 1) }
                // Tap anywhere but the slider: tap_action (lights default to toggle).
                .pointerInput(config, id, e.domain) {
                    detectTapGestures(onTap = {
                        if (System.currentTimeMillis() < suppressTapUntil) return@detectTapGestures
                        runAction(config["tap_action"], if (e.domain == "light") "toggle" else "more-info", id, icon, source, store, ctx)
                    })
                }
                // Hold, then slide left / right anywhere on the card: adjusts the first slider. Hold without moving: hold_action.
                .pointerInput(config, id, e.isUnavailable) {
                    // Keyed without the state: a restart mid-drag (each live update changes `e`) cancelled the gesture and let the page scroll.
                    val spec = SliderSpec.of(features[0]) ?: return@pointerInput
                    var dx = 0f
                    val send: (Double) -> Unit = { v -> spec.write(live, v).let { store.callService(it.domain, it.service, it.entityID, it.data) } }
                    detectDragGesturesAfterLongPress(
                        onDragStart = {
                            dx = 0f
                            if (live.isUnavailable) return@detectDragGesturesAfterLongPress
                            holdStart = slider.model.value(spec.read(live))
                            holdMoved = false
                            slider.model.adjusting = true
                            slider.touch()
                            haptics.dragStart()
                        },
                        onDrag = { change, d ->
                            change.consume()
                            dx += d.x
                            val start = holdStart ?: return@detectDragGesturesAfterLongPress
                            if (!holdMoved && kotlin.math.abs(dx) < 6 * density) return@detectDragGesturesAfterLongPress
                            holdMoved = true
                            slider.model.set(start + dx / cardWidth)
                            if (spec.live) slider.model.sendLive(send = send)
                            slider.touch()
                        },
                        onDragEnd = {
                            // Unavailable: no slider and the hold does nothing (iOS `HoldDragGesture` returns early).
                            if (holdStart == null) return@detectDragGesturesAfterLongPress
                            holdStart = null
                            slider.model.adjusting = false
                            suppressTapUntil = System.currentTimeMillis() + 400
                            if (holdMoved) slider.model.commit(send = send)
                            else runAction(config["hold_action"], "more-info", live.id, icon, source, store, ctx)
                            slider.touch()
                        },
                        onDragCancel = {
                            if (holdStart == null) return@detectDragGesturesAfterLongPress
                            holdStart = null
                            slider.model.adjusting = false
                            suppressTapUntil = System.currentTimeMillis() + 400
                            if (holdMoved) slider.model.commit(send = send)
                            slider.touch()
                        },
                    )
                },
        ) {
            if (inline) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f, fill = false)) { TileHeader(config, e, id, stateColor?.color, false, slider, source) }
                    TileFeatureView(features[0], e, sliderColor, slider, Modifier.weight(1f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TileHeader(config, e, id, stateColor?.color, vertical, slider, source)
                    features.forEachIndexed { i, f -> TileFeatureView(f, e, sliderColor, if (i == 0) slider else null) }
                }
            }
        }
    }
}

@Composable
private fun TileHeader(config: JSON, e: Entity?, id: String?, color: Color?, vertical: Boolean, slider: SliderState?, source: String) {
    val store = LocalStore.current
    val ctx = LocalDashboard.current
    val palette = LocalPalette.current
    val iconName = config["icon"].string
    val local = slider?.read { local }
    val showValue = slider?.read { adjusting || steppers } == true
    val icon: @Composable () -> Unit = {
        if (TileLogic.showsIcon(config)) {
            val disc = Modifier.alpha(if (e?.isUnavailable == true) 0.5f else 1f)
            // A card with its own tap_action (and no icon_tap_action): the icon is just part of the card, so it runs
            // tap_action with its confirmation - door / gate tiles must never open from an unconfirmed icon tap.
            if (config["icon_tap_action"] == null && config["tap_action"] != null) {
                TileIcon(iconName, e, color, disc)
            } else {
                TileIcon(
                    iconName, e, color,
                    disc.clickable(role = androidx.compose.ui.semantics.Role.Button) {
                        val def = e?.let { if (Actions.isToggleable(it.domain)) "toggle" else "more-info" } ?: "none"
                        runAction(config["icon_tap_action"], def, id, iconName, source, store, ctx)
                    },
                )
            }
        }
    }
    val texts: @Composable (Alignment.Horizontal) -> Unit = { align ->
        Column(horizontalAlignment = align, verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                config["name"].string ?: e?.name ?: "", style = Typo.tileName, color = palette.primary,
                maxLines = if (vertical) 2 else 1, overflow = TextOverflow.Ellipsis,
                textAlign = if (vertical) TextAlign.Center else TextAlign.Start,
            )
            if (local != null && showValue) {
                Text(TileLogic.percentText(local), style = Typo.tileValue, color = palette.secondary)
            } else if (e != null && TileLogic.showsSecondary(config)) {
                Text(TileLogic.secondary(config, e), style = Typo.tileValue, color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (vertical) {
        Column(Modifier.fillMaxWidth().defaultMinSize(minHeight = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            icon(); texts(Alignment.CenterHorizontally)
        }
    } else {
        Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 40.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            icon()
            Box(Modifier.weight(1f)) { texts(Alignment.Start) }
        }
    }
}
