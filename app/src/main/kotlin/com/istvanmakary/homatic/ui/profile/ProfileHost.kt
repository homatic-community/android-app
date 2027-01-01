package com.istvanmakary.homatic.ui.profile

import android.Manifest
import android.app.LocaleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.LocaleList
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.istvanmakary.homatic.AppSettings
import com.istvanmakary.homatic.HomaticApp
import com.istvanmakary.homatic.core.DashboardInfo
import com.istvanmakary.homatic.core.lovelace.DashboardCompatibility
import com.istvanmakary.homatic.core.onboarding.Onboarding
import com.istvanmakary.homatic.core.profile.AppLanguage
import com.istvanmakary.homatic.core.profile.ConnectionText
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.location.LocationTracker
import com.istvanmakary.homatic.push.PushManager
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.cards.CardSupport
import com.istvanmakary.homatic.ui.settings.HASettingsScreen
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Notifications / Location pages' state and the actions that need no permission flow. */
object ProfileHooks {
    var notifications: (Context) -> NotificationsState = { c -> PushManager.of(c).state() }
    var location: (Context) -> LocationState = { c -> LocationTracker.of(c).state() }
    /** Turning on needs the permission flow (a composable): [rememberNotificationActions]. */
    var onNotifications: (Context, NotificationsAction) -> Unit = { c, a ->
        if (a == NotificationsAction.OpenSystemSettings) c.openNotificationSettings()
    }
    /** Turning on needs the permission flow (a composable): [rememberLocationActions]; the rest runs here. */
    var onLocation: (Context, LocationAction) -> Unit = { c, a ->
        when (a) {
            LocationAction.TurnOn, LocationAction.OpenSystemSettings -> c.openAppSettings()
            LocationAction.TurnOff -> LocationTracker.of(c).disable()
            LocationAction.SendNow -> (c.applicationContext as HomaticApp).scope.launch { LocationTracker.of(c).sendNow() }
        }
    }
}

/**
 * The Profile tab with its pushed pages (the `ProfileContent` hook of `RootScreen`). Back (system or the page's
 * chevron) returns to the list; the page survives rotation.
 */
@Composable
fun ProfileHost(others: List<DashboardInfo>, onOpen: (DashboardInfo) -> Unit, onSignOut: () -> Unit, settings: AppSettings) {
    val context = LocalContext.current
    val store = LocalStore.current
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    val current = page?.let { p -> ProfilePageId.entries.firstOrNull { it.name == p } }
    BackHandler(enabled = current != null) { page = null }
    val back: () -> Unit = { page = null }
    val prefs = remember { ProfilePrefs.of(context) }
    // Permissions are changed in the system settings: read again on every return.
    val resumed = rememberResumeCounter()
    val pushVersion by PushManager.of(context).changes.collectAsState()
    val notifications = remember(resumed, pushVersion) { ProfileHooks.notifications(context) }
    val locationVersion by LocationTracker.of(context).changes.collectAsState()
    val location = remember(resumed, locationVersion) { ProfileHooks.location(context) }
    val language = remember(resumed, current) { currentLanguage(context) }

    when (current) {
        null -> ProfileScreen(
            others,
            ProfileSummary(notifications.isOn, location.enabled, settings.appearance.title(), language.title, versionName(context)),
            onOpen, { page = it.name }, onSignOut,
        )
        ProfilePageId.Server -> ServerSettingsHost(back)
        ProfilePageId.HASettings -> {
            // Admins only: the row isn't shown to others, and a stale saved page falls back to the list.
            val user by store.user.collectAsState()
            if (user.isAdmin) ProfilePage(tr("Home Assistant settings"), back, scrolls = false, padded = false) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.weight(1f)) { HASettingsScreen() }
            } else LaunchedEffect(Unit) { page = null }
        }
        ProfilePageId.Diagnostics -> com.istvanmakary.homatic.ui.diagnostics.DiagnosticsScreen(onBack = back)
        ProfilePageId.Feedback -> com.istvanmakary.homatic.ui.feedback.FeedbackScreen(
            com.istvanmakary.homatic.core.feedback.FeedbackSchedule.Trigger.Profile, haVersion = store.connection.haVersion, onClose = back)
        ProfilePageId.Notifications -> NotificationsPage(notifications, rememberNotificationActions(), back)
        ProfilePageId.Location -> LocationPage(location, rememberLocationActions(), back)
        ProfilePageId.Exposure -> ExposureScreen(back)
        ProfilePageId.Appearance -> AppearancePage(settings.appearance, prefs.textSize, { if (it != settings.appearance) Telemetry.signal("Settings.appearance", mapOf("value" to it.name)); settings.chooseAppearance(it) },
            { if (it != prefs.textSize) Telemetry.signal("Settings.textSize", mapOf("value" to it.raw.ifEmpty { "system" })); prefs.chooseTextSize(it) }, back)
        ProfilePageId.Language -> LanguagePage(language, Build.VERSION.SDK_INT >= 33, { if (it != language) Telemetry.signal("Settings.language", mapOf("value" to it.tag)); setLanguage(context, it) },
            { context.startActivity(Intent(Settings.ACTION_LOCALE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }, back)
        ProfilePageId.TabBar -> {
            val dashboards by store.dashboards.collectAsState()
            var reports by remember { mutableStateOf<Map<String, DashboardCompatibility.Report>?>(null) }
            val epoch by store.epoch.collectAsState()
            LaunchedEffect(epoch) { reports = com.istvanmakary.homatic.ui.plugins.loadCompatibilityReports(store, context) }
            DashboardOrderPage(dashboards, settings.dashboardOrder, reports, { if (it.isEmpty()) Telemetry.signal("Settings.dashboardOrder", mapOf("action" to "reset")); settings.dashboardOrder = it }, back,
                onDropped = { Telemetry.signal("Settings.dashboardOrder", mapOf("action" to "move")) })
        }
        ProfilePageId.Doorbell -> DoorbellSettingsPage(back)
        ProfilePageId.CommunityExtensions -> com.istvanmakary.homatic.ui.plugins.CommunityExtensionsPage(back)
    }
}

