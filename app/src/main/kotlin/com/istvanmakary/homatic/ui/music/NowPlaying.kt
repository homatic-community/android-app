package com.istvanmakary.homatic.ui.music

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.cards.TileLogic
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.music.MAItem
import com.istvanmakary.homatic.core.music.MAQueue
import com.istvanmakary.homatic.core.music.MediaClock
import com.istvanmakary.homatic.core.music.MusicModel
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStillFrames
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.cards.SliderState as TileSliderState
import com.istvanmakary.homatic.ui.cards.rememberSliderState
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * "Most szól": cover, progress + seek, transport, volume (per speaker in a group), favourite, player choice, queue.
 * Half height (`expanded` false): no big cover – a small one next to the title, the controls are what matters.
 * Grouping lives in the music settings. Lives in a bottom sheet ([MusicRoot]) or on its own (catalog).
 */
@Composable
fun NowPlayingSheetContent(expanded: Boolean = true, volumeExpanded: Boolean = false, openArtist: ((MAItem) -> Unit)? = null, modifier: Modifier = Modifier) {
    val m = music()
    val store = LocalStore.current
    val palette = LocalPalette.current
    var queue by remember { mutableStateOf(MAQueue()) }
    val p = m.player
    LaunchedEffect(p?.id, p?.attributes?.get("media_content_id").string) {
        queue = try { m.queue() } catch (e: CancellationException) { throw e } catch (_: Throwable) { MAQueue() }
    }
    Column(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) { MusicPlayerTitle() }
        if (p == null) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                MdiIcon("mdi:speaker-off", palette.secondary, 44.dp)
                Text(tr("No player"), style = Typo.sectionTitle, color = palette.primary)
            }
            return@Column
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (expanded) 20.dp else 16.dp)) {
            if (expanded) {
                Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                    Artwork(p.mediaPictureURL?.let { store.connection.absolute(it) },
                        Modifier.widthIn(max = 340.dp).shadow(20.dp, RoundedCornerShape(18.dp), ambientColor = Color.Black.copy(alpha = 0.35f), spotColor = Color.Black.copy(alpha = 0.35f)),
                        size = null, corner = 18.dp)
                }
            }
            Titles(p, queue, expanded, openArtist)
            p.attributes["media_duration"].double?.takeIf { it > 0 }?.let { SeekBar(p, it) }
            Transport(p)
            PlayerVolume(p, volumeExpanded)
            QueueSection(queue)
        }
    }
}

@Composable
private fun Titles(p: Entity, queue: MAQueue, expanded: Boolean, openArtist: ((MAItem) -> Unit)?) {
    val m = music()
    val store = LocalStore.current
    val palette = LocalPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!expanded) Artwork(p.mediaPictureURL?.let { store.connection.absolute(it) }, size = 64.dp, corner = 10.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(p.attributes["media_title"].string ?: tr("Nothing playing"), style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold), color = palette.primary,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            p.attributes["media_artist"].string?.let { ArtistLine(it, queue, openArtist) }
            p.attributes["media_album_name"].string?.let { Text(it, style = Typo.caption, color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            queue.streamQuality?.takeIf { p.hasMedia }?.let { QualityBadge(it, Modifier.padding(top = 2.dp)) }
        }
        if (store.music.collectAsState().value.favouriteButton[p.id] != null && p.hasMedia) {
            Box(Modifier.size(44.dp).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { m.favouriteCurrent() }
                .semantics { contentDescription = tr("Add to favorites") }, contentAlignment = Alignment.Center) {
                MdiIcon("mdi:heart-outline", Pink, 28.dp)
            }
        }
    }
}

