package com.istvanmakary.homatic.ui.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.charts.LightDial
import com.istvanmakary.homatic.core.charts.TargetDial
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.format.HAColor
import com.istvanmakary.homatic.core.format.Icons
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.ui.LocalActionPending
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.entityState
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.color
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

/** Dial cards (iOS `DialCards.swift`): light (brightness ring), thermostat and humidifier (target ring). The ring is [DialRing]. */
object DialCards {
    val renderers: Map<String, CardRenderer> = mapOf(
        "light" to { c -> LightCard(c) },
        "thermostat" to { c -> TargetDialCard(c, TargetDial(TargetDial.Kind.CLIMATE)) },
        "humidifier" to { c -> TargetDialCard(c, TargetDial(TargetDial.Kind.HUMIDIFIER)) },
    )
}

/** Gives the subtree the card's pending state (iOS `.actionPending(id)`) without an [ActionArea]. */
@Composable
private fun ActionPending(id: String, content: @Composable () -> Unit) {
    val slow by LocalStore.current.slow.collectAsState()
    CompositionLocalProvider(LocalActionPending provides (id in slow), content = content)
}

/** light card: brightness ring, tap the middle to toggle. */
@Composable
private fun LightCard(config: JSON) {
    val palette = LocalPalette.current
    val store = LocalStore.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val id = config["entity"].string ?: ""
    val e by entityState(id)
    var local by remember { mutableStateOf<Double?>(null) }
    var release by remember { mutableStateOf<Job?>(null) }
    val on = e.state == "on"
    val dimmable = LightDial.dimmable(e)
    val brightness = LightDial.brightness(e, local)
    val color = Format.stateColor(e, config["color"].string)?.color ?: HAColor.amber.color
    val tint = if (on) color else palette.secondary
    Card(padding = 16.dp) {
        ActionPending(id) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DialRing(
                    brightness, tint, Modifier.padding(top = 10.dp).widthIn(max = 190.dp).fillMaxWidth(),
                    enabled = dimmable && !e.isUnavailable,
                    onChange = { local = LightDial.held(it) },
                    onEnd = { v ->
                        local = LightDial.held(v)
                        store.perform("light", "turn_on", id, mapOf("brightness_pct" to JsonPrimitive(LightDial.brightnessPct(v))))
                        release?.cancel()
                        release = scope.launch { delay(2000); local = null }
                    },
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) {
                            store.toggle(e); haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }) { InfoIconBadge(Icons.mdiName(config["icon"].string, e), tint, 52.dp, on) }
                        Text(
                            if (on && dimmable) LightDial.percentText(brightness) else Format.stateText(e),
                            style = Typo.bigValue, color = palette.primary,
                        )
                    }
                }
                Text(config["name"].string ?: e.name, style = Typo.tileName, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** thermostat / humidifier card: target on the ring, minus / mode / plus below; changes are debounced like `TargetStepper`. */
@Composable
private fun TargetDialCard(config: JSON, dial: TargetDial) {
    val palette = LocalPalette.current
    val store = LocalStore.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val id = config["entity"].string ?: ""
    val e by entityState(id)
    var target by remember { mutableStateOf<Double?>(null) }
    var sendJob by remember { mutableStateOf<Job?>(null) }
    val climate = dial.kind == TargetDial.Kind.CLIMATE
    val r = dial.range(e)
    val set = target ?: dial.targetValue(e)
    val current = dial.currentValue(e)
    val off = dial.isOff(e)
    val color = if (off) palette.secondary else Color(dial.accent(e))

    fun change(v: Double) {
        target = v
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        sendJob?.cancel()
        sendJob = scope.launch {
            delay((TargetDial.SEND_DELAY * 1000).toLong())
            val (domain, service) = dial.service()
            store.perform(domain, service, id, mapOf(dial.serviceKey() to JsonPrimitive(v)))
            delay((TargetDial.HOLD_AFTER_SEND * 1000).toLong())
            target = null
        }
    }

    Card(padding = 16.dp) {
        ActionPending(id) {
            // Tap does nothing (the ring and buttons are the controls); hold opens more-info.
            ActionArea(jsonOf("tap_action" to jsonOf("action" to "none")), id, defaultTap = "none") {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(config["name"].string ?: e.name, style = Typo.tileName, color = palette.primary, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp, bottom = 14.dp))
                    SteppedDialRing(
                        value = if (off) null else set, range = r.closed, step = r.step, color = color,
                        modifier = Modifier.widthIn(max = 200.dp).fillMaxWidth(),
                        enabled = !off,
                        onChange = { target = it },
                        onCommit = { change(it) },
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (!e.isUnavailable) Text(dial.actionText(e, Format::stateWord), style = Typo.caption, color = palette.secondary)
                            if (set != null && !off) {
                                Text(dial.format(set, r.step) + dial.unit, color = palette.primary, textAlign = TextAlign.Center,
                                    style = Typo.bigValue.copy(fontSize = 34.sp, lineHeight = 40.sp))
                            } else {
                                Text(Format.stateText(e), color = palette.primary, textAlign = TextAlign.Center,
                                    style = Typo.bigValue.copy(fontSize = 28.sp, lineHeight = 34.sp, fontFeatureSettings = null))
                            }
                            if (current != null) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    MdiIcon(if (climate) "mdi:thermometer" else "mdi:water-percent", palette.secondary, 14.dp)
                                    Text(dial.format(current, 0.1) + dial.unit, style = Typo.caption, color = palette.secondary)
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                        StepButton("mdi:minus", palette.primary, !off && set != null) { set?.let { change(dial.stepDown(it, r)) } }
                        if (climate) HvacModeButton(e) else PowerButton(e)
                        StepButton("mdi:plus", palette.primary, !off && set != null) { set?.let { change(dial.stepUp(it, r)) } }
                    }
                }
            }
        }
    }
}

