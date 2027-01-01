package com.istvanmakary.homatic

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.platform.InAppUpdates
import com.istvanmakary.homatic.ui.common.UpdateReadySnackbar
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.format.DeepLink
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.dashboard.MoreInfoPresenter
import com.istvanmakary.homatic.widgets.PhoneIntegrations
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.mock.MockImages
import com.istvanmakary.homatic.platform.LoginBroker
import com.istvanmakary.homatic.ui.root.RootScreen
import com.istvanmakary.homatic.ui.onboarding.OnboardingScreen
import com.istvanmakary.homatic.ui.theme.HomaticTheme
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.time.Instant
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val app get() = application as HomaticApp
    /** `homatic://entity/<id>` (widgets, notifications, links): opens that entity's more-info. Never performs anything. */
    private var deepLinkEntity by mutableStateOf<String?>(null)
    /** Google Play in-app updates (release builds only; debug / sideloaded builds have no Play to ask). */
    private var updates: InAppUpdates? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val debug = if (BuildConfig.DEBUG_TOOLS) DebugLaunch.read(intent) else null
        readDeepLink(intent)
        if (!BuildConfig.DEBUG_TOOLS) updates = InAppUpdates.create(this).also { it.attach(this) }
        setContent {
            val settings = remember { AppSettings(this) }
            var credentials by remember { mutableStateOf(debug?.credentials ?: app.credentials.load()) }
            // The store the onboarding signed in and loaded with: taken over, so the app doesn't connect twice.
            var handedOver by remember { mutableStateOf<HAStore?>(null) }
            val dark = when (settings.appearance) {
                AppSettings.Appearance.dark -> true
                AppSettings.Appearance.light -> false
                AppSettings.Appearance.system -> isSystemInDarkTheme()
            }
            val isDark = debug?.dark ?: dark
            DisposableEffect(isDark) {
                // Status / navigation bar icons follow the app's appearance, not the system's.
                val t = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t),
                    navigationBarStyle = if (isDark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t),
                )
                onDispose {}
            }
            HomaticTheme(dark = isDark) { com.istvanmakary.homatic.ui.profile.ProvideTextSize { Box(Modifier.fillMaxSize()) {
                val c = credentials
                if (debug?.fixture != null || (c != null && (settings.onboardingDone || debug != null))) {
                    val store = handedOver ?: remember(c?.auth?.id, debug) { makeStore(c, debug) }
                    Lifecycle(store)
                    RootScreen(store, settings, onSignOut = {
                        if (store.connection.mock == null) {
                            SignOut.run(this@MainActivity, store, settings, saveCredentials = debug == null)
                            handedOver = null
                            credentials = null
                        }
                    }, onOpenUrl = ::openUrl, onSignedInAgain = { c ->
                        // Same server, new refresh token: a fresh store for it; everything else stays (iOS `onSignIn`).
                        app.credentials.save(c)
                        handedOver = null
                        credentials = c
                    })
                    // Doorbell rings while the app is open: the call screen over everything.
                    CompositionLocalProvider(LocalStore provides store) { com.istvanmakary.homatic.ui.doorbell.DoorbellWatcher(store) }
                    deepLinkEntity?.let { id ->
                        CompositionLocalProvider(LocalStore provides store) { MoreInfoPresenter(id, null) { deepLinkEntity = null } }
                    }
                } else {
                    OnboardingScreen(credentials = c, settings = settings) { signedIn, s ->
                        app.credentials.save(signedIn)
                        com.istvanmakary.homatic.telemetry.TelemetryDeck.setServer(signedIn)
                        settings.onboardingDone = true
                        PhoneIntegrations.attach(app, s)
                        handedOver = s
                        credentials = signedIn
                    }
                }
                updates?.let { u ->
                    UpdateReadySnackbar(u.ready, u::restart, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 92.dp))
                }
            } }
        } }
    }

    override fun onDestroy() {
        updates?.detach()
        super.onDestroy()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readDeepLink(intent)
    }

    private fun readDeepLink(intent: android.content.Intent?) {
        if (intent?.action != android.content.Intent.ACTION_VIEW) return
        val entity = intent.dataString?.let(DeepLink::entityID)
        com.istvanmakary.homatic.core.Telemetry.signal("App.deepLink", mapOf("entity" to (entity != null).toString()))
        entity?.let { deepLinkEntity = it }
    }

    override fun onResume() {
        super.onResume()
        // Back from a Custom Tab without a redirect: a waiting login gives up (a redirect arrives before onResume).
        window.decorView.post { LoginBroker.cancel() }
        updates?.check()
    }

    private fun makeStore(c: Credentials?, debug: DebugLaunch?): HAStore {
        val connection = HAConnection(c ?: Credentials(localURL = "http://mock.local".toHttpUrlOrNull(), auth = Credentials.Auth.LongLived("mock")),
            store = if (debug == null) app.credentials else null)
        debug?.fixture?.let { connection.mock = it }
        connection.currentSSID = { app.network.currentSSID() }
        // iOS scenePhase: on screen and interactive / visible but paused (dialog, split screen) / not visible.
        connection.appPhase = { val st = lifecycle.currentState; if (st.isAtLeast(Lifecycle.State.RESUMED)) "active" else if (st.isAtLeast(Lifecycle.State.STARTED)) "inactive" else "background" }
        if (debug == null) com.istvanmakary.homatic.telemetry.TelemetryDeck.setServer(c)
        return HAStore(connection).also { if (debug == null) PhoneIntegrations.attach(app, it) }
    }

    @Composable
    private fun Lifecycle(store: HAStore) {
        val owner = LocalLifecycleOwner.current
        LaunchedEffect(store) {
            store.start()
            app.network.path.collect { p -> p?.let { store.connection.pathChanged(it) } }
        }
        DisposableEffect(owner, store) {
            val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_START) store.connection.appBecameActive() }
            owner.lifecycle.addObserver(obs)
            onDispose { owner.lifecycle.removeObserver(obs) }
        }
    }

    private fun openUrl(url: String) {
        runCatching { CustomTabsIntent.Builder().build().launchUrl(this, Uri.parse(url)) }
    }
}

