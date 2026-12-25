package com.istvanmakary.homatic.ui.plugins

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.istvanmakary.homatic.BuildConfig
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.plugins.host.PluginHost
import com.istvanmakary.homatic.plugins.install.InstalledPlugin
import com.istvanmakary.homatic.plugins.install.PluginMount
import com.istvanmakary.homatic.plugins.render.PluginText
import com.istvanmakary.homatic.plugins.runtime.PluginDashboard
import com.istvanmakary.homatic.plugins.runtime.PluginRoot
import com.istvanmakary.homatic.ui.LocalDashboard
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.cards.Card
import com.istvanmakary.homatic.ui.cards.PlaceholderCard
import com.istvanmakary.homatic.ui.cards.runAction
import com.istvanmakary.homatic.ui.cards.CardSupport
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import java.util.WeakHashMap
import kotlin.math.roundToInt

/**
 * The per-store [PluginHost] (`HAStore` has no `plugins` property): created on first use with the app's `filesDir` /
 * `cacheDir`, never for a store that is already gone.
 */
object PluginHosts {
    private val hosts = WeakHashMap<HAStore, PluginHost>()

    fun of(store: HAStore, context: Context): PluginHost = synchronized(hosts) {
        hosts.getOrPut(store) {
            val app = context.applicationContext
            PluginHost.make(store, app.filesDir, app.cacheDir).also {
                it.nativeCardTypes = { CardSupport.nativeTypes }
                // Debug builds: the registry channel chosen under Community extensions.
                if (BuildConfig.DEBUG_TOOLS) it.channelProvider = { debugChannel(app) }
            }
        }
    }

    /** Memory pressure: every live host ends the JS contexts of plugins without a visible card. */
    fun trimMemory() {
        val live = synchronized(hosts) { hosts.values.toList() }
        for (h in live) h.trimMemory()
    }

    /** Sign-out / server switch: the store's host ends its sessions. */
    fun release(store: HAStore) {
        synchronized(hosts) { hosts.remove(store) }?.close()
    }
}

/** The current store's plugin host. */
@Composable
fun rememberPluginHost(): PluginHost {
    val store = LocalStore.current
    val context = LocalContext.current
    return remember(store) { PluginHosts.of(store, context) }
}

/**
 * The installed, enabled plugin that renders `type` at `mount` (an entities-card row or a tile feature; null: none), following
 * installs and removals. Rows and features: `if (plugin != null) PluginCardView(config, plugin, placement = mount, entity = …)`.
 */
@Composable
fun rememberInstalledPlugin(type: String?, mount: PluginMount): InstalledPlugin? {
    val host = rememberPluginHost()
    val installed by host.installedFlow.collectAsState()
    if (type == null || !type.startsWith("custom:")) return null
    return remember(installed, type, mount) { (host.status(type, mount) as? PluginHost.CardStatus.Installed)?.plugin }
}

/** Refresh the signed index (at most every 6 h), then offer plugins for this dashboard's unknown card types (iOS `DashboardScreen.load`). */
suspend fun PluginHost.refreshAndDetect(config: JSON) {
    try {
        refresh()
        detect(config)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        com.istvanmakary.homatic.core.AppLog.metrics.error("plugin refresh failed: ${e::class.simpleName}")
    }
}

/** Owns the root for the card's time in the composition; unmounts when it leaves (iOS `RootHandle`). */
private class RootHandle : RememberObserver {
    var root by mutableStateOf<PluginRoot?>(null)
    var failure by mutableStateOf<String?>(null)
    override fun onRemembered() {}
    override fun onForgotten() { root?.unmount() }
    override fun onAbandoned() { root?.unmount() }
}

/**
 * A card rendered by a community plugin: cached first paint at once, then the live tree; the error state when the plugin
 * fails, hangs, is revoked or switched off. Output is clipped to the card – plugins can't draw outside it.
 * `placement` row / feature: drawn inside their host card (no card surface of their own); `entity`: a tile feature's entity.
 */
