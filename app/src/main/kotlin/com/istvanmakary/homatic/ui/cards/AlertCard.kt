package com.istvanmakary.homatic.ui.cards

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.cards.AlertLogic
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStillFrames
import com.istvanmakary.homatic.ui.entityState
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.color
import com.istvanmakary.homatic.ui.theme.glass

/** The alert card (iOS AlertCard.swift). */
object AlertCards {
    val renderers: Map<String, CardRenderer> = mapOf("alert" to { c -> AlertCard(c) })
}

/**
 * alert: a tile for an alarm / binary sensor / cover / lock that fills with a colour while it's in an alert state
 * (triggered, on, open, unlocked / jammed), optionally pulsing – like HA's hui-alert-card.
 */
@Composable
private fun AlertCard(config: JSON) {
    val palette = LocalPalette.current
    val id = config["entity"].string ?: ""
    if (id.substringBefore('.') !in AlertLogic.domains) {
        Card { Text(tr("Specify an entity from within the %@ domains", AlertLogic.domains.joinToString(", ")), style = Typo.caption, color = palette.secondary) }
        return
    }
    val e = entityState(id).value
    val active = AlertLogic.isActive(e)
    val fill = AlertLogic.color(config[if (active) "alert_color" else "clear_color"].string ?: if (active) "state" else "none", e)?.color
    val iconColor = (if (active) fill else null) ?: Format.domainColor(e)?.color
    // Android's "remove animations" setting: no pulsing, a steady fill.
    val reduceMotion = android.provider.Settings.Global.getFloat(LocalContext.current.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    val pulse = active && config["pulse"].bool == true && !reduceMotion && !LocalStillFrames.current
    val vertical = config["vertical"].bool == true
    val opacity = if (pulse) {
        val t by rememberInfiniteTransition(label = "alert").animateFloat(0f, 0.3f, infiniteRepeatable(tween(1000), RepeatMode.Reverse), label = "pulse")
        t
    } else 0.3f
    ActionArea(config, id, Modifier.fillMaxWidth().glass(palette).then(if (fill != null) Modifier.background(fill.copy(alpha = opacity), Theme.cardShape) else Modifier)) {
        Box(Modifier.padding(10.dp), contentAlignment = Alignment.Center) {
            val texts: @Composable (Alignment.Horizontal) -> Unit = { align ->
                Column(horizontalAlignment = align, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(config["name"].string ?: e.name, style = Typo.tileName, color = palette.primary,
                        maxLines = if (vertical) 2 else 1, overflow = TextOverflow.Ellipsis, textAlign = if (vertical) TextAlign.Center else TextAlign.Start)
                    // HA: "Open · 5 min ago".
                    if (config["hide_state"].bool != true) {
                        Text("${Format.stateText(e)} · ${Format.relative(e.lastChanged)}", style = Typo.tileValue, color = palette.secondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            val icon = Modifier.alpha(if (e.isUnavailable) 0.5f else 1f)
            if (vertical) {
                Column(Modifier.fillMaxWidth().defaultMinSize(minHeight = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TileIcon(config["icon"].string, e, iconColor, icon); texts(Alignment.CenterHorizontally)
                }
            } else {
                Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 40.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    TileIcon(config["icon"].string, e, iconColor, icon)
                    Box(Modifier.weight(1f)) { texts(Alignment.Start) }
                }
            }
        }
    }
}
