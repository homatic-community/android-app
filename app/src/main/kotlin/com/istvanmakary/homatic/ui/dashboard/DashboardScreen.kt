package com.istvanmakary.homatic.ui.dashboard

import com.istvanmakary.homatic.ui.common.confirm
import com.istvanmakary.homatic.ui.common.toggled
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.DashboardInfo
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.lovelace.DashboardCompatibility
import com.istvanmakary.homatic.core.lovelace.DashboardStrategy
import com.istvanmakary.homatic.core.lovelace.Grid
import com.istvanmakary.homatic.ui.cards.CardSupport
import com.istvanmakary.homatic.ui.cards.CardView
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.DashboardContext
import com.istvanmakary.homatic.ui.LocalDashboard
import com.istvanmakary.homatic.ui.LocalScreenWidth
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.common.LoadingView
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.plugins.refreshAndDetect
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import kotlinx.coroutines.launch

/** Presents the more-info sheet for an entity (replaceable by tests / hosts). */
var MoreInfoPresenter: @Composable (entityID: String, icon: String?, onDismiss: () -> Unit) -> Unit = { id, icon, dismiss ->
    com.istvanmakary.homatic.ui.moreinfo.MoreInfoSheet(id, icon, dismiss)
}

/** Presents a Bubble pop-up as a bottom sheet (iOS `PopupSheet`). */
var PopupPresenter: @Composable (hash: String, onDismiss: () -> Unit) -> Unit = { h, d -> com.istvanmakary.homatic.ui.cards.PopupSheet(h, d) }

/**
 * One dashboard (iOS `DashboardScreen`): loads its config on every (re)connect / saved change, resolves strategies,
 * renders the selected view; pull to refresh; view picker when it has several; more-info, pop-ups, confirmations.
 */
/**
 * Once per dashboard and launch: its shape and native coverage; once per card type: the ones without a native view
 * (iOS `reportUsage`). The id is a random per-dashboard key, never a path or title.
 */
