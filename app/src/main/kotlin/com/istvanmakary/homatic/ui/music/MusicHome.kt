package com.istvanmakary.homatic.ui.music

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.music.MAItem
import com.istvanmakary.homatic.core.music.MAMediaType
import com.istvanmakary.homatic.core.music.MusicModel
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.glass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Room the floating search bar needs at the top of a scrolling page (iOS `safeAreaPadding(.top, 52)`). */
val SearchBarRoom = 52.dp

/** One home shelf; `isRecent` ones leave out what the quick picks already show. */
data class HomeShelf(val title: String, val items: List<MAItem>, val isRecent: Boolean)

private suspend fun <T> attempt(f: suspend () -> T): T? =
    try { f() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

/** The library home's loaded content – held above the screens, so switching to the search and back keeps it. */
class MusicHomeState {
    var shelves by mutableStateOf<List<HomeShelf>>(emptyList())
    /** Recently played albums / playlists on top; the recent shelves go on with the rest of them. */
    var quickPicks by mutableStateOf<List<MAItem>>(emptyList())
    var loaded by mutableStateOf(false)
    /** Sources the shelves were loaded for – switching one off in the settings reloads. */
    var loadedSources: Set<String>? = null
    var error by mutableStateOf<String?>(null)

    suspend fun load(m: MusicModel) {
        if (m.store.epoch.value <= 0) return
        loadedSources = m.hiddenSources.value
        val r = coroutineScope {
            val recent = async { attempt { m.library(MAMediaType.album, orderBy = "last_played_desc", limit = 15) } }
            val recentLists = async { attempt { m.library(MAMediaType.playlist, orderBy = "last_played_desc", limit = 10) } }
            val favPlaylists = async { attempt { m.library(MAMediaType.playlist, favorite = true, limit = 20) } }
            val favAlbums = async { attempt { m.library(MAMediaType.album, favorite = true, limit = 20) } }
            val favRadio = async { attempt { m.library(MAMediaType.radio, favorite = true, limit = 20) } }
            val favArtists = async { attempt { m.library(MAMediaType.artist, favorite = true, limit = 20) } }
            listOf(Triple(tr("Recently played albums"), recent.await(), true), Triple(tr("Recent playlists"), recentLists.await(), true),
                Triple(tr("Favorite playlists"), favPlaylists.await(), false), Triple(tr("Favorite albums"), favAlbums.await(), false),
                Triple(tr("Favorite radio"), favRadio.await(), false), Triple(tr("Favorite artists"), favArtists.await(), false))
        }
        // Albums and playlists in turns, an even count so the grid has no hole.
        val recentAlbums = r[0].second.orEmpty()
        val recentLists = r[1].second.orEmpty()
        var picks = mutableListOf<MAItem>()
        for (i in 0 until maxOf(recentAlbums.size, recentLists.size)) {
            for (list in listOf(recentAlbums, recentLists)) if (i < list.size && picks.none { it.id == list[i].id }) picks += list[i]
        }
        picks = picks.take(6).toMutableList()
        if (picks.size < 4) picks.clear() else if (picks.size % 2 == 1) picks.removeAt(picks.lastIndex)
        quickPicks = picks
        val picked = picks.map { it.id }.toSet()
        val own = r.mapNotNull { (t, items, isRecent) ->
            val rest = items.orEmpty().filter { !isRecent || it.id !in picked }
            if (rest.isEmpty()) null else HomeShelf(t, rest, isRecent)
        }
        shelves = own
        error = if (r.all { it.second == null }) tr("The Music Assistant library is unavailable.") else null
        loaded = true
        // Streaming recommendations (Tidal mixes etc.) and MA's library shelves – slower; mixes take the hero spot
        // under the quick picks, MA's shelves go last.
        val (recs, ma) = coroutineScope {
            val a = async { m.recommendations() }
            val b = async { m.libraryShelves() }
            a.await() to b.await()
        }
        if (recs.isEmpty() && ma.isEmpty()) return
        val recShelves = recs.map { HomeShelf(it.title, it.items, false) }
        val mixes = recShelves.filter { it.title.contains("mix", ignoreCase = true) }
        val rest = recShelves.filter { !it.title.contains("mix", ignoreCase = true) }
        shelves = mixes + own + rest + ma.map { HomeShelf(it.title, it.items, false) }
    }
}

// MARK: - Library home

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicLibraryHome(state: MusicHomeState, topInset: Dp, modifier: Modifier = Modifier) {
    val m = music()
    val store = LocalStore.current
    val nav = LocalMusicNav.current
    val palette = LocalPalette.current
    val epoch by store.epoch.collectAsState()
    val hidden by m.hiddenSources.collectAsState()
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(epoch, hidden) {
        if (!state.loaded || state.shelves.isEmpty() || state.loadedSources != hidden) state.load(m)
    }
    PullToRefreshBox(refreshing, { scope.launch { refreshing = true; try { state.load(m) } finally { refreshing = false } } }, modifier) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp + topInset, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            if (state.quickPicks.isNotEmpty()) item("picks") { MAQuickPicks(state.quickPicks, Modifier.padding(horizontal = 16.dp).padding(top = 6.dp)) }
            val styles = MAShelfStyle.styles(state.shelves.map { it.items })
            state.shelves.forEachIndexed { i, shelf -> item("shelf$i") { MAItemShelf(shelf.title, shelf.items, styles[i]) } }
            if (!state.loaded) item("spinner") {
                Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = palette.secondary) }
            } else if (state.error != null && state.shelves.isEmpty()) item("error") {
                Text(state.error!!, style = Typo.caption, color = palette.secondary, modifier = Modifier.padding(horizontal = 16.dp))
            }
            item("library") {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    MusicSectionHeader(tr("Library"), Modifier.padding(bottom = 4.dp))
                    val cats = listOf(MAMediaType.artist, MAMediaType.album, MAMediaType.track, MAMediaType.playlist, MAMediaType.radio, MAMediaType.podcast)
                    cats.forEach { t ->
                        Row(Modifier.fillMaxWidth().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { nav.open(t) }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) { MdiIcon(t.symbol, Theme.accent, 24.dp) }
                            Text(t.title, Modifier.weight(1f), style = Body17, color = palette.primary)
                            MdiIcon("mdi:chevron-right", palette.tertiary, 18.dp)
                        }
                        if (t != cats.last()) HorizontalDivider(Modifier.padding(start = 42.dp), color = palette.separator)
                    }
                }
            }
        }
    }
}

