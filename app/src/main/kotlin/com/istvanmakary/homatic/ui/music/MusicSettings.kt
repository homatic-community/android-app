package com.istvanmakary.homatic.ui.music

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import com.istvanmakary.homatic.ui.common.SectionDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.music.MAItem
import com.istvanmakary.homatic.core.music.MusicModel
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import kotlin.math.roundToInt

/** Pages of the settings sheet. */
enum class MusicSettingsPage { settings, sources, grouping }

/** The music tab's gear: speaker volumes up front; sources and speaker grouping on their own sub-pages. */
@Composable
fun MusicSettingsSheet(onDone: () -> Unit, startPage: MusicSettingsPage = MusicSettingsPage.settings) {
    var page by remember { mutableStateOf(startPage) }
    val back = { page = MusicSettingsPage.settings }
    when (page) {
        MusicSettingsPage.settings -> MusicPage(tr("Music settings"), onBack = null, trailing = {
            TextButton(onDone) { Text(tr("Done")) }
        }) { MusicSettingsView(onPage = { page = it }) }
        MusicSettingsPage.sources -> MusicSourcesScreen(back)
        MusicSettingsPage.grouping -> MusicGroupingScreen(back)
    }
}

@Composable
fun MusicSettingsView(onPage: (MusicSettingsPage) -> Unit) {
    val m = music()
    val store = LocalStore.current
    val palette = LocalPalette.current
    val epoch by store.epoch.collectAsState()
    val info by store.music.collectAsState()
    // Speakers come and go (offline, new ones in MA): ask MA again every time the settings open.
    LaunchedEffect(epoch, info.players) { m.refreshPlayers() }
    val providers by m.providers.collectAsState()
    val hidden by m.hiddenSources.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        val speakers = m.speakers.filter { it.attributes["volume_level"].double != null }
        if (speakers.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MusicSectionHeader(tr("Volume"))
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    speakers.forEach { s ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(s.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 48.dp))
                            VolumeRow(s)
                        }
                    }
                }
            }
        }
        // Everything but the volumes lives on its own sub-page.
        val shown = providers.count { it.id !in hidden }
        val groups = m.groupableSpeakers.count { m.leader(it).id == it.id && m.groupMembers(it).size > 1 }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer)) {
            PageRow(tr("Sources"), "mdi:album", if (providers.isEmpty()) null else tr("%lld of %lld on", shown, providers.size)) { onPage(MusicSettingsPage.sources) }
            SectionDivider()
            PageRow(tr("Grouping"), "mdi:speaker-multiple", if (groups == 0) tr("Separate") else tr("%lld groups", groups)) { onPage(MusicSettingsPage.grouping) }
        }
    }
}

@Composable
private fun PageRow(title: String, icon: String, detail: String?, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        leadingContent = { MdiIcon(icon, MaterialTheme.colorScheme.primary, 24.dp) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                MdiIcon("mdi:chevron-right", MaterialTheme.colorScheme.onSurfaceVariant, 18.dp)
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

/** Music settings → Sources: which accounts the home page and the library show. */
@Composable
fun MusicSourcesScreen(onBack: (() -> Unit)?) {
    val m = music()
    val palette = LocalPalette.current
    val providers by m.providers.collectAsState()
    val hidden by m.hiddenSources.collectAsState()
    MusicPage(tr("Sources"), onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("The home page and the library show these. Search always covers every source."), style = Typo.caption, color = palette.secondary)
            if (providers.isEmpty()) {
                Text(tr("The sources can't be loaded."), Modifier.fillMaxWidth().musicCard(14.dp), style = Typo.caption, color = palette.secondary)
            } else {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer)) {
                    providers.forEach { p ->
                        val kind = MAItem.providerName(p.domain)
                        ListItem(
                            headlineContent = { Text(p.name) },
                            supportingContent = if (kind != p.name) ({ Text(kind) }) else null,
                            trailingContent = { Switch(p.id !in hidden, { m.onHaptic?.invoke(); m.setSource(p.id, it) }) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                        if (p.id != providers.last().id) SectionDivider()
                    }
                }
            }
        }
    }
}

/** Music settings → Grouping. */
@Composable
fun MusicGroupingScreen(onBack: (() -> Unit)?) {
    MusicPage(tr("Grouping"), onBack) { MusicGrouping() }
}

private const val UNGROUP = "_ungroup"

/**
 * Drag & drop grouping: one card per group (or lone speaker); drop a speaker on a card to join it there, on the
 * "ungroup" area to take it out. Only speakers MA can sync with each other take part, and a card only accepts a
 * speaker that can play with its leader. Long-press a speaker, then drag.
 */
