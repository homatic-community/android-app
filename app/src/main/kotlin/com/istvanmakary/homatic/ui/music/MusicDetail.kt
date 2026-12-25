package com.istvanmakary.homatic.ui.music

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.music.MAItem
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.glass
import kotlinx.coroutines.CancellationException

/** Artist / album / playlist / folder page body – children from the MA API (or `browse_media`). */
@Composable
fun MusicDetailBody(item: MAItem, modifier: Modifier = Modifier) {
    val m = music()
    val palette = LocalPalette.current
    var children by remember(item.uri) { mutableStateOf<List<MAItem>>(emptyList()) }
    var topTracks by remember(item.uri) { mutableStateOf<List<MAItem>>(emptyList()) }
    var loaded by remember(item.uri) { mutableStateOf(false) }
    var error by remember(item.uri) { mutableStateOf<String?>(null) }

    LaunchedEffect(item.uri) {
        if (loaded) return@LaunchedEffect
        if (item.isArtist) {
            val (tracks, albums) = m.artist(item)
            topTracks = tracks
            children = albums
            if (tracks.isEmpty() && albums.isEmpty()) error = tr("No results")
        } else {
            try { children = m.children(item) } catch (e: CancellationException) { throw e } catch (e: Throwable) { error = e.message }
        }
        loaded = true
    }

    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item("header") { DetailHeader(item, children) }
        if (!loaded) item("spinner") {
            Box(Modifier.fillMaxWidth().padding(top = 20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = palette.secondary) }
        } else if (error != null && children.isEmpty() && topTracks.isEmpty()) item("error") {
            Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MdiIcon("mdi:alert-outline", palette.secondary, 44.dp)
                Text(tr("Couldn't load"), style = Typo.sectionTitle, color = palette.primary)
                Text(error!!, style = Typo.rowName, color = palette.secondary, textAlign = TextAlign.Center)
            }
        } else if (item.isArtist) item("artist") { ArtistBody(topTracks, children) }
        else item("tracks") { TrackList(item, children) }
    }
}

@Composable
private fun DetailHeader(item: MAItem, children: List<MAItem>) {
    val m = music()
    val palette = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val shape = if (item.isArtist) androidx.compose.foundation.shape.CircleShape else RoundedCornerShape(16.dp)
        Artwork(item.imageURL ?: if (item.isArtist) null else children.firstOrNull()?.imageURL, Modifier.shadow(16.dp, shape, ambientColor = Color.Black.copy(alpha = 0.3f), spotColor = Color.Black.copy(alpha = 0.3f)),
            symbol = item.symbol, size = 220.dp, round = item.isArtist, corner = 16.dp)
        Text(item.name, style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold), color = palette.primary, textAlign = TextAlign.Center)
        if (!item.subtitle.isNullOrEmpty()) Text(item.subtitle!!, style = Typo.sectionSubtitle, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
        val q = children.mapNotNull { it.quality }.maxOrNull()
        if (q != null && item.type != "artist") QualityBadge(q)
        if (item.canPlay) {
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton(if (item.isArtist) tr("Radio") else tr("Play"), if (item.isArtist) "mdi:radio-tower" else "mdi:play", Modifier.weight(1f), primary = true) { m.play(item, radio = item.isArtist) }
                ActionButton(tr("Shuffle"), "mdi:shuffle-variant", Modifier.weight(1f), primary = false) { m.play(item, shuffle = true) }
            }
        }
    }
}

@Composable
private fun ActionButton(title: String, icon: String, modifier: Modifier, primary: Boolean, onClick: () -> Unit) {
    val content: @Composable RowScope.() -> Unit = {
        MdiIcon(icon, LocalContentColor.current, 22.dp)
        Spacer(Modifier.size(8.dp))
        Text(title)
    }
    if (primary) Button(onClick, modifier, content = content) else FilledTonalButton(onClick, modifier, content = content)
}

/** Items in as many columns as fit at least `minWidth` each (iOS `GridItem(.adaptive(minimum:))`). */
@Composable
fun AdaptiveGrid(items: List<MAItem>, modifier: Modifier = Modifier, minWidth: Dp = 150.dp, spacing: Dp = 12.dp, rowSpacing: Dp = 16.dp) {
    BoxWithConstraints(modifier) {
        val columns = maxOf(1, ((maxWidth + spacing) / (minWidth + spacing)).toInt())
        Column(verticalArrangement = Arrangement.spacedBy(rowSpacing)) {
            items.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(spacing)) {
                    row.forEach { MAItemTile(it, Modifier.weight(1f), size = null) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Albums / playlists: numbered tracks; tap plays the list from that track. */
@Composable
private fun TrackList(item: MAItem, children: List<MAItem>) {
    val m = music()
    val palette = LocalPalette.current
    val tracks = children.filter { !it.canExpand }
    val folders = children.filter { it.canExpand }
    Column(Modifier.padding(horizontal = 16.dp)) {
        if (folders.isNotEmpty()) AdaptiveGrid(folders, Modifier.padding(bottom = 8.dp))
        val numbered = item.type == "album"
        val current = m.current(tracks)
        tracks.forEachIndexed { i, t ->
            MAItemRow(t, index = if (numbered) i + 1 else null,
                onPlay = { if (item.mediaType != null && item.canPlay) m.play(item, startItem = t.uri) else m.play(t) },
                current = if (current?.id == t.id) current.playing else null, sourceIcons = true, playingFrom = current?.source)
            HorizontalDivider(Modifier.padding(start = if (numbered) 34.dp else 60.dp), color = palette.separator)
        }
        if (tracks.isEmpty() && folders.isEmpty()) Text(tr("Empty"), style = Typo.caption, color = palette.secondary, modifier = Modifier.padding(top = 20.dp))
    }
}

@Composable
private fun ArtistBody(topTracks: List<MAItem>, albums: List<MAItem>) {
    val m = music()
    val expandable = albums.filter { it.canExpand }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (topTracks.isNotEmpty()) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                MusicSectionHeader(tr("Tracks"))
                val shown = topTracks.take(10)
                val current = m.current(shown)
                shown.forEach { MAItemRow(it, current = if (current?.id == it.id) current.playing else null, sourceIcons = true, playingFrom = current?.source) }
            }
        }
        if (expandable.isNotEmpty()) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MusicSectionHeader(tr("Albums"))
                AdaptiveGrid(expandable)
            }
        }
    }
}
