package com.istvanmakary.homatic.ui.music

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.snapping.SnapLayoutInfoProvider
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.music.MAEnqueue
import com.istvanmakary.homatic.core.music.MAItem
import com.istvanmakary.homatic.core.music.MAMediaType
import com.istvanmakary.homatic.core.music.MAQuality
import com.istvanmakary.homatic.core.music.MediaClock
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStillFrames
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.cards.PendingSpinner
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.images.HAImage
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.glass

/** Cover art with a placeholder symbol; artists are round. `size` null: as wide as the room, square. */
@Composable
fun Artwork(
    url: String?,
    modifier: Modifier = Modifier,
    symbol: String = "mdi:music-note",
    size: Dp? = 48.dp,
    round: Boolean = false,
    corner: Dp = 8.dp,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val palette = LocalPalette.current
    val shape: Shape = if (round) CircleShape else RoundedCornerShape(corner)
    val base = if (size != null) modifier.size(size) else modifier.fillMaxWidth().aspectRatio(1f)
    Box(base.clip(shape).background(palette.secondary.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
        MdiIcon(symbol, palette.secondary, (size ?: 120.dp) * 0.46f)
        if (url != null) HAImage(url, Modifier.matchParentSize(), diskCache = true)
        overlay()
    }
}

val MAItem.symbol: String get() = mediaType?.symbol ?: if (canExpand) "mdi:folder" else "mdi:music-note"

/** Cover of what's playing (HA proxy path, token included). */
val Entity.mediaPictureURL: String? get() = attributes["entity_picture"].string ?: attributes["entity_picture_local"].string
val Entity.hasMedia: Boolean get() = attributes["media_title"].string != null && !isUnavailable && state != "off"

/** Opens an expandable item, plays anything else. */
@Composable
fun rememberItemTap(item: MAItem): () -> Unit {
    val nav = LocalMusicNav.current
    val m = LocalMusic.current
    return { if (item.canExpand) nav.open(item) else m.play(item) }
}

/** List row: tap plays tracks / radio, opens everything that expands. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MAItemRow(
    item: MAItem,
    modifier: Modifier = Modifier,
    index: Int? = null,
    /** Search results: show where the item comes from. */
    showSource: Boolean = false,
    /** Tap action instead of the default (e.g. play the album from this track). */
    onPlay: (() -> Unit)? = null,
    /** The speaker is on this track: true playing, false paused. */
    current: Boolean? = null,
    /** Album / playlist pages: provider logos instead of the source name. */
    sourceIcons: Boolean = false,
    /** Provider domain the current track streams from. */
    playingFrom: String? = null,
) {
    val m = music()
    val nav = LocalMusicNav.current
    val palette = LocalPalette.current
    var menu by remember { mutableStateOf(false) }
    val tap = { if (item.canExpand) nav.open(item) else if (onPlay != null) onPlay() else m.play(item) }
    val scheme = MaterialTheme.colorScheme
    ListItem(
        headlineContent = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (current != null) scheme.primary else scheme.onSurface) },
        supportingContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (!item.subtitle.isNullOrEmpty()) {
                    Text(item.subtitle!!, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                }
                item.quality?.let { QualityBadge(it) }
                if (sourceIcons) SourceIcons(item, if (current != null) playingFrom else null)
                if (showSource) m.sourceLabel(item)?.let { SourceLabel(it, Modifier.weight(1f, fill = false)) }
            }
        },
        leadingContent = {
            if (index != null) {
                Box(Modifier.widthIn(min = 22.dp), contentAlignment = Alignment.Center) {
                    if (current != null) NowPlayingBars(current) else Text("$index", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
                }
            } else {
                Artwork(item.imageURL, symbol = item.symbol, size = 48.dp, round = item.isArtist, overlay = {
                    if (current != null) {
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)))
                        NowPlayingBars(current, Color.White)
                    }
                })
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.duration != null && item.type == "track") {
                    Text(MediaClock.format(item.duration!!), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), color = scheme.onSurfaceVariant)
                }
                if (item.favorite) MdiIcon("mdi:heart", Pink, 14.dp, Modifier.padding(start = 8.dp))
                Box {
                    IconButton({ menu = true }, Modifier.size(40.dp)) { MdiIcon("mdi:dots-horizontal", scheme.onSurfaceVariant, 22.dp, Modifier.semantics { contentDescription = tr("More") }) }
                    MAItemMenu(item, menu) { menu = false }
                }
                if (item.canExpand) MdiIcon("mdi:chevron-right", scheme.onSurfaceVariant, 18.dp)
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.fillMaxWidth().combinedClickable(onClick = { tap() }, onLongClick = { menu = true }),
    )
}