@Composable
private fun MusicGrouping() {
    val m = music()
    val store = LocalStore.current
    val palette = LocalPalette.current
    val speakers = m.groupableSpeakers
    val units = speakers.filter { m.leader(it).id == it.id }
    var dragging by remember { mutableStateOf<String?>(null) }
    var targeted by remember { mutableStateOf<String?>(null) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val bounds = remember { mutableStateMapOf<String, Rect>() }

    fun accepts(dragged: String, target: String): Boolean {
        val s = store.existingEntity(dragged) ?: return false
        if (target == UNGROUP) return m.groupMembers(m.leader(s)).size > 1
        val leader = store.existingEntity(target) ?: return false
        return m.leader(s).id != leader.id && m.canGroup(s, leader)
    }
    fun hit(at: Offset, dragged: String): String? = bounds.entries.firstOrNull { it.value.contains(at) && accepts(dragged, it.key) }?.key

    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState(), enabled = dragging == null).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("Drag a speaker onto another to group them. Only speakers that can play together accept it."), style = Typo.caption, color = palette.secondary)
            if (speakers.isEmpty()) {
                Text(tr("No speakers that can be grouped"), Modifier.fillMaxWidth().musicCard(14.dp), style = Typo.caption, color = palette.secondary)
            } else {
                units.chunked(2).forEach { row ->
                    Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { u ->
                            UnitCard(u, targeted == u.id, Modifier.weight(1f).fillMaxHeight().onGloballyPositioned { bounds[u.id] = it.boundsInRoot() },
                                onDragStart = { e, at -> dragging = e.id; pointer = at },
                                onDrag = { by -> pointer += by; dragging?.let { d -> targeted = hit(pointer, d) } },
                                onDragEnd = {
                                    val d = dragging; val t = targeted
                                    dragging = null; targeted = null
                                    if (d != null && t != null && accepts(d, t)) store.existingEntity(d)?.let { s ->
                                        if (t == UNGROUP) m.unjoin(s) else store.existingEntity(t)?.let { l -> m.join(s, l) }
                                    }
                                })
                        }
                        if (row.size == 1) Box(Modifier.weight(1f))
                    }
                }
                if (units.any { m.groupMembers(it).size > 1 }) {
                    val on = targeted == UNGROUP
                    val color = if (on) MaterialTheme.colorScheme.primary else palette.secondary
                    val dash = palette.secondary.copy(alpha = 0.5f)
                    val accent = MaterialTheme.colorScheme.primary
                    Row(Modifier.fillMaxWidth().onGloballyPositioned { bounds[UNGROUP] = it.boundsInRoot() }.drawBehind {
                        drawRoundRect(if (on) accent else dash, cornerRadius = CornerRadius(16.dp.toPx()), size = Size(size.width, size.height),
                            style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))))
                    }.padding(vertical = 16.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        MdiIcon("mdi:view-split-vertical", color, 20.dp)
                        Text(tr("Drop here to ungroup"), Modifier.padding(start = 6.dp), style = Typo.caption, color = color)
                    }
                }
            }
            HiddenNote(m.speakers.filter { s -> speakers.none { it.id == s.id } })
        }
        // The speaker under the finger.
        dragging?.let { d ->
            store.existingEntity(d)?.let { e ->
                Box(Modifier.offset { IntOffset((pointer.x - origin.x - 60.dp.toPx()).roundToInt(), (pointer.y - origin.y - 20.dp.toPx()).roundToInt()) }
                    .width(150.dp).shadow(8.dp, RoundedCornerShape(50))) { SpeakerChip(e, Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(50))) }
            }
        }
    }
}

@Composable
private fun UnitCard(leader: Entity, on: Boolean, modifier: Modifier, onDragStart: (Entity, Offset) -> Unit, onDrag: (Offset) -> Unit, onDragEnd: () -> Unit) {
    val m = music()
    val palette = LocalPalette.current
    val members = m.groupMembers(leader)
    Box(modifier.musicCard(10.dp).then(if (on) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, Theme.cardShape) else Modifier), contentAlignment = Alignment.CenterStart) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (members.size > 1) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MdiIcon("mdi:speaker-multiple", MaterialTheme.colorScheme.primary, 20.dp)
                    Text(m.displayName(leader), style = Typo.caption, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            members.forEach { e ->
                var chipOrigin by remember { mutableStateOf(Offset.Zero) }
                SpeakerChip(e, Modifier.onGloballyPositioned { chipOrigin = it.positionInRoot() }.pointerInput(e.id) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { at -> m.onHaptic?.invoke(); onDragStart(e, chipOrigin + at) },
                        onDrag = { change, by -> change.consume(); onDrag(by) },
                        onDragEnd = onDragEnd, onDragCancel = onDragEnd,
                    )
                })
            }
        }
    }
}

@Composable
private fun SpeakerChip(e: Entity, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val playing = e.state == "playing"
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        MdiIcon("mdi:speaker", if (playing) MaterialTheme.colorScheme.primary else palette.secondary, 22.dp)
        Text(e.name, Modifier.weight(1f), style = Typo.tileName, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Speakers MA can't sync (e.g. a plain UPnP player) are left out of the grid; say so, and name them. */
@Composable
private fun HiddenNote(left: List<Entity>) {
    val palette = LocalPalette.current
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        MdiIcon("mdi:information-outline", palette.secondary, 20.dp)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(tr("Only speakers that support grouping are shown here."), style = Typo.caption, color = palette.secondary)
            if (left.isNotEmpty()) {
                val names = android.icu.text.ListFormatter.getInstance().format(left.map { it.name })
                Text(tr("Not shown: %@", names), style = Typo.caption, color = palette.secondary)
            }
        }
    }
}