// MARK: - Search

/** What was typed, no search yet: recent searches (or the hint). */
@Composable
fun MusicRecentSearches(onPick: (String) -> Unit, topInset: Dp, modifier: Modifier = Modifier) {
    val m = music()
    val palette = LocalPalette.current
    val recent by m.recentSearches.collectAsState()
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = topInset, start = 16.dp, end = 16.dp)) {
        if (recent.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MdiIcon("mdi:magnify", palette.secondary, 44.dp)
                Text(tr("Search music"), style = Typo.sectionTitle, color = palette.primary)
                Text(tr("Artists, albums, tracks, playlists and radio – in the library and from providers."), style = Typo.rowName, color = palette.secondary, textAlign = TextAlign.Center)
            }
        } else {
            MusicSectionHeader(tr("Recent searches")) { TextButton({ m.clearRecentSearches() }) { Text(tr("Clear"), style = Typo.header, color = Theme.accent) } }
            recent.forEach { s ->
                Row(Modifier.fillMaxWidth().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onPick(s) }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MdiIcon("mdi:clock-time-four-outline", palette.secondary, 20.dp)
                    Text(s, Modifier.weight(1f), style = Typo.rowName, color = palette.primary)
                }
                HorizontalDivider(color = palette.separator)
            }
        }
    }
}

private val searchTypes = listOf(MAMediaType.artist, MAMediaType.album, MAMediaType.track, MAMediaType.playlist, MAMediaType.radio)

