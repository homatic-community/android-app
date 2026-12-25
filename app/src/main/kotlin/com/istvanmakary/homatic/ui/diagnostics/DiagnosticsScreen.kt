package com.istvanmakary.homatic.ui.diagnostics

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.core.telemetry.ExitReports
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.telemetry.AppInfo
import com.istvanmakary.homatic.telemetry.ExitReportCollector
import com.istvanmakary.homatic.telemetry.TelemetryDeck
import com.istvanmakary.homatic.ui.common.HomaticTopBar
import com.istvanmakary.homatic.ui.common.SectionCard
import com.istvanmakary.homatic.ui.common.SectionDivider
import com.istvanmakary.homatic.ui.common.SectionHeader
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.AppBackground
import com.istvanmakary.homatic.ui.theme.HomaticTheme
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Fixed lines and reports instead of the log / the kept report files (previews / catalog; iOS `preset`). */
data class DiagnosticsPreset(val lines: List<AppLog.Line>, val reports: List<ExitReports.Report> = emptyList())

private val categories = listOf("all", "connection", "dashboard", "actions", "push", "metrics")
private val time = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
private val dayTime = DateTimeFormatter.ofPattern("MMM d HH:mm").withZone(ZoneId.systemDefault())

/**
 * The app's log since launch (connection, dashboards, actions), filterable and shareable as text, plus the usage
 * statistics and crash-report switches and the kept reports. [onBack]: the arrow in the top bar (null = none, the host has one).
 */
@Composable
fun DiagnosticsScreen(modifier: Modifier = Modifier, preset: DiagnosticsPreset? = null, onBack: (() -> Unit)? = null) {
    val context = LocalContext.current
    var lines by remember { mutableStateOf(preset?.lines) }
    var reports by remember { mutableStateOf(preset?.reports ?: emptyList()) }
    var category by remember { mutableStateOf("all") }
    var errorsOnly by remember { mutableStateOf(false) }
    // Presets show the switches on without touching the real settings.
    var telemetryOn by remember { mutableStateOf(if (preset != null) true else TelemetryDeck.enabled) }
    var reportsOn by remember { mutableStateOf(if (preset != null) true else ExitReportCollector.enabled) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        if (preset != null) return@LaunchedEffect
        Telemetry.signal("Feature.diagnostics", emptyMap(), null)
        lines = withContext(Dispatchers.Default) { AppLog.recent() }
        reports = withContext(Dispatchers.IO) { ExitReportCollector.store(context).reports() }
    }
    val shown = (lines ?: emptyList()).filter { l -> (category == "all" || l.category == category) && (!errorsOnly || l.level == "error") }

    AppBackground(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            val share = tr("Share")
            HomaticTopBar(tr("Diagnostics"), onBack, actions = {
                IconButton({ shareText(context, AppLog.export(shown, header(context))) }, enabled = shown.isNotEmpty(), modifier = Modifier.semantics { contentDescription = share }) {
                    MdiIcon("mdi:share-variant", if (shown.isEmpty()) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f) else MaterialTheme.colorScheme.onSurface, 24.dp)
                }
            })
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp)) {
                item {
                    SectionCard {
                        SwitchRow(tr("Anonymous usage statistics"), telemetryOn,
                            note = tr("Which features and settings are used, where setup gets stuck, which card types are missing. Never names, addresses, Wi-Fi names or entity IDs.")) {
                            telemetryOn = it; if (preset == null) TelemetryDeck.turn(it)
                        }
                    }
                }
                item {
                    SectionCard {
                        SwitchRow(tr("Crash and exit reports"), reportsOn,
                            note = tr("Crashes, ANRs and unexpected exits, collected from Android when the app starts and from the app's own crash log. They stay on this phone until you share one; turning this off deletes them.")) {
                            reportsOn = it
                            if (preset == null) { ExitReportCollector.turn(it); if (!it) reports = emptyList() }
                        }
                        if (reportsOn) reports.forEach { r ->
                            SectionDivider()
                            ListItem(
                                headlineContent = { Text(if (r.kind == ExitReports.Kind.diagnostics) tr("Error report") else tr("Exit summary")) },
                                supportingContent = { Text(r.summary) },
                                trailingContent = { Text(dayTime.format(Instant.ofEpochMilli(r.endMs)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier.clickable(enabled = preset == null, role = Role.Button) {
                                    scope.launch { shareText(context, withContext(Dispatchers.IO) { readReport(r.file) }) }
                                },
                            )
                        }
                    }
                }
                item {
                    SectionCard {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            categories.forEach { c ->
                                FilterChip(category == c, { category = c }, label = { Text(if (c == "all") tr("All") else c, maxLines = 1) })
                            }
                        }
                        SectionDivider()
                        SwitchRow(tr("Errors only"), errorsOnly, note = tr("Since the app was last started. Tokens and full addresses are never logged.")) { errorsOnly = it }
                    }
                }
                val all = lines
                if (all == null) item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) } }
                else {
                    item { SectionHeader(tr("%lld of %lld", shown.size, all.size)) }
                    items(shown.asReversed(), key = { it.id }) { l ->
                        SelectionContainer {
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(time.format(l.date), style = mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(l.category, style = mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        if (l.level == "error") Text(l.level, style = mono, color = MaterialTheme.colorScheme.error)
                                    }
                                    Text(l.text, style = mono, color = MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val mono: TextStyle @Composable get() = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)

private fun header(c: Context) = "Homatic ${AppInfo.versionName(c)} (${AppInfo.build(c)}) · Android ${Build.VERSION.RELEASE} · ${Build.MODEL}"

/** A kept report as text for the share sheet (the sheet's transaction limit is ~1 MB: cut at 400 000 characters). */
private fun readReport(f: File): String = runCatching { f.readText().take(400_000) }.getOrDefault("")

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text.take(400_000))
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
private fun SwitchRow(title: String, on: Boolean, note: String? = null, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = note?.let { { Text(it) } },
        trailingContent = { Switch(on, onChange) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

internal val previewLines = run {
    val start = Instant.parse("2026-12-01T09:41:00Z")
    listOf(
        0.0 to ("connection" to "connecting local 192.168.1.243 (route picked in 412 ms)"),
        0.5 to ("connection" to "connected via local in 486 ms"),
        1.4 to ("dashboard" to "otthon-uj: 3 view(s) in 220 ms"),
        95.0 to ("actions" to "error|light.turn_on on light.nappali failed: Entity not found"),
        184.0 to ("connection" to "dropped (local): The server is not responding"),
    ).mapIndexed { i, (t, c) ->
        val error = c.second.startsWith("error|")
        AppLog.Line(i, start.plusMillis((t * 1000).toLong()), c.first, if (error) "error" else "notice", c.second.removePrefix("error|"))
    }
}

internal val previewReports = listOf(
    ExitReports.Report(File("/tmp/diagnostics-1.json"), ExitReports.Kind.diagnostics, 0, 1_765_700_000_000, "1 crash, 2 hang"),
    ExitReports.Report(File("/tmp/metrics-1.json"), ExitReports.Kind.metrics, 0, 1_765_700_000_000, "0.1.0 · exits: 1 abnormal, 0 memory, 0 ANR"),
)

@Preview(widthDp = 390, heightDp = 1100) @Composable private fun PreviewDiagnostics() =
    HomaticTheme(true) { DiagnosticsScreen(preset = DiagnosticsPreset(previewLines, previewReports)) }