@Composable
fun PluginCardView(
    config: JSON,
    plugin: InstalledPlugin,
    modifier: Modifier = Modifier,
    placement: PluginMount = PluginMount.card,
    entity: String? = null,
) {
    val host = rememberPluginHost()
    val store = LocalStore.current
    val dashboard = LocalDashboard.current
    val dark = LocalPalette.current.dark
    val handle = remember { RootHandle() }
    val lastErrors by host.lastInstallError.collectAsState()

    LaunchedEffect(config) {
        val r0 = handle.root
        if (r0 != null && r0.error == null) {
            r0.dashboard = PluginDashboard { a, d, e, s -> runAction(a, d, e, null, s ?: "plugin", store, dashboard) }
            r0.update(config)
            return@LaunchedEffect
        }
        r0?.unmount()
        val r = host.mount(config, plugin, placement, entity)
        r?.dashboard = PluginDashboard { a, d, e, s -> runAction(a, d, e, null, s ?: "plugin", store, dashboard) }
        r?.setTheme(dark)
        r?.setVisible(true)
        handle.root = r
        handle.failure = if (r == null) lastErrors[plugin.id] ?: tr("This card couldn't be started.") else null
    }
    LaunchedEffect(dark, handle.root) { handle.root?.setTheme(dark) }
    // Visible while the card is on screen and the app is in front.
    val owner = LocalLifecycleOwner.current
    val root = handle.root
    DisposableEffect(root, owner) {
        val update = { root?.setVisible(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
        update()
        val obs = LifecycleEventObserver { _, _ -> update() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs); root?.setVisible(false) }
    }

    val chrome = placement == PluginMount.card
    Box(modifier) {
        when {
            root != null -> PluginRootView(root, plugin.name, chrome)
            handle.failure != null -> PluginErrorCard(plugin.name, handle.failure!!)
            chrome -> Card { Spacer(Modifier.height(48.dp)) }
            else -> Spacer(Modifier.height(32.dp))
        }
    }
}

/** The root's tree with its environment: callbacks (off while the cached paint shows), capabilities, config, layout reports. */
@Composable
fun PluginRootView(root: PluginRoot, name: String, chrome: Boolean = true) {
    val error by root.errorFlow.collectAsState()
    if (error != null) {
        PluginErrorCard(name, error!!)
        return
    }
    val showingCache by root.showingCacheFlow.collectAsState()
    val rootIds by root.tree.rootFlow.collectAsState()
    val reserved by root.reservedHeight.collectAsState()
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    LaunchedEffect(configuration.screenWidthDp, configuration.screenHeightDp) {
        root.setLayout(viewport = configuration.screenWidthDp.toDouble() to configuration.screenHeightDp.toDouble())
    }
    val dispatch: PluginDispatch? = if (showingCache) null else { cb, payload -> root.dispatch(cb, payload) }
    val ctx = remember(root) { PluginContext(root.caps, root.config, { root.hadRecentInteraction }) }
    // minWidth 0 / clipped: content that can't shrink is clipped to the card instead of widening the dashboard column.
    val body = @Composable {
        CompositionLocalProvider(LocalPluginDispatch provides dispatch, LocalPluginContext provides ctx) {
            PluginTreeView(
                root.tree,
                Modifier.fillMaxWidth().then(if (rootIds.isEmpty()) Modifier.heightIn(min = (reserved - 24).coerceAtLeast(0.0).dp) else Modifier)
                    .clipToBounds()
                    // useLayout: the card's content width and the window it's in.
                    .onSizeChanged { s ->
                        root.setLayout(width = with(density) { s.width.toDp().value.toDouble() })
                        if (rootIds.isNotEmpty()) root.reservedHeight.value = with(density) { s.height.toDp().value.toDouble() }
                    },
            )
        }
    }
    if (chrome) Card { body() } else body()
}

@Composable
fun PluginErrorCard(name: String, message: String, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    Card(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MdiIcon("mdi:alert-outline", palette.secondary.let { androidx.compose.ui.graphics.Color(0xFFFF9F0A) }, 22.dp)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, style = Typo.rowValue, color = palette.primary)
                Text(PluginText.sanitize(message, 300), style = Typo.caption, color = palette.secondary, maxLines = 3)
            }
        }
    }
}