/** A 44 dp glass circle (iOS `glassBackground(Circle(), interactive: true)`). */
@Composable
private fun CircleButton(enabled: Boolean = true, onClick: () -> Unit, content: @Composable () -> Unit) {
    val palette = LocalPalette.current
    Box(
        Modifier.size(44.dp).alpha(if (enabled) 1f else 0.4f).clip(CircleShape).background(palette.cardFill)
            .clickable(enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun StepButton(icon: String, tint: Color, enabled: Boolean, onClick: () -> Unit) =
    CircleButton(enabled, onClick) { MdiIcon(icon, tint, 24.dp) }

/** Climate: HVAC mode menu. */
@Composable
private fun HvacModeButton(e: Entity) {
    val palette = LocalPalette.current
    val store = LocalStore.current
    var open by remember { mutableStateOf(false) }
    val modes = e.attributes["hvac_modes"].array.orEmpty().mapNotNull { it.string }
    Box {
        CircleButton(modes.isNotEmpty(), { open = true }) { MdiIcon(modeIcon(e.state), Theme.accent, 24.dp) }
        DropdownMenu(open, { open = false }) {
            modes.forEach { m ->
                DropdownMenuItem(
                    text = { Text(Format.stateWord(m), style = Typo.rowName, color = palette.primary) },
                    onClick = { open = false; store.perform("climate", "set_hvac_mode", e.id, mapOf("hvac_mode" to JsonPrimitive(m))) },
                )
            }
        }
    }
}

/** Humidifier: on / off. */
@Composable
private fun PowerButton(e: Entity) {
    val store = LocalStore.current
    val haptics = LocalHapticFeedback.current
    CircleButton(onClick = { store.toggle(e); haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }) {
        MdiIcon("mdi:power", if (e.state == "on") HAColor.lightBlue.color else LocalPalette.current.secondary, 24.dp)
    }
}

private fun modeIcon(mode: String): String = when (mode) {
    "heat" -> "mdi:fire"
    "cool" -> "mdi:snowflake"
    "heat_cool", "auto" -> "mdi:thermostat-auto"
    "dry" -> "mdi:water-percent"
    "fan_only" -> "mdi:fan"
    else -> "mdi:power"
}
