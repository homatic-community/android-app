package com.istvanmakary.homatic.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.exposure.WidgetEntityState
import com.istvanmakary.homatic.core.exposure.WidgetItem
import com.istvanmakary.homatic.core.exposure.WidgetSize
import com.istvanmakary.homatic.core.exposure.WidgetStatus
import com.istvanmakary.homatic.core.format.EntityActivityState
import com.istvanmakary.homatic.core.format.Icons
import com.istvanmakary.homatic.widgets.FollowPreview
import com.istvanmakary.homatic.widgets.StatePreview
import com.istvanmakary.homatic.widgets.StatesPreview
import com.istvanmakary.homatic.widgets.SwitchesPreview

/**
 * The iOS `widget` stories (HANative/Gallery/WidgetStories.swift) on Android. The iOS export only carries the story
 * id and its states, so the widget kind, sizes, entities and status are listed here per id. Glance widgets are
 * RemoteViews and can't be drawn by Roborazzi: the shots show `widgets/WidgetPreview.kt`, the plain-Compose twin of the
 * layouts. iOS lock-screen widgets have no Android counterpart: those stories show the small and medium widget.
 */
private data class WidgetSpec(
    val content: String,
    val sizes: List<WidgetSize> = emptyList(),
    val ids: List<String>,
    val status: WidgetStatus = WidgetStatus.Live,
    val disabled: Set<String> = emptySet(),
)

private val eight = listOf("light.nappali", "switch.kavefozo", "cover.garazs", "lock.bejarat", "scene.mozi", "input_boolean.vendeg", "fan.haloszoba", "media_player.nappali")
private val sensors = listOf("sensor.nappali_homerseklet", "sensor.nappali_paratartalom", "sensor.kint", "sensor.haz_fogyasztas",
    "binary_sensor.bejarati_ajto", "lock.bejarat", "cover.garazs", "sensor.mosogep")
private val smallMedium = listOf(WidgetSize.Small, WidgetSize.Medium)

private val specs: Map<String, WidgetSpec> = mapOf(
    "widget-kapcsolo-kicsi" to WidgetSpec("switches", listOf(WidgetSize.Small), listOf("light.nappali")),
    "widget-kapcsolok-kozepes" to WidgetSpec("switches", listOf(WidgetSize.Medium), eight.take(4)),
    "widget-kapcsolok-kozepes-ketto" to WidgetSpec("switches", listOf(WidgetSize.Medium), listOf("light.nappali", "scene.mozi")),
    "widget-kapcsolok-nagy" to WidgetSpec("switches", listOf(WidgetSize.Large), eight),
    "widget-kapcsolok-offline" to WidgetSpec("switches", smallMedium, eight.take(4), WidgetStatus.Offline),
    "widget-kapcsolok-kikapcsolt-entitas" to WidgetSpec("switches", listOf(WidgetSize.Medium), eight.take(4), disabled = setOf("switch.kavefozo")),
    "widget-allapot-kikapcsolt-entitas" to WidgetSpec("state", smallMedium, listOf("sensor.nappali_homerseklet"), disabled = setOf("sensor.nappali_homerseklet")),
    "widget-kapcsolok-ures" to WidgetSpec("switches", smallMedium, emptyList()),
    "widget-kijelentkezve" to WidgetSpec("switches", smallMedium, listOf("light.nappali"), WidgetStatus.SignedOut),
    "widget-allapot" to WidgetSpec("state", smallMedium, listOf("sensor.nappali_homerseklet")),
    "widget-allapot-offline" to WidgetSpec("state", listOf(WidgetSize.Small), listOf("sensor.nappali_homerseklet"), WidgetStatus.Offline),
    "widget-zarolasi-kepernyo" to WidgetSpec("state", smallMedium, listOf("sensor.nappali")),
    "widget-allapotok" to WidgetSpec("states", smallMedium, sensors.take(4)),
    "widget-allapotok-nagy" to WidgetSpec("states", listOf(WidgetSize.Large), sensors),
    "widget-allapotok-zarolasi-kepernyo" to WidgetSpec("states", smallMedium, sensors.take(3)),
    "widget-allapotok-offline" to WidgetSpec("states", listOf(WidgetSize.Medium), sensors.take(4), WidgetStatus.Offline, setOf("sensor.haz_fogyasztas")),
    "widget-allapotok-ures" to WidgetSpec("states", smallMedium, emptyList()),
    "widget-live-activity" to WidgetSpec("activity", ids = listOf("sensor.kovetett")),
)

val widgetStoryIDs: Set<String> get() = specs.keys

/** The story's widget(s) on the mock store's states, one size class per box, top to bottom. */
@Composable
fun WidgetStoryCanvas(id: String, store: HAStore) {
    val spec = specs[id] ?: return
    val items = spec.ids.map { eid ->
        val e = store.entity(eid).value
        val enabled = eid !in spec.disabled
        WidgetItem(eid, if (e.exists) e.name else eid, Icons.mdiName(null, e), if (e.exists && enabled) WidgetEntityState(e) else null, enabled)
    }
    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (spec.content == "activity") {
            val e = store.entity(spec.ids.first()).value
            FollowPreview(e.name, EntityActivityState.of(e))
        } else for (size in spec.sizes) when (spec.content) {
            "switches" -> SwitchesPreview(items, size, spec.status)
            "state" -> StatePreview(items.firstOrNull(), size, spec.status)
            else -> StatesPreview(items, size, spec.status)
        }
    }
}