private fun reportUsage(dashboard: DashboardInfo, config: JSON, strategy: String?, status: (String) -> DashboardCompatibility.CardStatus) {
    val r = DashboardCompatibility.report(config, CardSupport.nativeTypes, status)
    Telemetry.once("Dashboard.loaded", "dashboard.${dashboard.id}", r.loadedParams(config["views"].array.orEmpty(), strategy), r.percent.toDouble())
    // Only cards nothing can render: no native view, no installed plugin, none to install.
    for ((type, n) in r.unsupported) Telemetry.once("Dashboard.unsupportedCard", "card.$type", r.unsupportedParams(type), n.toDouble())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(dashboard: DashboardInfo, onOpenDashboard: (DashboardInfo) -> Unit, isRoot: Boolean = false, onOpenUrl: (String) -> Unit = {}) {
    val store = LocalStore.current
    val ctx = remember(dashboard.id) { DashboardContext() }
    ctx.openUrl = onOpenUrl
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    ctx.haptic = { on -> if (on == null) haptics.confirm() else haptics.toggled(on) }
    val epoch by store.epoch.collectAsState()
    val versions by store.configVersions.collectAsState()
    val path = dashboard.urlPath ?: "lovelace"
    var config by remember(dashboard.id) { mutableStateOf<JSON?>(null) }
    var error by remember(dashboard.id) { mutableStateOf<String?>(null) }
    var viewIndex by remember(dashboard.id) { mutableIntStateOf(0) }
    // Views left for a subview, for its back button.
    val viewHistory = remember(dashboard.id) { mutableListOf<Int>() }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(epoch, dashboard.id, versions[path]) {
        if (epoch == 0) return@LaunchedEffect
        val started = System.currentTimeMillis()
        // A connection error (socket dropped in the background, network switch) waits for the connection and loads once
        // more instead of showing an error; a reconnect in the meantime restarts the effect anyway.
        var retry = true
        while (true) try {
            val raw = store.dashboardConfig(dashboard.urlPath)
            val c = DashboardStrategy.resolve(raw, store.entityIDs.value, { store.entity(it).value }, store::isSecondary, store::defaultDashboardInput,
                store::areaStrategyInput)
            config = c
            ctx.indexPopups(c)
            error = null
            val views = c["views"].array.orEmpty()
            AppLog.dashboard.notice("$path: ${views.size} view(s) in ${System.currentTimeMillis() - started} ms")
            if (views.isEmpty()) error = tr("This dashboard has no views.")
            // Community plugins: refresh the signed index (at most every 6 h), then offer plugins for this dashboard's
            // unknown card types – matched on the device, never sent anywhere. Off the load path.
            val plugins = com.istvanmakary.homatic.ui.plugins.PluginHosts.of(store, context)
            // Usage goes after the refresh, so plugin cards aren't reported as unsupported.
            val strategy = raw["strategy"]["type"].string
            launch {
                plugins.refreshAndDetect(c)
                reportUsage(dashboard, c, strategy) { plugins.status(it).compatibility }
            }
            break
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (retry && DashboardStrategy.isConnectionError(e)) {
                retry = false
                AppLog.dashboard.notice("$path: ${e.message}, waiting for the connection")
                if (store.connection.waitUntilConnected()) continue
            }
            AppLog.dashboard.error("$path: load failed: ${e.message}")
            Telemetry.signal("Dashboard.loadFailed", buildMap {
                put("kind", Telemetry.kind(e)); if (e is DashboardStrategy.Unsupported) put("strategy", e.type)
            })
            error = e.message ?: Telemetry.kind(e)
            break
        }
    }
    LaunchedEffect(ctx.navigateToPath) {
        // The query ("?historyBack=1") doesn't matter here.
        val p = ctx.navigateToPath?.substringBefore('?') ?: return@LaunchedEffect
        ctx.navigateToPath = null
        val views = config["views"].array.orEmpty()
        fun select(target: String) {
            val i = views.indexOfFirst { it["path"].string == target }.takeIf { it >= 0 }
                ?: target.toIntOrNull()?.takeIf { it in views.indices } ?: return
            if (i == viewIndex) return
            if (views[i]["subview"].bool == true) viewHistory += viewIndex else viewHistory.clear()
            viewIndex = i
        }
        // A relative "view-path" (the area links of generated dashboards) is a view of this dashboard.
        if (!p.startsWith("/") && views.any { it["path"].string == p }) { select(p); return@LaunchedEffect }
        val parts = p.split('/').filter { it.isNotEmpty() }
        val first = parts.firstOrNull() ?: return@LaunchedEffect
        if (first == path) select(parts.getOrNull(1) ?: return@LaunchedEffect)
        else store.dashboards.value.firstOrNull { (it.urlPath ?: "lovelace") == first }?.let(onOpenDashboard)
    }

    val views = config["views"].array.orEmpty()
    // The energy cards' period (energy-date-selection moves it) – per dashboard, like iOS `DashboardContext.energy`.
    val energy = remember(dashboard.id) { com.istvanmakary.homatic.ui.cards.EnergyPeriodState() }
    // Graph cards ask for the statistics screen (iOS `opensStatistics`).
    var statistics by remember { mutableStateOf<com.istvanmakary.homatic.ui.charts.StatisticsRequest?>(null) }
    CompositionLocalProvider(
        LocalDashboard provides ctx, com.istvanmakary.homatic.ui.cards.LocalEnergyPeriod provides energy,
        com.istvanmakary.homatic.ui.charts.LocalOpenStatistics provides { statistics = it },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val width = maxWidth.value.toDouble()
            CompositionLocalProvider(LocalScreenWidth provides width) {
                Column(Modifier.fillMaxSize()) {
                    val inSubview = views.getOrNull(minOf(viewIndex, views.size - 1))?.get("subview").bool == true
                    if (views.count { it["subview"].bool != true } > 1 || !isRoot || inSubview) {
                        TitleBar(dashboard, views, viewIndex, onSelect = { viewIndex = it; viewHistory.clear() },
                            onBack = if (inSubview) ({
                                viewIndex = viewHistory.removeLastOrNull() ?: views.indexOfFirst { it["subview"].bool != true }.coerceAtLeast(0)
                            }) else null)
                    }
                    PullToRefreshBox(isRefreshing = refreshing, onRefresh = {
                        scope.launch { refreshing = true; store.hardRefresh(); refreshing = false }
                    }, modifier = Modifier.fillMaxSize()) {
                        when {
                            views.isNotEmpty() -> {
                                val view = views[minOf(viewIndex, views.size - 1)]
                                val map = Grid.fullScreenMap(view)
                                if (map != null) {
                                    // Panel view with a map: the map fills the screen and pans; in a scroll view it would fight the scroll.
                                    CompositionLocalProvider(com.istvanmakary.homatic.ui.cards.LocalFillsPanel provides true) {
                                        CardView(map, Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp))
                                    }
                                } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                    ViewRenderer(view, Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 24.dp))
                                }
                            }
                            error != null -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                com.istvanmakary.homatic.ui.common.LoadError(error!!, Modifier.fillMaxWidth().padding(top = 120.dp))
                            }
                            else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingView() }
                        }
                    }
                }
            }
        }
        ctx.moreInfoEntity?.let { id ->
            // The domain only, never the entity (iOS `Feature.moreInfo`).
            LaunchedEffect(id) { Telemetry.signal("Feature.moreInfo", mapOf("domain" to id.substringBefore('.'))) }
            MoreInfoPresenter(id, ctx.moreInfoIcon) { ctx.moreInfoEntity = null }
        }
        statistics?.let { r ->
            com.istvanmakary.homatic.ui.statistics.StatisticsDialog(r.title, r.entities, com.istvanmakary.homatic.core.charts.StatsRange.ofHours(r.hours)) { statistics = null }
        }
        ctx.presentedPopup?.let { h -> PopupPresenter(h) { ctx.presentedPopup = null } }
        // The host's pending consent request (a new plugin on this dashboard, or the placeholder's Install), over any sheet.
        com.istvanmakary.homatic.ui.plugins.PluginConsentPresenter()
        ctx.pendingConfirmation?.let { p ->
            AlertDialog(
                onDismissRequest = { ctx.pendingConfirmation = null },
                text = { Text(p.text) },
                confirmButton = { TextButton({ p.run(); ctx.pendingConfirmation = null }) { Text(tr("Yes")) } },
                dismissButton = { TextButton({ ctx.pendingConfirmation = null }) { Text(tr("Cancel")) } },
            )
        }
    }
}

