package com.istvanmakary.homatic.ui.music

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.LaunchedEffect
import com.istvanmakary.homatic.core.Telemetry
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.istvanmakary.homatic.ui.common.HomaticTopBar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.music.MAItem
import com.istvanmakary.homatic.core.music.MAMediaType
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.AppBackground
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.glass

/** A page with the top app bar: back arrow (if any), centred title, trailing actions; the page's own background. */
@Composable
fun MusicPage(title: String, onBack: (() -> Unit)?, trailing: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        HomaticTopBar(title, onBack, actions = { trailing() })
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

/** An action of the top bar (gear, "…"). */
@Composable
fun BarButton(icon: String, description: String? = null, onClick: () -> Unit) {
    IconButton(onClick) { MdiIcon(icon, MaterialTheme.colorScheme.onSurface, 24.dp, Modifier.semantics { description?.let { contentDescription = it } }) }
}

/**
 * The Music tab (iOS `MusicScreen` + `MusicChrome`): library home with search, drill-down pages, the mini player with
 * Now Playing as a bottom sheet, and the settings sheet. `root` pins the first page (catalog: a detail page without back).
 */
@Composable
fun MusicRoot(initialQuery: String = "", root: MusicRoute? = null) {
    val store = LocalStore.current
    MusicProvider(store) { MusicRootContent(initialQuery, root) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MusicRootContent(initialQuery: String, root: MusicRoute?) {
    val m = music()
    val nav = remember { MusicNav() }
    val homeState = remember { MusicHomeState() }
    var query by remember { mutableStateOf(initialQuery) }
    var searchActive by remember { mutableStateOf(false) }
    var searchShown by remember { mutableStateOf(true) }
    var showSettings by remember { mutableStateOf(false) }
    var showNowPlaying by remember { mutableStateOf(false) }
    val q = query.trim { it == ' ' || it == '\t' }
    LaunchedEffect(Unit) { Telemetry.once("Feature.music", "Feature.music") }
    LaunchedEffect(searchActive) { if (searchActive) Telemetry.once("Feature.musicSearch", "Feature.musicSearch") }
    val route = nav.stack.lastOrNull() ?: root

    BackHandler(enabled = nav.stack.isNotEmpty() || searchActive || query.isNotEmpty()) {
        when {
            nav.stack.isNotEmpty() -> nav.back()
            else -> { query = ""; searchActive = false }
        }
    }
    // Search bar: hides while scrolling down, back on any scroll up.
    val scrollWatch = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -6f) searchShown = false else if (available.y > 6f) searchShown = true
                return Offset.Zero
            }
        }
    }

    AppBackground(Modifier.fillMaxSize()) {
        androidx.compose.runtime.CompositionLocalProvider(LocalMusicNav provides nav) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (route) {
                        null -> Column(Modifier.fillMaxSize()) {
                            CenterAlignedTopAppBar(
                                title = { MusicPlayerTitle() },
                                actions = { BarButton("mdi:cog-outline", tr("Music settings")) { showSettings = true } },
                                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer),
                            )
                            Box(Modifier.weight(1f).fillMaxWidth().nestedScroll(scrollWatch)) {
                                when {
                                    q.isNotEmpty() -> MusicSearchResults(q, SearchBarRoom)
                                    searchActive -> MusicRecentSearches({ query = it }, SearchBarRoom)
                                    else -> MusicLibraryHome(homeState, SearchBarRoom)
                                }
                                SearchBarHost(searchShown || searchActive, Modifier.align(Alignment.TopCenter)) {
                                    MusicSearchBar(query, { query = it; searchShown = true }, searchActive, { searchActive = it })
                                }
                            }
                        }
                        is MusicRoute.Category -> {
                            var order by remember(route) { mutableStateOf("name") }
                            var favorites by remember(route) { mutableStateOf(false) }
                            MusicPage(route.type.title, if (nav.stack.isNotEmpty()) ({ nav.back() }) else null, trailing = { MusicLibraryMenu(order, { order = it }, favorites, { favorites = it }) }) {
                                MusicLibraryList(route.type, order, favorites)
                            }
                        }
                        is MusicRoute.Detail -> {
                            var menu by remember(route) { mutableStateOf(false) }
                            MusicPage(route.item.name, if (nav.stack.isNotEmpty()) ({ nav.back() }) else null, trailing = {
                                Box {
                                    BarButton("mdi:dots-horizontal", tr("More")) { menu = true }
                                    MAItemMenu(route.item, menu) { menu = false }
                                }
                            }) { MusicDetailBody(route.item) }
                        }
                    }
                }
                MiniPlayer({ showNowPlaying = true }, Modifier.padding(horizontal = 12.dp).padding(bottom = 6.dp))
            }
        }
    }

    if (showSettings) {
        ModalBottomSheet({ showSettings = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Color.Transparent, dragHandle = null) {
            AppBackground(Modifier.fillMaxWidth().fillMaxHeight(0.92f).navigationBarsPadding()) { MusicSettingsSheet({ showSettings = false }) }
        }
    }
    if (showNowPlaying) {
        // Like the other sheets (more-info, pop-ups): half height first, drag up for the big cover.
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = false)
        ModalBottomSheet({ showNowPlaying = false }, sheetState = sheet, containerColor = Color.Transparent) {
            val expanded = sheet.targetValue == SheetValue.Expanded
            AppBackground(Modifier.fillMaxWidth().fillMaxHeight(if (expanded) 0.92f else 0.5f).navigationBarsPadding()) {
                NowPlayingSheetContent(expanded, openArtist = { a -> nav.open(a); showNowPlaying = false })
            }
        }
    }
}

@Composable
private fun SearchBarHost(visible: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(visible, modifier, enter = fadeIn() + slideInVertically { -it }, exit = fadeOut() + slideOutVertically { -it }) { content() }
}
