package com.istvanmakary.homatic.ui.plugins

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.text.style.TextAlign
import com.istvanmakary.homatic.ui.common.HomaticTopBar
import com.istvanmakary.homatic.ui.common.SectionCard
import com.istvanmakary.homatic.ui.common.SectionDivider
import com.istvanmakary.homatic.ui.common.SectionHeader
import com.istvanmakary.homatic.ui.icons.MdiIcon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.BuildConfig
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.lovelace.DashboardCompatibility
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.plugins.host.PluginHost
import com.istvanmakary.homatic.plugins.install.InstalledPlugin
import com.istvanmakary.homatic.plugins.registry.RegistryChannel
import com.istvanmakary.homatic.plugins.registry.RegistryClient
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.profile.ProfilePage
import com.istvanmakary.homatic.ui.profile.ProfileRow
import com.istvanmakary.homatic.ui.profile.ProfileSection
import com.istvanmakary.homatic.ui.profile.RowDivider
import com.istvanmakary.homatic.ui.theme.Theme
import kotlinx.coroutines.launch

/**
 * Settings → Community extensions: installed plugins only (no catalog to browse). Enable / disable, permissions, updates,
 * report a problem, remove. A pushed detail page per plugin (back returns to the list).
 */
@Composable
fun CommunityExtensionsPage(onBack: (() -> Unit)?) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val host = rememberPluginHost()
    val installed by host.installedFlow.collectAsState()
    val id = selected?.takeIf { it in installed }
    BackHandler(enabled = id != null) { selected = null }
    if (id != null) PluginDetailPage(id) { selected = null }
    else CommunityExtensionsList(onBack) { selected = it }
}