/** The track that's on: moving bars while it plays, still while paused. */
@Composable
fun NowPlayingBars(playing: Boolean, color: Color = Theme.accent) {
    val still = LocalStillFrames.current
    val a = if (playing && !still) rememberInfiniteTransition(label = "bars").animateFloat(0.35f, 1f,
        infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "bars").value else 1f
    MdiIcon("mdi:waveform", color, 22.dp, Modifier.alpha(a))
}

/** "FLAC 24/96" – hi-res and 24-bit lossless in the accent colour, CD quality plain, lossy dimmed. */
@Composable
fun QualityBadge(q: MAQuality, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val color = if (q.isHiRes || (q.isLossless && q.bitDepth > 16)) Theme.accent else if (q.isLossless) palette.secondary else palette.secondary.copy(alpha = 0.6f)
    val shape = RoundedCornerShape(4.dp)
    Row(modifier.border(0.8.dp, color.copy(alpha = 0.7f), shape).padding(horizontal = 4.dp, vertical = 1.5.dp)
        .semantics { contentDescription = tr("Quality: %@", q.label) }, verticalAlignment = Alignment.CenterVertically) {
        if (q.isHiRes) MdiIcon("mdi:waveform", color, 10.dp)
        Text(q.label, style = TextStyle(fontSize = 9.5.sp, fontWeight = FontWeight.Bold), color = color, maxLines = 1, softWrap = false)
    }
}

/** Provider name ("Anna Spotify") next to search results; gives way first when the row is short of room. */
@Composable
fun SourceLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = LocalPalette.current.tertiary,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Cover tile for horizontal rows and grids. `size` null: as wide as the cell. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MAItemTile(item: MAItem, modifier: Modifier = Modifier, size: Dp? = 140.dp, showSource: Boolean = false, prominent: Boolean = false) {
    val m = music()
    val palette = LocalPalette.current
    val tap = rememberItemTap(item)
    var menu by remember { mutableStateOf(false) }
    val artist = item.isArtist
    val w = if (size != null) modifier.width(size) else modifier.fillMaxWidth()
    Box {
        Column(
            w.combinedClickable(onClick = tap, onLongClick = { menu = true }),
            horizontalAlignment = if (artist) Alignment.CenterHorizontally else Alignment.Start, verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val art = Modifier.then(if (prominent) Modifier.shadow(12.dp, RoundedCornerShape(16.dp), ambientColor = Color.Black.copy(alpha = 0.22f), spotColor = Color.Black.copy(alpha = 0.22f)) else Modifier)
                .padding(bottom = if (prominent) 4.dp else 0.dp)
            Artwork(item.imageURL, art, symbol = item.symbol, size = size, round = artist, corner = if (prominent) 16.dp else 12.dp)
            val nameStyle = if (prominent) TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Bold) else Typo.tileName
            Text(item.name, style = nameStyle, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = if (artist) TextAlign.Center else TextAlign.Start)
            if (!item.subtitle.isNullOrEmpty()) Text(item.subtitle!!, style = Typo.caption, color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val src = if (showSource) m.sourceLabel(item) else null
            if (src != null || (showSource && item.quality != null)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (src != null) SourceLabel(src, Modifier.weight(1f, fill = false))
                    item.quality?.let { if (!artist) QualityBadge(it) }
                }
            }
        }
        MAItemMenu(item, menu) { menu = false }
    }
}