/** Search results: type chips, then a section per type (or one filtered list). */
@Composable
fun MusicSearchResults(query: String, topInset: Dp, modifier: Modifier = Modifier) {
    val m = music()
    val palette = LocalPalette.current
    val still = com.istvanmakary.homatic.ui.LocalStillFrames.current
    var filter by remember { mutableStateOf<MAMediaType?>(null) }
    var results by remember { mutableStateOf<Map<MAMediaType, List<MAItem>>>(emptyMap()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(query, filter) {
        if (query.isEmpty()) { results = emptyMap(); error = null; return@LaunchedEffect }
        if (!still) delay(350)
        loading = true
        try {
            results = m.search(query, filter?.let { listOf(it) } ?: searchTypes, false, if (filter == null) 10 else 50)
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = e.message
        } finally { loading = false }
    }
    // Opening a result (or leaving the search) keeps the query among the recent ones.
    androidx.compose.runtime.DisposableEffect(query) { onDispose { m.rememberSearch(query) } }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp + topInset, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item("chips") {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Chip(tr("All"), filter == null) { filter = null } }
                items(searchTypes) { t -> Chip(t.chip, filter == t) { filter = t } }
            }
        }
        error?.let { e -> item("error") { Text(e, style = Typo.caption, color = palette.secondary, modifier = Modifier.padding(horizontal = 16.dp)) } }
        if (loading && results.isEmpty()) item("loading") {
            Box(Modifier.fillMaxWidth().padding(top = 30.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = palette.secondary) }
        } else if (!loading && results.values.all { it.isEmpty() } && error == null) item("none") {
            Column(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MdiIcon("mdi:magnify", palette.secondary, 44.dp)
                Text(tr("No results"), style = Typo.sectionTitle, color = palette.primary)
                Text(query, style = Typo.rowName, color = palette.secondary)
            }
        }
        val f = filter
        if (f != null) {
            items(results[f].orEmpty(), key = { it.uri }) { MAItemRow(it, Modifier.padding(horizontal = 16.dp), showSource = true) }
        } else {
            for (t in searchTypes) {
                val list = results[t].orEmpty()
                if (list.isEmpty()) continue
                item("section-${t.raw}") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        MusicSectionHeader(t.title, Modifier.padding(horizontal = 16.dp)) {
                            if (list.size > 5) TextButton({ filter = t }) { Text(tr("See all"), style = Typo.header, color = Theme.accent) }
                        }
                        if (t == MAMediaType.artist || t == MAMediaType.album || t == MAMediaType.playlist) {
                            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                                items(list, key = { it.uri }) { MAItemTile(it, size = 120.dp, showSource = true) }
                            }
                        } else {
                            list.take(5).forEach { MAItemRow(it, Modifier.padding(horizontal = 16.dp), showSource = true) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Chip(title: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Text(title, Modifier.clip(RoundedChip).pill(selected).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 7.dp), style = Typo.header, color = if (selected) androidx.compose.ui.graphics.Color.White else palette.primary)
}

/** Own search bar (like Safari's): a capsule with a clear button and, while searching, Cancel. */
@Composable
fun MusicSearchBar(query: String, onQuery: (String) -> Unit, active: Boolean, onActive: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val m = LocalMusic.current
    val palette = LocalPalette.current
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.weight(1f).height(44.dp).glass(palette, RoundedCornerShape(50)).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MdiIcon("mdi:magnify", palette.secondary, 22.dp)
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text(tr("Artists, albums, tracks"), style = Body17, color = palette.secondary.copy(alpha = 0.6f))
                BasicTextField(query, onQuery, Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { if (it.isFocused) onActive(true) }, singleLine = true,
                    textStyle = Typo.rowName.copy(fontSize = androidx.compose.ui.unit.TextUnit(17f, androidx.compose.ui.unit.TextUnitType.Sp), color = palette.primary),
                    cursorBrush = SolidColor(Theme.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onSearch = { m.rememberSearch(query); keyboard?.hide() }))
            }
            if (query.isNotEmpty()) {
                Box(Modifier.size(24.dp).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onQuery("") }, contentAlignment = Alignment.Center) {
                    MdiIcon("mdi:close-circle", palette.secondary, 20.dp)
                }
            }
        }
        if (active || query.isNotEmpty()) {
            Text(tr("Cancel"), style = Body17, color = Theme.accent,
                modifier = Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    onQuery(""); focusManager.clearFocus(); onActive(false)
                })
        }
    }
}

// MARK: - Library category (paged)

private const val PAGE_SIZE = 50

