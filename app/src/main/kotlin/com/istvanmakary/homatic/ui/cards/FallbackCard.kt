package com.istvanmakary.homatic.ui.cards

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.core.cards.CardFallback
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

/**
 * What a card nothing can draw (no native view, no plugin) is shown as instead of a hole (iOS `FallbackCard`): its one
 * main entity as the native card that fits its domain, several entities as an entities card, none as a small tile.
 * Under it a line says it's simplified, with "Request". `needsUpdate`: already ported, but this app is too old for it.
 */
@Composable
fun FallbackCard(type: String, config: JSON, modifier: Modifier = Modifier, needsUpdate: Boolean = false) {
    val store = LocalStore.current
    val palette = LocalPalette.current
    // Follow every id the config could mean, so the plan updates when the states arrive.
    val candidates = remember(config) { CardFallback.entities(config) { true }.map { it.first } }
    val flow = remember(store, candidates) { if (candidates.isEmpty()) flowOf(Unit) else combine(candidates.map { store.entity(it).flow }) { } }
    flow.collectAsState(Unit).value
    when (val plan = CardFallback.plan(config) { store.entity(it).value }) {
        is CardFallback.Plan.Card, is CardFallback.Plan.Entities -> Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CardView(if (plan is CardFallback.Plan.Card) plan.config else (plan as CardFallback.Plan.Entities).config)
            Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MdiIcon("mdi:select", palette.secondary, 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (needsUpdate) tr("Simplified view · needs a newer app") else tr("Simplified view · %@", type.removePrefix("custom:")),
                        style = Typo.caption, color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!needsUpdate) RequestButton(type)
            }
        }
        CardFallback.Plan.None -> Card(modifier) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MdiIcon("mdi:puzzle-outline", palette.secondary)
                    Spacer(Modifier.width(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(config["name"].string ?: config["title"].string ?: CardFallback.title(type), style = Typo.tileName, color = palette.primary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (needsUpdate) tr("Needs a newer version of the app") else tr("Not available in Homatic yet"),
                            style = Typo.caption, color = palette.secondary, maxLines = 2)
                    }
                }
                if (!needsUpdate) RequestButton(type)
            }
        }
    }
}

/** "Request": the exact card type goes to telemetry, once per type (remembered). */
@Composable
private fun RequestButton(type: String) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    var requested by remember(type) { mutableStateOf(type in prefs.getStringSet(KEY, emptySet()).orEmpty()) }
    FilledTonalButton(
        onClick = {
            // The user asked for it: the exact card type goes out (passive usage only sends known names).
            Telemetry.signal("Dashboard.cardRequested", mapOf("cardType" to type))
            prefs.edit().putStringSet(KEY, prefs.getStringSet(KEY, emptySet()).orEmpty() + type).apply()
            requested = true
        },
        enabled = !requested,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
        modifier = Modifier.heightIn(min = 32.dp),
    ) {
        MdiIcon(if (requested) "mdi:check" else "mdi:hand-back-right-outline", LocalPalette.current.secondary, 16.dp)
        Spacer(Modifier.width(6.dp))
        Text(if (requested) tr("Requested") else tr("Request"), style = Typo.caption)
    }
}

private const val KEY = "requested_card_types"
