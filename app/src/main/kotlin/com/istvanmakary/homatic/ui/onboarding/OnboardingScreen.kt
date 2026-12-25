package com.istvanmakary.homatic.ui.onboarding

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import com.istvanmakary.homatic.push.PushManager
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import com.istvanmakary.homatic.AppSettings
import com.istvanmakary.homatic.HomaticApp
import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.lovelace.DashboardCompatibility
import com.istvanmakary.homatic.core.onboarding.Onboarding
import com.istvanmakary.homatic.core.onboarding.OnboardingMove
import com.istvanmakary.homatic.core.onboarding.OnboardingStep
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.cards.CardSupport
import com.istvanmakary.homatic.ui.common.LoadingView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * First launch (and after sign-out): welcome → server → Wi-Fi → notifications → music (with MA) → dashboards.
 * The store starts right after sign-in and is handed to the app at the end, so nothing loads twice.
 * `credentials`: already signed in (the app was closed mid-onboarding) – the server step shows the connection.
 * The chosen dashboard order is written to `settings` (the same preference as Profile → Dashboard order).
 */
@Composable
fun OnboardingScreen(credentials: Credentials?, settings: AppSettings, onFinished: (Credentials, HAStore) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as HomaticApp
    var welcome by remember { mutableStateOf(true) }
    var step by remember { mutableStateOf(OnboardingStep.Server) }
    var store by remember { mutableStateOf(credentials?.let { makeStore(app, it) }) }
    var reports by remember { mutableStateOf<Map<String, DashboardCompatibility.Report>?>(null) }

    val s = store
    val epoch by remember(s) { s?.epoch ?: MutableStateFlow(0) }.collectAsState()
    val music by remember(s) { s?.music ?: MutableStateFlow(HAStore.MusicInfo()) }.collectAsState()
    val dashboards by remember(s) { s?.dashboards ?: MutableStateFlow(emptyList()) }.collectAsState()
    val entityIDs by remember(s) { s?.entityIDs ?: MutableStateFlow(emptyList()) }.collectAsState()
    val connection by remember(s) { s?.connection?.status ?: MutableStateFlow<HAConnection.Status>(HAConnection.Status.Disconnected) }.collectAsState()
    val loaded = epoch > 0
    val steps = Onboarding.visibleSteps(loaded, music.available, step, s?.credentials?.viaVPN == true)

    LaunchedEffect(s) {
        s ?: return@LaunchedEffect
        s.start()
        app.network.path.collect { p -> p?.let { s.connection.pathChanged(it) } }
    }
    LaunchedEffect(s, epoch) {
        if (s == null || !loaded) return@LaunchedEffect
        // Waited on the music step and there is no MA: straight on.
        Onboarding.afterLoad(step, music.available)?.let { step = it }
        if (reports == null) reports = com.istvanmakary.homatic.ui.plugins.loadCompatibilityReports(s, ctx)
    }

    fun finish() { s?.let { onFinished(it.credentials, it) } }
    fun next() {
        when (val m = Onboarding.next(steps, step, loaded)) {
            is OnboardingMove.To -> step = m.step
            OnboardingMove.Finish -> finish()
            OnboardingMove.Stay -> {}
        }
    }
    val back = Onboarding.back(steps, step)?.let { target -> { step = target } }
    BackHandler(enabled = !welcome && back != null) { back?.invoke() }

    if (welcome) {
        OnboardingWelcome(pages = steps.size + 1) { welcome = false }
        return
    }
    val nav = OnboardingNav(steps, step, ::next, back)
    when (step) {
        OnboardingStep.Server -> OnboardingServerStep(nav, serverStatus(s, connection, loaded, entityIDs.size, dashboards.size), onSignedIn = { c ->
            // Saved at once: closing the app mid-onboarding resumes with the connection.
            app.credentials.save(c)
            reports = null
            store = makeStore(app, c)
        })
        OnboardingStep.Wifi -> LiveWifiStep(nav, s?.credentials?.homeSSIDs.orEmpty()) { ssids ->
            if (s != null && ssids != s.credentials.homeSSIDs) s.connection.update(s.credentials.copy(homeSSIDs = ssids))
        }
        OnboardingStep.Push -> LivePushStep(nav, s)
        OnboardingStep.Music ->
            if (s != null && loaded) OnboardingMusicStep(nav, music.players.map { s.entity(it).value.name })
            else Loading(nav, connection, ::next)
        OnboardingStep.Dashboards ->
            if (s != null && loaded) OnboardingDashboardsStep(nav, dashboards, reports, settings.dashboardOrder) { settings.dashboardOrder = it }
            else Loading(nav, connection, ::next)
    }
}