/** The playing track's artist(s) from the queue; one opens straight away, several from a menu. */
@Composable
private fun ArtistLine(name: String, queue: MAQueue, openArtist: ((MAItem) -> Unit)?) {
    val artists = queue.currentIndex?.let { i -> queue.items.getOrNull(i)?.item?.artists } ?: emptyList()
    var menu by remember { mutableStateOf(false) }
    val label = @Composable { mod: Modifier -> Text(name, mod, style = Body17, color = Theme.accent, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    when {
        openArtist != null && artists.size == 1 -> label(Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { openArtist(artists[0]) })
        openArtist != null && artists.size > 1 -> Box {
            label(Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { menu = true })
            DropdownMenu(menu, { menu = false }) {
                artists.forEach { a -> DropdownMenuItem(text = { Text(a.name) }, onClick = { menu = false; openArtist(a) }) }
            }
        }
        else -> label(Modifier)
    }
}

/**
 * While Music Assistant is slow to answer any control (seek, volume, skip…): the circle stays, a spinner instead of the
 * glyph – the one place that shows it.
 */
@Composable
private fun PlayPause(p: Entity) {
    val m = music()
    val store = LocalStore.current
    val palette = LocalPalette.current
    val slow by store.slow.collectAsState()
    val pending = m.pending(slow)
    val inverse = MaterialTheme.colorScheme.background
    val haptics = LocalHapticFeedback.current
    Box(Modifier.size(64.dp).clip(CircleShape).background(palette.primary).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        m.control("media_play_pause", on = p.id)
    }, contentAlignment = Alignment.Center) {
        if (pending) {
            if (LocalStillFrames.current) com.istvanmakary.homatic.ui.cards.SpokeSpinner(30.dp, inverse) else CircularProgressIndicator(Modifier.size(30.dp), strokeWidth = 3.dp, color = inverse)
        } else MdiIcon(if (p.state == "playing") "mdi:pause" else "mdi:play", inverse, 36.dp)
    }
}

@Composable
private fun Transport(p: Entity) {
    val m = music()
    val palette = LocalPalette.current
    val shuffle = p.attributes["shuffle"].bool ?: false
    val repeatMode = p.attributes["repeat"].string ?: "off"
    val alpha = if (p.isUnavailable) 0.4f else 1f
    Row(Modifier.fillMaxWidth().alpha(alpha), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        TransportButton("mdi:shuffle-variant", 24.dp, if (shuffle) Theme.accent else palette.secondary, p) { m.control("shuffle_set", mapOf("shuffle" to json(!shuffle)), p.id) }
        TransportButton("mdi:skip-previous", 36.dp, palette.primary, p) { m.control("media_previous_track", on = p.id) }
        PlayPause(p)
        TransportButton("mdi:skip-next", 36.dp, palette.primary, p) { m.control("media_next_track", on = p.id) }
        TransportButton(if (repeatMode == "one") "mdi:repeat-once" else "mdi:repeat", 24.dp, if (repeatMode == "off") palette.secondary else Theme.accent, p) {
            val next = mapOf("off" to "all", "all" to "one")[repeatMode] ?: "off"
            m.control("repeat_set", mapOf("repeat" to json(next)), p.id)
        }
    }
}

@Composable
private fun TransportButton(icon: String, size: androidx.compose.ui.unit.Dp, tint: Color, p: Entity, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clickable(enabled = !p.isUnavailable, interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick), contentAlignment = Alignment.Center) {
        MdiIcon(icon, tint, size)
    }
}

