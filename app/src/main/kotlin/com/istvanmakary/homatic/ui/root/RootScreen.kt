package com.istvanmakary.homatic.ui.root

import com.istvanmakary.homatic.ui.common.reject
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.activity.compose.BackHandler
import androidx.compose.material3.IconButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.istvanmakary.homatic.core.Telemetry
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.AppSettings
import com.istvanmakary.homatic.core.DashboardInfo
import com.istvanmakary.homatic.core.DashboardOrder
import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.common.ConnectionIndicator
import com.istvanmakary.homatic.ui.common.ErrorToast
import com.istvanmakary.homatic.ui.common.LoadingView
import com.istvanmakary.homatic.ui.dashboard.DashboardScreen
import com.istvanmakary.homatic.ui.feedback.FeedbackOffer
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.profile.ProfileHost
import com.istvanmakary.homatic.ui.theme.AppBackground
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme

/** The Music screen (phase 4) plugs in here; the Profile tab is [ProfileHost] (it pushes its own settings pages). */
var MusicScreenContent: @Composable () -> Unit = { com.istvanmakary.homatic.ui.music.MusicRoot() }
var ProfileContent: @Composable (others: List<DashboardInfo>, onOpen: (DashboardInfo) -> Unit, onSignOut: () -> Unit, settings: AppSettings) -> Unit =
    { others, onOpen, onSignOut, settings -> ProfileHost(others, onOpen, onSignOut, settings) }

/**
 * Signed in (iOS `RootView`): loading until the dashboards are in, then the bottom bar with up to 4 dashboards + Profile,
 * the connection capsule over everything and the action snackbar.
 */