/** Profile → Server; also opened from the failed-connect loading screen (iOS `ServerSettingsView` in a sheet). */
@Composable
fun ServerSettingsHost(back: () -> Unit) {
    val context = LocalContext.current
    val store = LocalStore.current
        val credentials by store.connection.credentialsFlow.collectAsState()
        val status by store.connection.status.collectAsState()
        val route by store.connection.route.collectAsState()
        val log by store.connection.log.collectAsState()
        val entities by store.entityIDs.collectAsState()
        val base by store.connection.baseURL.collectAsState()
        val certificate = rememberCertificateState(base?.host, base?.port ?: 443) { store.connection.restart() }
        val wifiPermission = remember { arrayOfNulls<CompletableDeferred<Boolean>>(1) }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> wifiPermission[0]?.complete(ok) }
        ServerSettingsPage(
            credentials, ConnectionText.full(status, route), entities.size, log, certificate, back,
            onSave = {
                    Telemetry.signal("Settings.server", mapOf("local" to (it.localURL != null).toString(), "remote" to (it.remoteURL != null).toString(),
                        "homeWiFi" to Telemetry.bucket(it.homeSSIDs.size), "vpn" to it.viaVPN.toString()))
                    store.connection.update(it)
                },
            onAddWifi = {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                    val d = CompletableDeferred<Boolean>().also { wifiPermission[0] = it }
                    launcher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                    if (!d.await()) return@ServerSettingsPage Result.failure(Exception(
                        tr("Location access is needed for the Wi-Fi name. Allow it in the system settings.")))
                }
                val ssid = withContext(Dispatchers.IO) { store.connection.currentSSID?.invoke() }
                if (ssid != null) { Telemetry.signal("Settings.addCurrentWiFi"); Result.success(ssid) }
                else Result.failure(Exception(tr("Couldn't read the Wi-Fi name. Are you on Wi-Fi?")))
            },
        )
}

/** Bumps every time the app comes back to the foreground / screen (permission changes in system settings). */
@Composable
private fun rememberResumeCounter(): Int {
    var n by remember { mutableStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) n++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return n
}

internal fun notificationsPermitted(c: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 33) ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    else NotificationManagerCompat.from(c).areNotificationsEnabled()

internal fun locationPermission(c: Context): LocationPermission {
    fun granted(p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED
    return when {
        !granted(Manifest.permission.ACCESS_FINE_LOCATION) -> LocationPermission.NotAsked
        Build.VERSION.SDK_INT >= 29 && granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) -> LocationPermission.Always
        else -> LocationPermission.WhileUsing
    }
}

private fun Context.openNotificationSettings() = startActivity(
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

private fun Context.openAppSettings() = startActivity(
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

private fun versionName(c: Context): String = runCatching {
    val i = c.packageManager.getPackageInfo(c.packageName, 0)
    "${i.versionName} (${if (Build.VERSION.SDK_INT >= 28) i.longVersionCode else @Suppress("DEPRECATION") i.versionCode.toLong()})"
}.getOrDefault("")

/** The per-app language (Android 13+), else the system one. */
private fun currentLanguage(c: Context): AppLanguage =
    if (Build.VERSION.SDK_INT >= 33) AppLanguage.fromTag(c.getSystemService(LocaleManager::class.java).applicationLocales.takeIf { !it.isEmpty }?.get(0)?.toLanguageTag())
    else AppLanguage.System

private fun setLanguage(c: Context, l: AppLanguage) {
    if (Build.VERSION.SDK_INT < 33) return
    c.getSystemService(LocaleManager::class.java).applicationLocales =
        if (l == AppLanguage.System) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(l.tag)
}