@Composable
private fun QueueSection(queue: MAQueue) {
    val palette = LocalPalette.current
    val upcoming = queue.items.drop((queue.currentIndex ?: 0) + 1)
    if (upcoming.isEmpty()) return
    Column {
        MusicSectionHeader(tr("Up next"), Modifier.padding(bottom = 4.dp)) {
            if (queue.total > 0) Text(tr("%lld tracks in queue", queue.total), style = Typo.header, color = palette.secondary)
        }
        upcoming.take(30).forEach { q ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Artwork(q.imageURL, size = 40.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(q.item?.name ?: q.name, style = Typo.tileName, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    q.item?.subtitle?.let { Text(it, style = Typo.caption, color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                q.duration?.let { Text(MediaClock.format(it), style = Typo.caption.copy(fontFeatureSettings = "tnum"), color = palette.secondary) }
            }
        }
    }
}

/**
 * Progress + seek, a composable of its own: dragging re-renders only the bar, not the whole sheet. After letting go the
 * dragged position stays until HA reports the new one (or 3 s); a new drag cancels that.
 */
@Composable
fun SeekBar(player: Entity, duration: Double) {
    val m = LocalMusic.current
    val palette = LocalPalette.current
    val still = LocalStillFrames.current
    var held by remember(player.id) { mutableStateOf<Double?>(null) }
    var editing by remember(player.id) { mutableStateOf(false) }
    var release by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    var now by remember { mutableLongStateOf(Clock.nowMillis()) }
    LaunchedEffect(player.state, still) { if (!still) while (true) { now = Clock.nowMillis(); delay(1000) } }
    val updatedAt = player.attributes["media_position_updated_at"].string
    LaunchedEffect(updatedAt) {
        if (!editing && held != null) { release?.cancel(); held = null }
    }
    DisposableEffect(Unit) { onDispose { release?.cancel() } }
    val pos = MediaClock.clamp(held ?: MediaClock.position(player, now) ?: 0.0, duration)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val slider = remember(duration) { SliderState(pos.toFloat(), trackRange = 0f..duration.toFloat()) }
        // While dragging `pos` is the held value, i.e. the slider's own.
        SideEffect { slider.value = pos.toFloat() }
        Slider(
            state = slider,
            onValueChange = { v ->
                slider.value = v
                editing = true
                release?.cancel()
                val c = MediaClock.clamp(slider.value.toDouble(), duration)
                if (held?.let { Math.abs(it - c) >= 0.01 } ?: true) held = c
            },
            onValueChangeFinished = {
                editing = false
                held?.let { v ->
                    m.control("media_seek", mapOf("seek_position" to json(Math.round(v).toDouble())), player.id)
                    release?.cancel()
                    release = scope.launch { delay(3000); held = null }
                }
            },
            thumb = { s ->
                // Zero layout width keeps the track full-width; the thumb is shifted so it stays inside the track ends.
                val end = s.trackRange.endInclusive
                val frac = if (end > 0f) (s.value / end).coerceIn(0f, 1f) else 0f
                Box(Modifier.size(width = 0.dp, height = 18.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.requiredSize(width = 22.dp, height = 18.dp).offset(x = (22.dp * (0.5f - frac))).shadow(2.dp, RoundedCornerShape(50)).clip(RoundedCornerShape(50)).background(palette.primary))
                }
            },
            track = { s ->
                val end = s.trackRange.endInclusive
                val frac = if (end > 0f) (s.value / end).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(palette.primary.copy(alpha = 0.15f))) {
                    Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(palette.primary.copy(alpha = 0.8f)))
                }
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val style = Typo.caption.copy(fontFeatureSettings = "tnum")
            Text(MediaClock.format(pos), style = style, color = palette.secondary)
            Text("-" + MediaClock.format(duration - pos), style = style, color = palette.secondary)
        }
    }
}

/** The chunky volume slider (the dashboard's: drag along it, tap shows +/-), sent as a music control. */
@Composable
private fun VolumeSlider(entity: Entity, read: () -> Double, write: (Double) -> Unit, state: TileSliderState, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    val current = read()
    val v = state.read { value(current) }
    val steppers = state.read { steppers }
    var width by remember { mutableIntStateOf(1) }
    val dragStart = remember { DoubleArray(1) }
    LaunchedEffect(current) { state.model.entityChanged(); state.touch() }
    val shape = RoundedCornerShape(12.dp)
    val step = 0.02
    Box(
        modifier.fillMaxWidth().height(36.dp).clip(shape).alpha(if (entity.isUnavailable) 0.4f else 1f).background(palette.primary.copy(alpha = 0.08f))
            .onSizeChanged { width = maxOf(it.width, 1) }
            .pointerInput(entity.isUnavailable) {
                if (entity.isUnavailable) return@pointerInput
                detectTapGestures(onTap = {
                    if (state.model.steppers) state.model.hideSteppers() else state.model.showSteppers()
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    state.touch()
                })
            }
            .pointerInput(entity.id, entity.isUnavailable) {
                if (entity.isUnavailable) return@pointerInput
                var dx = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dx = 0f; dragStart[0] = state.model.value(read()); state.model.adjusting = true; state.touch() },
                    onHorizontalDrag = { _, d ->
                        dx += d
                        state.model.set(dragStart[0] + dx / width)
                        state.model.sendLive { write(it) }
                        state.touch()
                    },
                    onDragEnd = { state.model.adjusting = false; state.model.commit { write(it) }; state.touch() },
                    onDragCancel = { state.model.adjusting = false; state.model.commit { write(it) }; state.touch() },
                )
            },
    ) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(v.toFloat().coerceIn(0f, 1f)).background(Theme.accent.copy(alpha = if (steppers) 0.45f else 0.85f)))
        if (steppers) {
            Row(Modifier.fillMaxSize().padding(horizontal = 3.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                StepButton("mdi:minus", tr("Decrease")) { bump(state, step, -1.0, read, write, haptics) }
                Text(TileLogic.percentText(v), style = Typo.tileValue, color = palette.primary)
                StepButton("mdi:plus", tr("Increase")) { bump(state, step, 1.0, read, write, haptics) }
            }
        }
    }
}

