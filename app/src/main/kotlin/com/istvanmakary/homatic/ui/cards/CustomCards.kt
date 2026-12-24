package com.istvanmakary.homatic.ui.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.cards.CustomCardsLogic
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.lovelace.Actions
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.entityState
import com.istvanmakary.homatic.ui.icons.EntityIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.color
import com.istvanmakary.homatic.ui.theme.glass

/** Custom (HACS) cards with a native stand-in (iOS `InfoCards.swift`): button-card, mini-graph-card, layout-card. */
object CustomCards {
    val renderers: Map<String, CardRenderer> = mapOf(
        "custom:button-card" to { c -> CustomButtonCard(c) },
        "custom:mini-graph-card" to { c -> MiniGraphCard(c) },
        "custom:layout-card" to { c -> LayoutCard(c) },
    )
}

/** custom:layout-card: its cards stacked (masonry / vertical), side by side (horizontal) or in a grid. */
@Composable
private fun LayoutCard(config: JSON) {
    val cards = config["cards"].array.orEmpty()
    when (CustomCardsLogic.layout(config)) {
        CustomCardsLogic.Layout.Horizontal ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                cards.forEach { CardView(it, Modifier.weight(1f)) }
            }
        CustomCardsLogic.Layout.Grid -> CardView(
            jsonOf("type" to "grid", "columns" to CustomCardsLogic.gridColumns(config), "square" to false, "cards" to cards),
        )
        CustomCardsLogic.Layout.Vertical ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { cards.forEach { CardView(it) } }
    }
}

/** custom:button-card: icon, name, state, label; per-state overrides from `state:`. JS templates (`[[[ … ]]]`) are skipped. */
@Composable
private fun CustomButtonCard(config: JSON) {
    val palette = LocalPalette.current
    val id = config["entity"].string
    val e = id?.let { entityState(it).value }
    val over = e?.let { CustomCardsLogic.stateOverride(config, it) }
    val icon = CustomCardsLogic.text(over["icon"]) ?: CustomCardsLogic.text(config["icon"])
    val name = CustomCardsLogic.text(over["name"]) ?: CustomCardsLogic.text(config["name"]) ?: e?.name ?: ""
    val colorName = CustomCardsLogic.text(over["color"]) ?: CustomCardsLogic.text(config["color"])
    val color: Color? = colorName?.takeIf { it != "auto" }?.let(Format::namedColor)?.color ?: e?.let { Format.stateColor(it) }?.color
    val cardTint = CustomCardsLogic.tintsCardSurface(config)
    val tint = if (cardTint || (e != null && Format.tintsCard(e))) color else null
    val default = e?.let { if (Actions.isToggleable(it.domain)) "toggle" else "more-info" } ?: "none"
    ActionArea(config, id, Modifier.fillMaxWidth().glass(palette, tint = tint), default) {
        Column(
            Modifier.fillMaxWidth().defaultMinSize(minHeight = 60.dp).padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            if (config["show_icon"].bool != false) {
                Box(Modifier.height(34.dp), contentAlignment = Alignment.Center) {
                    PendingIndicator(30.dp) {
                        EntityIcon(icon, e, if (cardTint) palette.primary else (color ?: palette.secondary), 30.dp)
                    }
                }
            }
            if (config["show_name"].bool != false) {
                Text(name, style = Typo.caption, color = palette.primary, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
            if (config["show_state"].bool == true && e != null) {
                Text(Format.stateText(e), style = Typo.caption, color = palette.secondary)
            }
            if (config["show_label"].bool == true) {
                CustomCardsLogic.text(config["label"])?.let { Text(it, style = Typo.caption, color = palette.secondary) }
            }
        }
    }
}

/** custom:mini-graph-card: icon, name, state of the first entity and a sparkline per entity; legend when several. */
@Composable
private fun MiniGraphCard(config: JSON) {
    val palette = LocalPalette.current
    val store = LocalStore.current
    val items = entityList(config["entities"] ?: config["entity"]?.let { com.istvanmakary.homatic.core.json(listOf(it)) })
    val colors = CustomCardsLogic.miniGraphColors(config, items.size).map { Color(it) }
    val first = items.firstOrNull()?.first?.let { entityState(it).value }
    Card {
        ActionArea(config, items.firstOrNull()?.first) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (CustomCardsLogic.shows(config, "icon")) EntityIcon(config["icon"].string, first, palette.secondary, 16.dp)
                    if (CustomCardsLogic.shows(config, "name")) {
                        Text(config["name"].string ?: items.firstOrNull()?.second ?: first?.name ?: "", style = Typo.tileName,
                            color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (CustomCardsLogic.shows(config, "state") && first != null) {
                    Text(Format.stateText(first), style = Typo.bigValue, color = palette.primary)
                }
                if (CustomCardsLogic.showsGraph(config)) {
                    // Runs out to the card's edges (iOS `.padding(.horizontal, -12).padding(.bottom, -12)`).
                    SparkChartView(
                        items.mapIndexed { i, it -> it.first to colors[i] }, config["hours_to_show"].double ?: 24.0,
                        Modifier.bleed12(), fill = CustomCardsLogic.shows(config, "fill"),
                        height = (config["height"].double?.let { it * 0.6 } ?: 70.0).dp,
                    )
                }
                if (items.size > 1 && CustomCardsLogic.shows(config, "legend")) {
                    Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        items.forEachIndexed { i, it ->
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(8.dp).background(colors[i], CircleShape))
                                Text(it.second ?: store.entity(it.first).value.name, style = Typo.caption, color = palette.secondary, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Grows the child 12 dp past the card padding on the left, right and bottom. */
private fun Modifier.bleed12(): Modifier = this.then(
    Modifier.layout { m, c ->
        val pad = 12.dp.roundToPx()
        val p = m.measure(Constraints.fixedWidth(c.maxWidth + 2 * pad).copy(minHeight = 0, maxHeight = c.maxHeight))
        layout(c.maxWidth, maxOf(0, p.height - pad)) { p.place(-pad, 0) }
    },
)
