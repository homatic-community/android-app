package com.istvanmakary.homatic.telemetry

import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.DemoServer
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.core.telemetry.TelemetryDeckClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

/**
 * Anonymous usage statistics (iOS `Telemetry`): installed as [Telemetry.sink], sent to TelemetryDeck by
 * [TelemetryDeckClient]. The app ID comes from `BuildConfig.TELEMETRYDECK_APP_ID` (a Gradle property, never in git);
 * blank = nothing is sent. On by default, off in Profile → Diagnostics. The install id is random, never a device id.
 */
object TelemetryDeck {
    private const val PREFS = "telemetry"
    private const val ENABLED = "enabled"
    private const val INSTALL_ID = "install_id"

    private var app: Context? = null
    private var appId = ""
    private var scope: CoroutineScope? = null
    private var client: TelemetryDeckClient? = null
    private var server = "none"

    /** Compose state: the Diagnostics switch follows it. */
    var enabled by mutableStateOf(true)
        private set

    /** App launch: [appId] is `BuildConfig.TELEMETRYDECK_APP_ID`, [debug] `BuildConfig.DEBUG_TOOLS` (signals marked as test data). */
    fun start(context: Context, appId: String, scope: CoroutineScope, debug: Boolean) {
        app = context.applicationContext
        this.appId = appId.trim()
        this.scope = scope
        enabled = prefs().getBoolean(ENABLED, true)
        this.debug = debug
        if (enabled) install()
    }

    private var debug = false

    /** The switch in Diagnostics. */
    fun turn(on: Boolean) {
        if (!on) Telemetry.signal("Settings.telemetry", mapOf("on" to "false"), null)
        enabled = on
        prefs().edit().putBoolean(ENABLED, on).apply()
        if (on) { install(); Telemetry.signal("Settings.telemetry", mapOf("on" to "true"), null) } else uninstall()
    }

    /** "own" / "demo" / "none" with every signal; call with the credentials when they change. */
    fun setServer(c: Credentials?) {
        server = if (c == null) "none" else if (c.remoteURL == DemoServer.url) "demo" else "own"
        client?.server = server
    }

    private fun prefs() = app!!.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun install() {
        val ctx = app ?: return
        if (client != null || appId.isEmpty()) return
        if (Build.FINGERPRINT == "robolectric") return
        val p = prefs()
        val id = p.getString(INSTALL_ID, null) ?: UUID.randomUUID().toString().also { p.edit().putString(INSTALL_ID, it).apply() }
        val defaults = TelemetryDeckClient.defaultParameters(
            AppInfo.versionName(ctx), AppInfo.build(ctx), "Android ${Build.VERSION.RELEASE}", Build.MODEL, Locale.getDefault().language, debug)
        client = TelemetryDeckClient(appId, id, defaults, testMode = debug, scope = scope!!).also { it.server = server }
        Telemetry.sink = client
        AppLog.metrics.notice("telemetry on")
    }

    private fun uninstall() {
        val c = client ?: return
        Telemetry.sink = null
        client = null
        scope?.launch { c.flush() }
        AppLog.metrics.notice("telemetry off")
    }

    /** Sends what is queued now (app going to the background). */
    fun flush() { client?.let { c -> scope?.launch { c.flush() } } }
}

/** Version strings from the package. */
object AppInfo {
    fun versionName(c: Context): String = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull() ?: "?"
    @Suppress("DEPRECATION")
    fun build(c: Context): String = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode.toString() }.getOrNull() ?: "?"
}
