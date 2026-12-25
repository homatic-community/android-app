package com.istvanmakary.homatic

import android.app.Application
import android.util.Log
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.HAQuickClient
import com.istvanmakary.homatic.core.L10n
import com.istvanmakary.homatic.platform.AndroidLocalizer
import com.istvanmakary.homatic.platform.ClientCertificates
import com.istvanmakary.homatic.platform.NetworkMonitor
import com.istvanmakary.homatic.platform.SecureCredentialStore

class HomaticApp : Application() {
    /** Work that must outlive a screen (sign-out revoke, widget refresh). */
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    lateinit var credentials: SecureCredentialStore; private set
    lateinit var network: NetworkMonitor; private set
    lateinit var clientCertificates: ClientCertificates; private set

    override fun onCreate() {
        super.onCreate()
        HomaticAppHolder.app = this
        // Release builds never pin the clock (HA_NOW is a debug intent extra only).
        if (!BuildConfig.DEBUG_TOOLS) Clock.pinned = null
        L10n.localizer = AndroidLocalizer(this)
        AppLog.sink = { line ->
            val p = when (line.level) { "error" -> Log.ERROR; "debug" -> Log.DEBUG; else -> Log.INFO }
            if (BuildConfig.DEBUG_TOOLS || p >= Log.INFO) Log.println(p, "Homatic/${line.category}", line.text)
        }
        credentials = SecureCredentialStore(this)
        network = NetworkMonitor(this).also { it.start() }
        clientCertificates = ClientCertificates(this).also { it.apply() }
        HAQuickClient.credentialStore = credentials
        // JVM screenshot tests (Robolectric) run this too: they never send usage signals.
        val underTest = android.os.Build.FINGERPRINT == "robolectric"
        com.istvanmakary.homatic.telemetry.TelemetryDeck.start(this, if (underTest) "" else BuildConfig.TELEMETRYDECK_APP_ID, scope, BuildConfig.DEBUG_TOOLS)
        com.istvanmakary.homatic.telemetry.TelemetryDeck.setServer(credentials.load())
        if (!underTest) com.istvanmakary.homatic.telemetry.ExitReportCollector.start(this, scope)
        // Plugin runtime prelude + primitive schema: shipped in the APK assets (synced from the pinned iOS resources).
        com.istvanmakary.homatic.plugins.render.PluginResources.source = { name ->
            runCatching { assets.open("plugins/$name").use { it.readBytes().decodeToString() } }.getOrNull()
        }
        com.istvanmakary.homatic.plugins.registry.RegistryChannel.debugChannels = BuildConfig.DEBUG_TOOLS
        com.istvanmakary.homatic.plugins.host.PluginImageSource.debugTools = BuildConfig.DEBUG_TOOLS
        HAQuickClient.currentPath = { network.snapshot() }
        HAQuickClient.currentSSID = { network.currentSSID() }
        com.istvanmakary.homatic.push.Notifier.createChannel(this)
    }

    /** Low memory: plugin contexts without a visible card go first (iOS: didReceiveMemoryWarning). */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) com.istvanmakary.homatic.ui.plugins.PluginHosts.trimMemory()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        com.istvanmakary.homatic.ui.plugins.PluginHosts.trimMemory()
    }
}

/** The application, for code without a context at hand (debug launch). */
internal object HomaticAppHolder { lateinit var app: HomaticApp }