/** One library category, paged; sort / favourites menu in the bar ([MusicLibraryMenu]), filter field on top. */
@Composable
fun MusicLibraryList(type: MAMediaType, order: String, favoritesOnly: Boolean, modifier: Modifier = Modifier) {
    val m = music()
    val palette = LocalPalette.current
    val hidden by m.hiddenSources.collectAsState()
    var items by remember { mutableStateOf<List<MAItem>>(emptyList()) }
    var done by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var filterText by remember { mutableStateOf("") }
    var generation by remember { mutableIntStateOf(0) }

    suspend fun page(gen: Int) {
        if (loading) return
        loading = true
        val r = try { m.library(type, favoritesOnly.takeIf { it }, order, filterText, PAGE_SIZE, items.size) } catch (e: CancellationException) { loading = false; throw e } catch (_: Throwable) { emptyList() }
        if (gen != generation) return
        loading = false
        val known = items.map { it.id }.toSet()
        items = items + r.filter { it.id !in known }
        if (r.size < PAGE_SIZE) done = true
    }
    LaunchedEffect(order, favoritesOnly, filterText, hidden) {
        if (filterText.isNotEmpty()) delay(300)
        generation++
        items = emptyList(); done = false; loading = false
        page(generation)
    }
    val grid = type == MAMediaType.artist || type == MAMediaType.album || type == MAMediaType.playlist
    val rowState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val nearEnd by remember(grid) {
        derivedStateOf {
            val last = if (grid) gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index else rowState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            last != null && last >= items.size - 1
        }
    }
    LaunchedEffect(nearEnd, items.size, done) { if (nearEnd && !done && !loading && items.isNotEmpty()) page(generation) }

    @Composable fun filterField() {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(12.dp)).background(palette.secondary.copy(alpha = 0.12f)).padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MdiIcon("mdi:filter-variant", palette.secondary, 20.dp)
            Box(Modifier.weight(1f)) {
                if (filterText.isEmpty()) Text(tr("Filter"), style = Typo.rowName, color = palette.secondary.copy(alpha = 0.6f))
                BasicTextField(filterText, { filterText = it }, Modifier.fillMaxWidth(), singleLine = true, textStyle = Typo.rowName.copy(color = palette.primary),
                    cursorBrush = SolidColor(Theme.accent), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None))
            }
        }
    }
    @Composable fun footer() {
        if (loading) Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = palette.secondary) }
        else if (done && items.isEmpty()) Column(Modifier.fillMaxWidth().padding(top = 30.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            MdiIcon(type.symbol, palette.secondary, 44.dp)
            Text(tr("No results"), style = Typo.sectionTitle, color = palette.primary)
        }
    }
    if (grid) {
        LazyVerticalGrid(GridCells.Adaptive(150.dp), modifier.fillMaxSize(), gridState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) { filterField() }
            items(items, key = { it.uri }) { MAItemTile(it, size = null) }
            item(span = { GridItemSpan(maxLineSpan) }) { footer() }
        }
    } else {
        LazyColumn(modifier.fillMaxSize(), rowState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
            item { filterField() }
            items(items, key = { it.uri }) { MAItemRow(it) }
            item { footer() }
        }
    }
}

/** Sort + favourites-only menu of a library page (iOS toolbar `Menu`). */
@Composable
fun MusicLibraryMenu(order: String, onOrder: (String) -> Unit, favoritesOnly: Boolean, onFavorites: (Boolean) -> Unit) {
    val palette = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    val orders = listOf("name" to tr("Name"), "timestamp_added_desc" to tr("Recently added"), "last_played_desc" to tr("Recently played"), "play_count_desc" to tr("Most played"))
    Box {
        Box(Modifier.size(44.dp).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { open = true }, contentAlignment = Alignment.Center) {
            MdiIcon("mdi:sort-variant", palette.primary, 24.dp)
        }
        DropdownMenu(open, { open = false }) {
            Text(tr("Sort by"), style = Typo.caption, color = palette.secondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            orders.forEach { (id, title) ->
                DropdownMenuItem(text = { Text(title, color = if (id == order) Theme.accent else palette.primary) },
                    trailingIcon = { if (id == order) MdiIcon("mdi:check", Theme.accent, 18.dp) }, onClick = { onOrder(id); open = false })
            }
            HorizontalDivider(color = palette.separator)
            DropdownMenuItem(text = { Text(tr("Favorites only"), color = if (favoritesOnly) Theme.accent else palette.primary) },
                leadingIcon = { MdiIcon("mdi:heart", if (favoritesOnly) Pink else palette.secondary, 20.dp) },
                trailingIcon = { if (favoritesOnly) MdiIcon("mdi:check", Theme.accent, 18.dp) }, onClick = { onFavorites(!favoritesOnly); open = false })
        }
    }
}
