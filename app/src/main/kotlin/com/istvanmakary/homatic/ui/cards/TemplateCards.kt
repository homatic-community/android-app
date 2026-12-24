package com.istvanmakary.homatic.ui.cards

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.cards.TemplateLogic
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.format.Icons
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.ui.entityState
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.color
import com.istvanmakary.homatic.ui.theme.glass
import com.istvanmakary.homatic.ui.visibleWhen

/** Template-driven cards (iOS `TemplateCards.swift`): mushroom template / chips and auto-entities. */
object TemplateCards {
    val renderers: Map<String, CardRenderer> = mapOf(
        "custom:mushroom-template-card" to { c -> TemplateTileCard(c) },
        "custom:mushroom-legacy-template-card" to { c -> TemplateTileCard(c) },
        "custom:mushroom-chips-card" to { c -> ChipsCard(c) },
        "custom:auto-entities" to { c -> AutoEntitiesCard(c) },
    )
}

/** Mushroom template card: primary / secondary / icon / icon_color are Jinja templates. */
@Composable
private fun TemplateTileCard(config: JSON) {
    val palette = LocalPalette.current
    val id = config["entity"].string
    val vars = remember(id) { TemplateLogic.variables(id) }
    val primary = rememberTemplate(config["primary"].string ?: config["content"].string ?: "", vars)
    val secondary = rememberTemplate(config["secondary"].string ?: "", vars)
    val icon = rememberTemplate(config["icon"].string, vars)
    val color = rememberTemplate(config["icon_color"].string, vars)
    val entity = id?.let { entityState(it).value }
    val iconName = icon.stringValue ?: config["icon"].string
    val named = (color.stringValue ?: config["icon_color"].string)?.let(Format::namedColor)?.color
    val tint = named ?: palette.secondary
    val vertical = config["layout"].string == "vertical"
    val texts: @Composable () -> Unit = {
        Column(horizontalAlignment = if (vertical) Alignment.CenterHorizontally else Alignment.Start, verticalArrangement = Arrangement.spacedBy(1.dp)) {
            val p = primary.text
            if (p.isNotEmpty()) Text(p, style = Typo.tileName, color = palette.primary, maxLines = if (vertical) 2 else 1, overflow = TextOverflow.Ellipsis,
                textAlign = if (vertical) TextAlign.Center else TextAlign.Start)
            val s = secondary.text
            if (s.isNotEmpty()) Text(s, style = Typo.tileValue, color = palette.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = if (vertical) TextAlign.Center else TextAlign.Start)
        }
    }
    ActionArea(config, id) {
        val surface = Modifier.fillMaxWidth().then(if (vertical) Modifier.fillMaxHeight() else Modifier).heightIn(min = 40.dp)
            .glass(palette, tint = named).padding(10.dp)
        if (vertical) {
            Column(surface, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
                GlyphCircle(Icons.mdiName(iconName, entity), tint, filled = named != null)
                texts()
            }
        } else {
            Row(surface, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlyphCircle(Icons.mdiName(iconName, entity), tint, filled = named != null)
                texts()
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Mushroom chips: small capsules (entity / template chips). */
@Composable
private fun ChipsCard(config: JSON) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        config["chips"].array.orEmpty().forEach { Chip(it) }
    }
}

@Composable
private fun Chip(config: JSON) {
    when (config["type"].string ?: "entity") {
        "conditional" -> if (visibleWhen(config["conditions"])) config["chip"]?.let { Chip(it) }
        "template" -> TemplateText(config["content"].string ?: "", config["entity"].string) { text ->
            ChipCapsule(config, Icons.mdiName(config["icon"].string, null), text)
        }
        else -> config["entity"].string?.let { id ->
            val e = entityState(id).value
            ChipCapsule(config, Icons.mdiName(config["icon"].string, e), Format.stateText(e))
        }
    }
}

@Composable
private fun ChipCapsule(config: JSON, icon: String, text: String) {
    val palette = LocalPalette.current
    ActionArea(config, config["entity"].string) {
        Row(Modifier.glass(palette, CircleShape).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            PendingIndicator(14.dp) { MdiIcon(icon, palette.primary, 14.dp) }
            if (text.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text(text, style = Typo.badgeValue, color = palette.primary, maxLines = 1)
            }
        }
    }
}

/** auto-entities: the filter template is evaluated by HA, the result is rendered natively. */
@Composable
private fun AutoEntitiesCard(config: JSON) {
    val result = rememberTemplate(config["filter"]["template"].string)
    val items = TemplateLogic.autoEntitiesItems(config, result.value)
    if (items.isEmpty() && config["show_empty"].bool == false) return
    val wrapped = TemplateLogic.wrapperConfig(config, items)
    if (wrapped != null) CardView(wrapped)
    else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { items.forEach { CardView(it) } }
}