/**
 * Debug-only launch extras (the iOS `HA_*` scheme variables): `adb shell am start -n …/.MainActivity -e HA_URL … -e HA_TOKEN …`
 * (never persisted), `-e HA_FIXTURE otthon-uj` (offline, from `files/fixtures/<name>.json` pushed with adb – fixtures
 * never go into an APK), `-e HA_NOW <ISO>`, `-e HA_SCHEME dark|light`.
 */
private class DebugLaunch(val credentials: Credentials?, val fixture: MockBackend?, val dark: Boolean?) {
    companion object {
        fun read(intent: android.content.Intent?): DebugLaunch? {
            val x = intent?.extras ?: return null
            x.getString("HA_NOW")?.let { runCatching { Clock.pinned = Instant.parse(it) } }
            val dark = x.getString("HA_SCHEME")?.let { it == "dark" }
            val creds = x.getString("HA_URL")?.toHttpUrlOrNull()?.let { u ->
                x.getString("HA_TOKEN")?.takeIf { it.isNotBlank() }?.let { Credentials(localURL = u, auth = Credentials.Auth.LongLived(it)) }
            }
            val fixture = x.getString("HA_FIXTURE")?.let { name ->
                val ctx = com.istvanmakary.homatic.HomaticAppHolder.app
                val dir = File(ctx.filesDir, "fixtures")
                MockBackend.fixturesDirectory = dir
                MockImages.dir = File(ctx.cacheDir, "mock-images").apply { mkdirs() }
                runCatching { MockBackend.fromFile(File(dir, "$name.json"), dir) }
                    .onFailure { com.istvanmakary.homatic.core.AppLog.dashboard.error("HA_FIXTURE $name: ${it.message} (adb push it into files/fixtures first)") }
                    .getOrNull()
            }
            return if (creds == null && fixture == null && dark == null) null else DebugLaunch(creds, fixture, dark)
        }
    }
}