private fun bump(state: TileSliderState, step: Double, dir: Double, read: () -> Double, write: (Double) -> Unit, haptics: androidx.compose.ui.hapticfeedback.HapticFeedback) {
    val v = state.model.value(read())
    state.model.set((Math.round(v / step) + dir) * step)
    state.model.showSteppers()
    state.model.commit(0.5) { write(it) }
    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    state.touch()
}

@Composable
private fun StepButton(icon: String, description: String, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Box(Modifier.size(30.dp).clip(CircleShape).background(palette.primary.copy(alpha = 0.14f))
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center) { MdiIcon(icon, palette.primary, 16.dp) }
}

private fun volumeOf(e: Entity) = e.attributes["volume_level"].double ?: 0.0

@Composable
private fun MuteButton(muted: Boolean, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Box(Modifier.size(28.dp, 36.dp).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .semantics { contentDescription = if (muted) tr("Unmute") else tr("Mute") }, contentAlignment = Alignment.Center) {
        MdiIcon(if (muted) "mdi:volume-off" else "mdi:volume-high", if (muted) Orange else palette.secondary, 22.dp)
    }
}

/** Volume: the dashboard's slider (drag, tap → +/-) + mute. */
@Composable
fun VolumeRow(entity: Entity) {
    val m = LocalMusic.current
    if (entity.attributes["volume_level"].double == null) return
    val muted = entity.attributes["is_volume_muted"].bool ?: false
    val state = rememberSliderState()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MuteButton(muted) { m.control("volume_mute", mapOf("is_volume_muted" to json(!muted)), entity.id) }
        VolumeSlider(entity, { volumeOf(entity) }, { v -> m.control("volume_set", mapOf("volume_level" to json(Math.round(v * 100) / 100.0)), entity.id) }, state, Modifier.weight(1f))
    }
}

/** The player's volume; for a group one slider for all of them (keeps their balance), opened up → one per speaker. */
@Composable
fun PlayerVolume(player: Entity, expandedInitially: Boolean = false) {
    val m = music()
    val palette = LocalPalette.current
    val members = m.groupMembers(player)
    if (members.size < 2) { VolumeRow(player); return }
    var expanded by remember { mutableStateOf(expandedInitially) }
    val state = rememberSliderState()
    val muted = members.all { it.attributes["is_volume_muted"].bool ?: false }
    // Shows the average; moving it scales every speaker by the same factor (all at the average when it was 0).
    val average = { members.map { volumeOf(it) }.let { v -> v.sum() / maxOf(v.size, 1) } }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Mutes all when any of them plays out loud, else unmutes all.
            MuteButton(muted) { members.forEach { m.control("volume_mute", mapOf("is_volume_muted" to json(!muted)), it.id) } }
            VolumeSlider(player, average, { value ->
                val avg = average()
                for (mem in members) {
                    val old = volumeOf(mem)
                    val v = if (avg > 0.005) minOf(1.0, old * value / avg) else value
                    m.control("volume_set", mapOf("volume_level" to json(Math.round(v * 100) / 100.0)), mem.id)
                }
            }, state, Modifier.weight(1f))
            Box(Modifier.size(28.dp, 36.dp).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { expanded = !expanded }
                .semantics { contentDescription = if (expanded) tr("Hide speakers") else tr("Show speakers") }, contentAlignment = Alignment.Center) {
                MdiIcon(if (expanded) "mdi:chevron-up" else "mdi:chevron-down", palette.secondary, 22.dp)
            }
        }
        AnimatedVisibility(expanded, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                members.forEach { mem ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(mem.name, style = Typo.caption, color = palette.secondary, modifier = Modifier.padding(start = 38.dp))
                        VolumeRow(mem)
                    }
                }
            }
        }
    }
}