@Composable
fun RootScreen(store: HAStore, settings: AppSettings, onSignOut: () -> Unit, onOpenUrl: (String) -> Unit, onSignedInAgain: (com.istvanmakary.homatic.core.Credentials) -> Unit = {}) {
    val dashboards by store.dashboards.collectAsState()
    val needsLogin by store.connection.needsLogin.collectAsState()
    // A failed action buzzes once (iOS error notification), here and not in the toast, which several windows may show.
    val failedToast by store.toast.collectAsState()
    val rootHaptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    LaunchedEffect(failedToast?.id) { if (failedToast != null) rootHaptics.reject() }
    val status by store.connection.status.collectAsState()
    var connectFailed by remember { mutableStateOf(false) }
    LaunchedEffect(status) { if (status is HAConnection.Status.Failed) connectFailed = true }
    var tab by rememberSaveable { mutableStateOf("") }
    var pushed by remember { mutableStateOf<DashboardInfo?>(null) }
    val ordered = DashboardOrder.apply(dashboards, settings.dashboardOrder)
    val tabs = DashboardOrder.tabs(ordered)
    val others = ordered.filter { d -> tabs.none { it.id == d.id } }
    var showServerSettings by remember { mutableStateOf(false) }
    // Once per launch: the home's shape as buckets (iOS App.home).
    val epoch by store.epoch.collectAsState()
    LaunchedEffect(epoch) {
        if (epoch <= 0) return@LaunchedEffect
        Telemetry.once("App.home", "app.home", mapOf("entities" to Telemetry.bucket(store.entityIDs.value.size),
            "dashboards" to Telemetry.bucket(store.dashboards.value.size), "music" to store.music.value.available.toString(),
            "route" to (store.connection.route.value?.name ?: "-")))
    }
    // A dashboard pushed from Profile: system back returns to the list (iOS NavigationStack).
    BackHandler(enabled = tab == PROFILE && pushed != null) { pushed = null }
    fun open(d: DashboardInfo) {
        settings.lastDashboard = d.id
        if (tabs.any { it.id == d.id }) { tab = d.id; pushed = null } else { tab = PROFILE; pushed = d }
    }
    LaunchedEffect(dashboards) {
        if (tab.isNotEmpty() || dashboards.isEmpty()) return@LaunchedEffect
        ordered.firstOrNull { it.id == settings.lastDashboard }?.let(::open) ?: run { tab = tabs.firstOrNull()?.id ?: PROFILE }
    }

    CompositionLocalProvider(LocalStore provides store) {
        AppBackground(Modifier.fillMaxSize()) {
            when {
                needsLogin -> ReloginScreen(store.credentials, onSignedInAgain, onSignOut)
                dashboards.isEmpty() && showServerSettings -> {
                    BackHandler { showServerSettings = false }
                    com.istvanmakary.homatic.ui.profile.ServerSettingsHost { showServerSettings = false }
                }
                dashboards.isEmpty() -> Column(Modifier.fillMaxSize().padding(horizontal = 32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    LoadingView(statusText(status))
                    if (connectFailed) {
                        OutlinedButton({ showServerSettings = true }, Modifier.padding(top = 16.dp)) { Text(tr("Server settings")) }
                        TextButton(onSignOut, Modifier.padding(top = 4.dp), colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = androidx.compose.material3.MaterialTheme.colorScheme.error)) { Text(tr("Sign out")) }
                    }
                }
                else -> Scaffold(
                    containerColor = Color.Transparent,
                    bottomBar = { BottomBar(tabs, tab) { id -> tab = id; pushed = null; tabs.firstOrNull { it.id == id }?.let { settings.lastDashboard = it.id } } },
                ) { inner ->
                    Box(Modifier.fillMaxSize().padding(inner).statusBarsPadding()) {
                        val d = if (tab == PROFILE) pushed else tabs.firstOrNull { it.id == tab }
                        when {
                            d?.kind == DashboardInfo.Kind.music -> MusicScreenContent()
                            d != null -> {
                                DashboardScreen(d, ::open, isRoot = tab != PROFILE, onOpenUrl = onOpenUrl)
                                // Pushed from Profile: a back arrow in the title bar (the title bar itself is the dashboard's).
                                if (tab == PROFILE) IconButton({ pushed = null }, Modifier.align(Alignment.TopStart)) {
                                    MdiIcon("mdi:arrow-left", LocalPalette.current.primary, 24.dp, Modifier.semantics { contentDescription = tr("Back") })
                                }
                            }
                            else -> ProfileContent(others, ::open, onSignOut, settings)
                        }
                        ConnectionIndicator(Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
                        FeedbackOffer({ store.connection.haVersion }, Modifier.align(Alignment.TopCenter))
                        if (!com.istvanmakary.homatic.ui.common.ToastHosts.sheetOpen) ErrorToast(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomBar(tabs: List<DashboardInfo>, selected: String, onSelect: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    @Composable fun icon(name: String, on: Boolean) = MdiIcon(name, if (on) scheme.onSecondaryContainer else scheme.onSurfaceVariant, 24.dp)
    NavigationBar {
        tabs.forEach { d ->
            NavigationBarItem(selected = selected == d.id, onClick = { onSelect(d.id) },
                icon = { icon(d.icon ?: "mdi:view-dashboard", selected == d.id) },
                label = { Text(d.title, maxLines = 1) })
        }
        NavigationBarItem(selected = selected == PROFILE, onClick = { onSelect(PROFILE) },
            icon = { icon("mdi:account-circle", selected == PROFILE) },
            label = { Text(tr("Profile")) })
    }
}

private fun statusText(s: HAConnection.Status): String = when (s) {
    is HAConnection.Status.Failed -> s.message
    HAConnection.Status.Connecting -> tr("Connecting…")
    else -> tr("Loading…")
}

private const val PROFILE = "_profil"


/**
 * The refresh token was revoked in HA (iOS `ReloginView`): sign in again on the same addresses – the account's data,
 * installed plugins and settings stay – or sign out.
 */
@Composable
private fun ReloginScreen(credentials: com.istvanmakary.homatic.core.Credentials, onSignedIn: (com.istvanmakary.homatic.core.Credentials) -> Unit, onSignOut: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var signingIn by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(horizontal = 32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        com.istvanmakary.homatic.ui.icons.MdiIcon("mdi:account-alert-outline", androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant, 44.dp)
        Text(tr("The session has expired. Please sign in again."), style = androidx.compose.material3.MaterialTheme.typography.bodyLarge, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurface, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(top = 14.dp))
        error?.let { Text(it, color = androidx.compose.material3.MaterialTheme.colorScheme.error, style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 8.dp)) }
        androidx.compose.material3.Button(
            onClick = {
                error = null; signingIn = true
                scope.launch {
                    try {
                        com.istvanmakary.homatic.platform.LoginBroker.signIn(ctx, credentials)?.let(onSignedIn)
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                        error = com.istvanmakary.homatic.core.ClientCertificate.explain(e) ?: e.message ?: e.toString()
                    } finally { signingIn = false }
                }
            },
            enabled = !signingIn, modifier = Modifier.padding(top = 20.dp),
        ) { if (signingIn) androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = androidx.compose.material3.MaterialTheme.colorScheme.onPrimary) else Text(tr("Sign in")) }
        TextButton(onSignOut, Modifier.padding(top = 4.dp), colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = androidx.compose.material3.MaterialTheme.colorScheme.error)) { Text(tr("Sign out")) }
    }
}