@Composable
fun CommunityExtensionsList(onBack: (() -> Unit)?, onOpen: (String) -> Unit) {
    val host = rememberPluginHost()
    val installed by host.installedFlow.collectAsState()
    val updates by host.pendingUpdates.collectAsState()
    val status by host.registry.statusFlow.collectAsState()
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    ExtPage(tr("Community extensions"), onBack) {
        val stale = status as? RegistryClient.Status.Stale
        if (stale != null && installed.isNotEmpty()) ProfileSection {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                com.istvanmakary.homatic.ui.icons.MdiIcon("mdi:alert-outline", MaterialTheme.colorScheme.tertiary, 18.dp)
                Text(
                    if (stale.reason == "expired") tr("The plugin list is out of date. Installed plugins keep working; updates wait until it can be refreshed.")
                    else tr("The plugin list can't be reached. Installed plugins keep working."),
                    style = TextStyle(fontSize = 13.sp), color = MaterialTheme.colorScheme.tertiary,
                )
            }
        }
        if (installed.isEmpty()) {
            ProfileSection {
                Text(tr("No community plugins installed. When a dashboard uses a card that a plugin can show, Homatic asks you first."),
                    style = TextStyle(fontSize = 15.sp), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            }
        } else {
            ProfileSection {
                installed.values.sortedBy { it.name }.forEachIndexed { i, p ->
                    if (i > 0) SectionDivider()
                    val (state, color) = when {
                        p.revokedReason != null -> tr("Removed") to MaterialTheme.colorScheme.error
                        updates[p.id] != null -> tr("Update") to MaterialTheme.colorScheme.tertiary
                        else -> (if (p.enabled) tr("On") else tr("Off")) to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    ExtRow(p.name, icon = "mdi:puzzle-outline", detail = "${p.version} · ${p.author}", chevron = true, onClick = { onOpen(p.id) },
                        trailing = { Text(state, style = TextStyle(fontSize = 16.sp), color = color) })
                }
            }
            ProfileSection {
                Row(Modifier.fillMaxWidth().clickable(enabled = !checking) {
                    checking = true
                    scope.launch { try { host.refresh(force = true) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {}; checking = false }
                }.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(tr("Check for updates"), style = TextStyle(fontSize = 16.sp), color = MaterialTheme.colorScheme.primary)
                    if (checking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (BuildConfig.DEBUG_TOOLS && LocalStore.current.connection.mock == null) {
            val context = LocalContext.current
            var channel by remember { mutableStateOf(debugChannel(context)) }
            ExtSection(header = "Debug") {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Registry", style = TextStyle(fontSize = 16.sp), color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                    listOf(RegistryChannel.staging, RegistryChannel.prod).forEach { c ->
                        TextButton({ setDebugChannel(context, c); channel = c }) {
                            Text(c.name, color = if (c == channel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

internal fun debugChannel(c: Context): RegistryChannel =
    c.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("plugin_registry_channel", null)
        ?.let { n -> RegistryChannel.entries.firstOrNull { it.name == n } } ?: RegistryChannel.staging

internal fun setDebugChannel(c: Context, ch: RegistryChannel) {
    c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("plugin_registry_channel", ch.name).apply()
}

@Composable
fun PluginDetailPage(id: String, onBack: () -> Unit) {
    val host = rememberPluginHost()
    val store = LocalStore.current
    val uri = LocalUriHandler.current
    val installed by host.installedFlow.collectAsState()
    val updates by host.pendingUpdates.collectAsState()
    val epoch by store.epoch.collectAsState()
    var confirmRemove by remember { mutableStateOf(false) }
    var cards by remember { mutableStateOf<List<JSON>>(emptyList()) }
    val p = installed[id] ?: return
    LaunchedEffect(epoch, p.id) { cards = cardsOf(p, store) }
    ExtPage(p.name, onBack) {
        p.revokedReason?.let { r ->
            ProfileSection {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.istvanmakary.homatic.ui.icons.MdiIcon("mdi:close-octagon-outline", MaterialTheme.colorScheme.error, 18.dp)
                    Text(tr("Removed by Homatic: %@", r), style = TextStyle(fontSize = 15.sp), color = MaterialTheme.colorScheme.error)
                }
            }
        }
        ProfileSection {
            ExtRow(tr("Enabled"), trailing = {
                Switch(p.enabled, { host.setEnabled(id, it) }, enabled = p.revokedReason == null)
            })
            SectionDivider()
            ExtRow(tr("Version"), value = p.version.toString())
            SectionDivider()
            ExtRow(tr("Author"), value = p.author)
            SectionDivider()
            ExtRow(tr("License"), value = p.license)
            SectionDivider()
            ExtRow(tr("Source"), value = runCatching { java.net.URI(p.source).host }.getOrNull() ?: p.source)
        }
        updates[id]?.let { u ->
            ExtSection(footer = tr("This update asks for more access. The current version keeps working until you decide.")) {
                ExtRow(tr("Review update to %@", u.version.toString()), titleColor = MaterialTheme.colorScheme.primary, onClick = { host.requestConsent(u, cards) })
            }
        }
        ExtSection(header = tr("Permissions"), footer = tr("Entities follow each card's configuration: editing a card changes what that card can see.")) {
            com.istvanmakary.homatic.plugins.host.PluginPermissionText.lines(p.granted, cards, store).forEachIndexed { i, l ->
                if (i > 0) SectionDivider()
                PermissionRow(l)
            }
        }
        ProfileSection {
            p.catalog?.takeIf { it.startsWith("https://") }?.let { url ->
                ExtRow(tr("Details and source"), titleColor = MaterialTheme.colorScheme.primary, onClick = { runCatching { uri.openUri(url) } })
                SectionDivider()
            }
            ExtRow(tr("Report a problem"), titleColor = MaterialTheme.colorScheme.primary, onClick = {
                runCatching { uri.openUri("https://github.com/homatic-community/plugins/issues/new?template=report.yml&title=$id") }
            })
            SectionDivider()
            ExtRow(tr("Remove"), titleColor = MaterialTheme.colorScheme.error, onClick = { confirmRemove = true })
        }
    }
    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        title = { Text(tr("Remove %@?", p.name)) },
        text = { Text(tr("Its cards go back to the placeholder and its saved data is deleted.")) },
        confirmButton = { TextButton({ confirmRemove = false; host.remove(id); onBack() }) { Text(tr("Remove"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ confirmRemove = false }) { Text(tr("Cancel")) } },
    )
}

/** The plugin's card configs on every dashboard (the resolved entities per card). */
internal suspend fun cardsOf(p: InstalledPlugin, store: com.istvanmakary.homatic.core.HAStore): List<JSON> {
    val out = ArrayList<JSON>()
    for (d in store.dashboards.value) {
        if (d.kind != com.istvanmakary.homatic.core.DashboardInfo.Kind.lovelace) continue
        val c = try { store.dashboardConfig(d.urlPath) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { continue }
        DashboardCompatibility.forEachCard(c) { card -> card["type"].string?.let { t -> if (t in p.cardTypes) out += card } }
    }
    return out
}


/** The page: Material top app bar, then the scrolling sections (README parity rule: native chrome). */
@Composable
private fun ExtPage(title: String, onBack: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        HomaticTopBar(title, onBack)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp), content = content)
    }
}

/** A titled group of rows on a Material card with an optional footer. */
@Composable
private fun ExtSection(header: String? = null, footer: String? = null, content: @Composable ColumnScope.() -> Unit) {
    if (header != null) SectionHeader(header) else Spacer(Modifier.height(12.dp))
    SectionCard(footer = footer, content = content)
}

/** One `ListItem` row: optional icon, title (+ detail), a value or trailing content, a chevron when it opens a page. */
@Composable
private fun ExtRow(
    title: String,
    icon: String? = null,
    detail: String? = null,
    value: String? = null,
    chevron: Boolean = false,
    titleColor: Color? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    ListItem(
        headlineContent = { Text(title, color = titleColor ?: scheme.onSurface) },
        supportingContent = detail?.let { d -> { Text(d) } },
        leadingContent = icon?.let { i -> { MdiIcon(i, scheme.primary, 24.dp) } },
        trailingContent = if (value != null || trailing != null || chevron) ({
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (value != null) Text(value, color = scheme.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 2, modifier = Modifier.widthIn(max = 200.dp))
                trailing?.invoke()
                if (chevron) MdiIcon("mdi:chevron-right", scheme.onSurfaceVariant, 20.dp)
            }
        }) else null,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    )
}
