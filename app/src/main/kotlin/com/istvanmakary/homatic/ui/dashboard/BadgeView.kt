package com.istvanmakary.homatic.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.ui.cards.ActionArea
import com.istvanmakary.homatic.ui.cards.PendingIndicator
import com.istvanmakary.homatic.ui.entityState
import com.istvanmakary.homatic.ui.images.HAImage
import com.istvanmakary.homatic.ui.icons.EntityIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.color
import com.istvanmakary.homatic.ui.theme.glass
import com.istvanmakary.homatic.ui.visibleWhen

/** The view's badges, wrapping (iOS `FlowLayout`, 6 pt apart). */
@Composable
fun Badges(list: List<JSON>) {
    if (list.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        list.forEach { b -> BadgeView(b.string?.let { jsonOf("type" to "entity", "entity" to it) } ?: b) }
    }
}

/** An entity badge: icon (or entity picture), optional name, state; tap / hold actions, pending spinner (iOS `BadgeView`). */
@Composable
fun BadgeView(config: JSON) {
    if (!visibleWhen(config["visibility"])) return
    val id = config["entity"].string ?: return
    val e by entityState(id)
    val palette = LocalPalette.current
    val color = Format.badgeColor(e, config["color"].string)?.color
    val tint = color ?: palette.secondary
    val showName = config["show_name"].bool == true
    val showState = config["show_state"].bool != false
    val picture = if (config["show_entity_picture"].bool == true) e.attributes["entity_picture"].string else null
    // Tap / hold like every card (default more-info); the ripple stays inside the capsule.
    ActionArea(config, id, Modifier.height(Theme.badgeHeight).glass(palette, CircleShape).clip(CircleShape)) {
        Row(
            Modifier.fillMaxHeight().padding(start = 6.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (picture != null) {
                HAImage(picture, Modifier.size(28.dp).clip(CircleShape), diskCache = true,
                    placeholder = { Box(Modifier.fillMaxSize().background(tint.copy(alpha = 0.15f))) })
            } else if (config["show_icon"].bool != false) {
                Box(Modifier.size(28.dp).background(tint.copy(alpha = if (color != null) 0.2f else 0.1f), CircleShape), contentAlignment = Alignment.Center) {
                    PendingIndicator(16.dp) { EntityIcon(config["icon"].string, e, tint, size = 16.dp) }
                }
            }
            Column {
                if (showName) Text(config["name"].string ?: e.name, style = if (showState) Typo.badgeLabel else Typo.badgeValue,
                    color = if (showState) palette.secondary else palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (showState) Text(stateText(e, config), style = Typo.badgeValue, color = palette.primary, maxLines = 1)
            }
        }
    }
}

private fun stateText(e: Entity, config: JSON): String {
    val sc = config["state_content"]
    val keys = sc.array?.mapNotNull { it.string } ?: listOfNotNull(sc.string)
    if (keys.isEmpty() || e.isUnavailable) return Format.stateText(e)
    return keys.mapNotNull { Format.attributeText(e, it) }.joinToString(" · ")
}

private operator fun <T> androidx.compose.runtime.State<T>.getValue(t: Any?, p: kotlin.reflect.KProperty<*>): T = value