/** Play now / Play next / Add to queue / Radio – on the selected player. */
@Composable
fun MAItemMenu(item: MAItem, expanded: Boolean, onDismiss: () -> Unit) {
    val m = music()
    val palette = LocalPalette.current
    DropdownMenu(expanded, onDismiss) {
        m.player?.let { p ->
            Text(tr("Player: %@", p.name), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        }
        MenuEntry(tr("Play now"), "mdi:play", onDismiss) { m.play(item) }
        if (item.mediaType != MAMediaType.radio) {
            MenuEntry(tr("Play next"), "mdi:playlist-play", onDismiss) { m.play(item, MAEnqueue.next) }
            MenuEntry(tr("Add to queue"), "mdi:playlist-plus", onDismiss) { m.play(item, MAEnqueue.add) }
            if (item.canExpand) MenuEntry(tr("Shuffle"), "mdi:shuffle-variant", onDismiss) { m.play(item, shuffle = true) }
            MenuEntry(tr("Radio mode"), "mdi:radio-tower", onDismiss) { m.play(item, radio = true) }
        }
    }
}

@Composable
fun MenuEntry(title: String, icon: String, onDismiss: () -> Unit, action: () -> Unit) {
    DropdownMenuItem(text = { Text(title) }, leadingIcon = { MdiIcon(icon, MaterialTheme.colorScheme.onSurfaceVariant, 20.dp) },
        onClick = { onDismiss(); action() })
}

/** How a home shelf is drawn: the first ones bigger, track lists as rows. */
enum class MAShelfStyle(val tileSize: Dp) {
    hero(220.dp), large(168.dp), regular(140.dp), rows(140.dp);

    companion object {
        /**
         * Mostly tracks → rows; of the cover shelves the first is the hero, the second large – only full ones
         * (one or two big covers look empty).
         */
        fun styles(shelves: List<List<MAItem>>): List<MAShelfStyle> {
            var big = 0
            return shelves.map { items ->
                if (items.count { it.type == "track" } * 2 > items.size) return@map rows
                if (items.size < 3 || big >= 2) return@map regular
                val s = if (big == 0) hero else large
                big++
                s
            }
        }
    }
}

/** Horizontal cover row (or paged columns of rows for tracks). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MAItemShelf(title: String, items: List<MAItem>, style: MAShelfStyle = MAShelfStyle.regular) {
    if (items.isEmpty()) return
    val state = rememberLazyListState()
    // Columns of rows page one by one; covers glide with the flick (past several) and stop on a cover's edge.
    val fling = if (style == MAShelfStyle.rows) {
        val base = SnapLayoutInfoProvider(state)
        rememberSnapFlingBehavior(remember(state) {
            object : SnapLayoutInfoProvider by base {
                override fun calculateApproachOffset(velocity: Float, decayOffset: Float): Float = 0f
            }
        })
    } else rememberSnapFlingBehavior(state)
    Column(verticalArrangement = Arrangement.spacedBy(if (style == MAShelfStyle.hero) 10.dp else 8.dp)) {
        MusicSectionHeader(title, Modifier.padding(horizontal = 16.dp))
        BoxWithConstraints {
            val screen = maxWidth
            val columns = if (style == MAShelfStyle.rows) items.chunked(4) else emptyList()
            LazyRow(state = state, flingBehavior = fling, contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(if (style == MAShelfStyle.hero) 14.dp else 12.dp), verticalAlignment = Alignment.Top) {
                if (style == MAShelfStyle.rows) {
                    // The next column peeks in.
                    itemsIndexed(columns) { _, column ->
                        Column(Modifier.width(if (columns.size > 1) screen - 56.dp else screen - 32.dp)) { column.forEach { MAItemRow(it) } }
                    }
                } else {
                    itemsIndexed(items, key = { i, it -> "$i|${it.uri}" }) { _, it -> MAItemTile(it, size = style.tileSize, prominent = style == MAShelfStyle.hero) }
                }
            }
        }
    }
}

/** Top of the music home: recently played albums / playlists as a two-column grid of compact tiles. */
@Composable
fun MAQuickPicks(items: List<MAItem>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { MAQuickPick(it, Modifier.weight(1f)) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MAQuickPick(item: MAItem, modifier: Modifier) {
    val palette = LocalPalette.current
    val tap = rememberItemTap(item)
    var menu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .combinedClickable(onClick = tap, onLongClick = { menu = true }),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Artwork(item.imageURL, symbol = item.symbol, size = 56.dp, round = item.isArtist, corner = 0.dp)
            Text(item.name, Modifier.weight(1f), style = Typo.tileName, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        MAItemMenu(item, menu) { menu = false }
    }
}

/** Bottom bar: what's on, play/pause, next; tap → Most szól. */
@Composable
fun MiniPlayer(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val m = music()
    val store = LocalStore.current
    val palette = LocalPalette.current
    val p = m.player ?: return
    val slow by store.slow.collectAsState()
    val pending = m.pending(slow)
    val scheme = MaterialTheme.colorScheme
    Surface(onClick = onOpen, modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = scheme.surfaceContainerHigh) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Artwork(p.mediaPictureURL?.let { store.connection.absolute(it) }, size = 44.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(p.attributes["media_title"].string ?: tr("Nothing playing"), style = MaterialTheme.typography.titleSmall, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(p.attributes["media_artist"].string, m.displayName(p)).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (p.hasMedia) {
                IconButton({ m.control("media_play_pause", on = p.id) }) {
                    if (pending) PendingSpinner(24.dp) else MdiIcon(if (p.state == "playing") "mdi:pause" else "mdi:play", scheme.onSurface, 24.dp,
                        Modifier.semantics { contentDescription = if (p.state == "playing") tr("Pause") else tr("Play") })
                }
                IconButton({ m.control("media_next_track", on = p.id) }) { MdiIcon("mdi:skip-next", scheme.onSurface, 24.dp, Modifier.semantics { contentDescription = tr("Next") }) }
            }
        }
    }
}

/** Navigation-bar title: the selected speaker, tap to pick another (iOS `MusicPlayerTitle` / `MusicPlayerMenu`). */
@Composable
fun MusicPlayerTitle(modifier: Modifier = Modifier) {
    val m = music()
    val store = LocalStore.current
    val palette = LocalPalette.current
    val epoch by store.epoch.collectAsState()
    val info by store.music.collectAsState()
    LaunchedEffect(epoch, info.players) { m.refreshPlayers() }
    var open by remember { mutableStateOf(false) }
    val p = m.player
    Box(modifier) {
        Row(
            Modifier.clip(RoundedCornerShape(50)).clickable { open = true }.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MdiIcon("mdi:speaker", MaterialTheme.colorScheme.primary, 22.dp)
            Text(p?.let { m.displayName(it) } ?: tr("Choose a speaker"), style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
            MdiIcon("mdi:chevron-down", MaterialTheme.colorScheme.onSurfaceVariant, 18.dp)
        }
        DropdownMenu(open, { open = false }) {
            Text(tr("Play on"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            for (q in m.players) {
                val icon = if (m.groupMembers(q).size > 1) "mdi:speaker-multiple" else if (q.state == "playing") "mdi:speaker-wireless" else "mdi:speaker"
                DropdownMenuItem(
                    text = { Text(m.displayName(q), color = if (q.id == p?.id) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) },
                    leadingIcon = { MdiIcon(icon, if (q.id == p?.id) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, 20.dp) },
                    trailingIcon = { if (q.id == p?.id) MdiIcon("mdi:check", MaterialTheme.colorScheme.primary, 18.dp) },
                    onClick = { open = false; m.select(q.id) },
                )
            }
        }
    }
}
