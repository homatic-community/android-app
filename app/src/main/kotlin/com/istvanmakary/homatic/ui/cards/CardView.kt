package com.istvanmakary.homatic.ui.cards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.glass
import com.istvanmakary.homatic.ui.visibleWhen

/** Renders one card config (already known to be of its type). */
typealias CardRenderer = @Composable (config: JSON) -> Unit

/**
 * Card types with a native implementation, by group – one map per iOS card file, so each port fills its own file.
 * [CardSupport.nativeTypes] is derived from these, so the dashboard compatibility count can't drift from [CardView].
 */
object CardRegistry {
    val renderers: Map<String, CardRenderer> by lazy {
        LayoutCards.renderers + EntityCards.renderers + InfoCards.renderers + ListCards.renderers + TemplateCards.renderers +
            MarkdownCards.renderers + DialCards.renderers + GraphCards.renderers + EnergyCards.renderers +
            PictureCards.renderers + CustomCards.renderers
    }
}

object CardSupport {
    val nativeTypes: Set<String> get() = CardRegistry.renderers.keys
}

/** Dispatches a Lovelace card config to its native implementation (iOS `CardView`). */
@Composable
fun CardView(config: JSON, modifier: Modifier = Modifier) {
    if (!visibleWhen(config["visibility"])) return
    val type = config["type"].string ?: ""
    val r = CardRegistry.renderers[type]
    // No native view: an installed community plugin's card, the Install offer, or the plain placeholder (iOS default branch).
    // propagateMinConstraints: a fixed row/cell height (grid rows, square cells) reaches the card surface so it fills the
    // cell. Only a *fixed* height is propagated; a loose minimum from some container never inflates a card.
    if (r != null) androidx.compose.foundation.layout.Box(
        modifier.layout { m, c ->
            val p = m.measure(if (c.minHeight == c.maxHeight) c else c.copy(minHeight = 0))
            layout(p.width, p.height) { p.place(0, 0) }
        },
        propagateMinConstraints = true,
    ) { r(config) } else com.istvanmakary.homatic.ui.plugins.PluginOrPlaceholderCard(config, modifier)
}

/**
 * The card surface: padding inside a translucent rounded panel (iOS `.card()`); fills the width. Cards never get
 * shorter than their content (iOS 15b8053): Compose measures content height, so a squeezed parent grows the card.
 */
@Composable
fun Card(modifier: Modifier = Modifier, padding: Dp = 12.dp, content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalPalette.current
    Column(modifier.fillMaxWidth().glass(palette).padding(padding), content = content)
}

/** Shown for card types without a native implementation (or a plugin not installed). */
@Composable
fun PlaceholderCard(type: String, note: String? = null, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    Card(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("mdi:puzzle-outline", palette.secondary)
            Spacer(Modifier.width(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(type.removePrefix("custom:"), style = Typo.rowValue, color = palette.primary)
                Text(note ?: tr("This card isn't implemented natively yet"), style = Typo.caption, color = palette.secondary)
            }
        }
    }
}

/** `entities:` lists come as strings or {entity, name} objects. */
fun entityList(j: JSON?): List<Pair<String, String?>> = j.array.orEmpty().mapNotNull { e ->
    e.string?.let { return@mapNotNull it to null }
    e["entity"].string?.let { it to e["name"].string }
}
