package com.istvanmakary.homatic.telemetry

import android.app.ActivityManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.core.telemetry.CrashLog
import com.istvanmakary.homatic.core.telemetry.ExitReason
import com.istvanmakary.homatic.core.telemetry.ExitRecord
import com.istvanmakary.homatic.core.telemetry.ExitReports
import com.istvanmakary.homatic.core.telemetry.ExitSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * Crash / exit reports (iOS `MetricReports` on MetricKit). Two sources, both kept on the phone only:
 *  - `ApplicationExitInfo` (API 30+; on API 29 only the own crash log): read at app start for exits not seen before;
 *  - the own uncaught-exception log `filesDir/diagnostics/crash-<ms>.txt` (class names and frames, never messages),
 *    written by the handler installed here and attached to the next diagnostics report.
 * Reports are shown / shared from Diagnostics; turning them off deletes them. Signals carry counts only.
 */
object ExitReportCollector {
    private const val PREFS = "exit_reports"
    private const val ENABLED = "enabled"
    private const val LAST_SEEN = "last_seen_ms"
    private const val MAX_TRACE = 32_000

    private var app: Context? = null

    var enabled by mutableStateOf(true)
        private set

    fun directory(c: Context) = File(c.filesDir, "diagnostics")
    fun store(c: Context) = ExitReports.Store(File(directory(c), "reports"))

    /** App launch (after [TelemetryDeck.start], so the counts go out): the crash handler, then the new exits. */
    fun start(context: Context, scope: CoroutineScope) {
        val c = context.applicationContext
        app = c
        enabled = prefs(c).getBoolean(ENABLED, true)
        installCrashHandler(c)
        if (enabled) scope.launch(Dispatchers.IO) { runCatching { collect(c) }.onFailure { AppLog.metrics.error("exit reports failed: ${Telemetry.kind(it)}") } }
    }

    /** The switch in Diagnostics: off also deletes the kept reports and crash logs. */
    fun turn(on: Boolean) {
        val c = app ?: return
        enabled = on
        prefs(c).edit().putBoolean(ENABLED, on).apply()
        if (!on) directory(c).deleteRecursively()
        Telemetry.signal("Settings.metricKit", mapOf("on" to on.toString()), null)
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun installCrashHandler(c: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                if (enabled) {
                    val now = System.currentTimeMillis()
                    val dir = directory(c).apply { mkdirs() }
                    val recent = AppLog.recent(50).map { "${it.category} ${it.level}: ${it.text}" }
                    File(dir, CrashLog.fileName(now)).writeText(CrashLog.format(now, AppInfo.versionName(c), thread.name, error, recent))
                    // Keep the last few.
                    dir.listFiles { f -> f.name.startsWith("crash-") }?.sortedByDescending { it.name }?.drop(5)?.forEach { it.delete() }
                }
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private class SystemExits(val records: List<ExitRecord>, val anrTraces: List<String>)

    @androidx.annotation.RequiresApi(30)
    private fun systemExits(am: ActivityManager, pkg: String, lastSeen: Long): SystemExits {
        val infos = am.getHistoricalProcessExitReasons(pkg, 0, 0).filter { it.timestamp > lastSeen }
        val records = infos.map { ExitRecord(it.timestamp, ExitReason.of(it.reason), it.importance, it.description, it.pss, it.rss) }
        val traces = infos.filter { it.reason == ExitReason.Anr.code }
            .mapNotNull { runCatching { it.traceInputStream?.use { s -> s.bufferedReader().readText().take(MAX_TRACE) } }.getOrNull() }
        return SystemExits(records, traces)
    }

    /** Exits since the last run → a metrics report, plus a diagnostics report when something crashed or hung. */
    private fun collect(c: Context) {
        val lastSeen = prefs(c).getLong(LAST_SEEN, 0)
        val am = c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        // ApplicationExitInfo is Android 11+; earlier only the app's own crash files count.
        val exits = if (android.os.Build.VERSION.SDK_INT >= 30) systemExits(am, c.packageName, lastSeen) else SystemExits(emptyList(), emptyList())
        val crashFiles = directory(c).listFiles { f -> f.name.startsWith("crash-") && f.extension == "txt" }?.sortedBy { it.name }.orEmpty()
        if (exits.records.isEmpty() && crashFiles.isEmpty()) return
        val records = exits.records
        val begin = (records.minOfOrNull { it.timestampMs } ?: System.currentTimeMillis())
        val end = (records.maxOfOrNull { it.timestampMs } ?: System.currentTimeMillis())
        val store = store(c)
        val version = AppInfo.versionName(c)
        if (records.isNotEmpty()) {
            val summary = ExitSummary.metrics(version, records)
            AppLog.metrics.notice("metrics report: $summary")
            store.save(ExitReports.Kind.metrics, ExitSummary.payload(records, emptyList()), begin, end, summary)
            Telemetry.signal("MetricKit.exits", ExitSummary.exitsSignal(records), null)
        }
        val diagnostic = records.filter(ExitSummary::isDiagnostic)
        if (diagnostic.isNotEmpty() || crashFiles.isNotEmpty()) {
            val summary = ExitSummary.diagnostics(diagnostic)
            val traces = exits.anrTraces
            AppLog.metrics.notice("diagnostics report: $summary")
            store.save(ExitReports.Kind.diagnostics, ExitSummary.payload(diagnostic, crashFiles.map { it.readText() }, traces), begin, end, summary)
            Telemetry.signal("MetricKit.diagnostics", ExitSummary.diagnosticsSignal(diagnostic), null)
        }
        crashFiles.forEach { it.delete() }
        prefs(c).edit().putLong(LAST_SEEN, maxOf(lastSeen, records.maxOfOrNull { it.timestampMs } ?: lastSeen)).apply()
    }
}