@Composable
private fun TitleBar(dashboard: DashboardInfo, views: List<JSON>, index: Int, onSelect: (Int) -> Unit, onBack: (() -> Unit)?) {
    val palette = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    val title = if (views.size > 1) views.getOrNull(index)?.get("title").string ?: dashboard.title else dashboard.title
    // A subview (an area of a generated dashboard…) isn't in the picker; its back button returns to where it was opened from.
    val pickable = views.withIndex().filter { it.value["subview"].bool != true }
    val picker = pickable.size > 1 || onBack != null
    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
        if (onBack != null) {
            androidx.compose.material3.IconButton(onBack, Modifier.align(Alignment.CenterStart)) {
                MdiIcon("mdi:arrow-left", palette.primary, 24.dp,
                    Modifier.semantics { contentDescription = tr("Back") })
            }
        }
        Row(Modifier.clickable(enabled = picker) { open = true }, verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Typo.cardTitle, color = palette.primary)
            if (picker) MdiIcon("mdi:chevron-down", palette.primary, 18.dp)
        }
        DropdownMenu(open, { open = false }) {
            pickable.forEach { (i, v) ->
                DropdownMenuItem(
                    text = { Text(v["title"].string ?: tr("View %lld", i + 1)) },
                    leadingIcon = { MdiIcon(v["icon"].string ?: "mdi:view-dashboard", palette.primary, 20.dp) },
                    onClick = { onSelect(i); open = false },
                )
            }
        }
    }
}