/**
 * A card type without a native view (iOS `CardView` default branch): the installed plugin's card; a blocked one's error;
 * with an Install button when a community plugin offers it; else the plain placeholder.
 */
@Composable
fun PluginOrPlaceholderCard(config: JSON, modifier: Modifier = Modifier) {
    val type = config["type"].string ?: ""
    val host = rememberPluginHost()
    // Status depends on what is installed and on the signed index (loaded / expired): follow both.
    val installed by host.installedFlow.collectAsState()
    val registry by host.registry.statusFlow.collectAsState()
    val status = remember(installed, registry, type) { host.status(type) }
    when (status) {
        is PluginHost.CardStatus.Installed -> PluginCardView(config, status.plugin, modifier)
        else -> PluginPlaceholderCard(type, config, modifier)
    }
}

/** The placeholder for a card type without a native view: with an Install button when a community plugin offers it. */
@Composable
fun PluginPlaceholderCard(type: String, config: JSON, modifier: Modifier = Modifier) {
    val host = rememberPluginHost()
    val installed by host.installedFlow.collectAsState()
    val registry by host.registry.statusFlow.collectAsState()
    val installing by host.installing.collectAsState()
    val errors by host.lastInstallError.collectAsState()
    val palette = LocalPalette.current
    when (val status = remember(installed, registry, type) { host.status(type) }) {
        is PluginHost.CardStatus.Available -> {
            val entry = status.entry
            Card(modifier) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MdiIcon("mdi:puzzle-outline", Theme.accent, 22.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(entry.name, style = Typo.rowValue, color = palette.primary)
                        // Details (verification, download) are in the log; the user only needs to know it didn't happen.
                        if (errors[entry.id] != null) Text(tr("Couldn't install this plugin. Try again later."), style = Typo.caption, color = androidx.compose.ui.graphics.Color(0xFFFF453A))
                        else Text(tr("A community plugin can show this card"), style = Typo.caption, color = palette.secondary)
                    }
                    Spacer(Modifier.width(8.dp))
                    if (entry.id in installing) CircularProgressIndicator(Modifier.height(22.dp).width(22.dp), strokeWidth = 2.dp, color = palette.secondary)
                    else PluginSmallButton(tr("Install")) { host.requestConsent(entry, listOf(config)) }
                }
            }
        }
        is PluginHost.CardStatus.Blocked -> PluginErrorCard(status.plugin.name, status.reason, modifier)
        PluginHost.CardStatus.Incompatible -> PlaceholderCard(type, note = tr("Needs a newer version of the app"), modifier = modifier)
        else -> PlaceholderCard(type, modifier = modifier)
    }
}

/** A small bordered button (iOS `.buttonStyle(.bordered).controlSize(.small)`). */
@Composable
internal fun PluginSmallButton(title: String, onClick: () -> Unit) {
    Box(
        Modifier.clip8().androidxClickable(onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) { Text(title, style = androidx.compose.ui.text.TextStyle(fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = Theme.accent) }
}

private fun Modifier.clip8(): Modifier = this.then(Modifier.clip(RoundedCornerShape(8.dp)).background(Theme.accent.copy(alpha = 0.15f)))
private fun Modifier.androidxClickable(onClick: () -> Unit): Modifier = this.then(Modifier.clickable(onClick = onClick))

/** Every dashboard's compatibility report with community plugins counted (iOS `DashboardCompatibility.load`). */
suspend fun loadCompatibilityReports(store: HAStore, context: Context): Map<String, com.istvanmakary.homatic.core.lovelace.DashboardCompatibility.Report> {
    val host = PluginHosts.of(store, context)
    return com.istvanmakary.homatic.core.onboarding.Onboarding.loadReports(
        store, CardSupport.nativeTypes, plugins = { host.status(it).compatibility }, beforeScan = { host.refresh() },
    )
}