@Composable
private fun Loading(nav: OnboardingNav, status: HAConnection.Status, later: () -> Unit) {
    OnboardingPage(nav, primary = tr("Continue"), primaryDisabled = true, action = {}, later = later) {
        Box(Modifier.fillMaxWidth().heightIn(min = 360.dp), contentAlignment = Alignment.Center) {
            LoadingView((status as? HAConnection.Status.Failed)?.message ?: tr("Loading your home…"))
        }
    }
}

private fun serverStatus(store: HAStore?, status: HAConnection.Status, loaded: Boolean, entities: Int, dashboards: Int): ServerStatus? {
    if (store == null) return null
    if (status is HAConnection.Status.Failed && !loaded) return ServerStatus.Failed(status.message)
    return if (loaded) ServerStatus.Ready(entities, dashboards) else ServerStatus.Loading
}

/** The same hooks `MainActivity` gives its store, so handing it over changes nothing. */
private fun makeStore(app: HomaticApp, c: Credentials): HAStore {
    val connection = HAConnection(c, store = app.credentials)
    connection.currentSSID = { app.network.currentSSID() }
    return HAStore(connection)
}

/** Wi-Fi step with the real location permission and the current network's name. */
@Composable
private fun LiveWifiStep(nav: OnboardingNav, saved: List<String>, onSave: (List<String>) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as HomaticApp
    var granted by rememberGranted(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
    var denied by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        denied = !ok
    }
    LaunchedEffect(granted) {
        if (!granted) return@LaunchedEffect
        reading = true
        current = withContext(Dispatchers.IO) { app.network.currentSSID() ?: legacySSID(ctx) }
        reading = false
    }
    OnboardingWifiStep(nav, saved, granted, denied, current, reading,
        onRequest = { launcher.launch(Manifest.permission.ACCESS_FINE_LOCATION) },
        onOpenSettings = { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)).newTask()) },
        onSave = onSave)
}

/** `WifiManager.connectionInfo`: the name where the network callback hasn't delivered one (needs location permission). */
@Suppress("DEPRECATION")
private fun legacySSID(ctx: Context): String? =
    runCatching { ctx.applicationContext.getSystemService(WifiManager::class.java).connectionInfo?.ssid }.getOrNull()
        ?.takeIf { it != WifiManager.UNKNOWN_SSID && it.isNotBlank() }?.removeSurrounding("\"")

/**
 * Notifications step: the real `POST_NOTIFICATIONS` permission (Android 13+; earlier versions have it on), then the
 * phone is registered in HA for push (`PushManager.enable`, like iOS).
 */
@Composable
private fun LivePushStep(nav: OnboardingNav, store: HAStore?) {
    val ctx = LocalContext.current
    val push = remember { PushManager.of(ctx) }
    val version by push.changes.collectAsState()
    var permitted by rememberNotificationsOn(ctx)
    var denied by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val enable = { scope.launch { push.enable(store?.user?.value?.name.orEmpty()) }; Unit }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        permitted = ok
        denied = !ok
        if (ok) enable()
    }
    val current = remember(version, permitted) { push.state() }
    val state = if (current.isOn) PushPermission.On else if (denied) PushPermission.Denied else PushPermission.NotAsked
    OnboardingPushStep(nav, state,
        onEnable = { if (!permitted && Build.VERSION.SDK_INT >= 33) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) else if (!permitted) denied = true else enable() },
        onOpenSettings = {
            ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName).newTask())
        },
        error = current.error)
}

private fun Intent.newTask() = apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

private fun notificationsOn(ctx: Context) =
    if (Build.VERSION.SDK_INT >= 33) ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    else NotificationManagerCompat.from(ctx).areNotificationsEnabled()

@Composable
private fun rememberGranted(ctx: Context, permission: String) =
    rememberResumed { ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED }

@Composable
private fun rememberNotificationsOn(ctx: Context) = rememberResumed { notificationsOn(ctx) }

/** A value read again every time the user comes back to the app (e.g. from the system settings). */
@Composable
private fun rememberResumed(read: () -> Boolean): androidx.compose.runtime.MutableState<Boolean> {
    val state = remember { mutableStateOf(read()) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) state.value = read() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return state
}
