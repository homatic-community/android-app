package com.istvanmakary.homatic.ui.plugins

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import com.istvanmakary.homatic.ui.profile.Destructive
import com.istvanmakary.homatic.ui.profile.ProfilePage
import com.istvanmakary.homatic.ui.profile.ProfileRow
import com.istvanmakary.homatic.ui.profile.ProfileSection
import com.istvanmakary.homatic.ui.profile.RowDivider
import com.istvanmakary.homatic.ui.profile.Warning
import com.istvanmakary.homatic.ui.theme.LocalPalette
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
    val palette = LocalPalette.current
    val installed by host.installedFlow.collectAsState()
    val updates by host.pendingUpdates.collectAsState()
    val status by host.registry.statusFlow.collectAsState()
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    ProfilePage(tr("Community extensions"), onBack) {
        val stale = status as? RegistryClient.Status.Stale
        if (stale != null && installed.isNotEmpty()) ProfileSection {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                com.istvanmakary.homatic.ui.icons.MdiIcon("mdi:alert-outline", Warning, 18.dp)
                Text(
                    if (stale.reason == "expired") tr("The plugin list is out of date. Installed plugins keep working; updates wait until it can be refreshed.")
                    else tr("The plugin list can't be reached. Installed plugins keep working."),
                    style = TextStyle(fontSize = 13.sp), color = Warning,
                )
            }
        }
        if (installed.isEmpty()) {
            ProfileSection {
                Text(tr("No community plugins installed. When a dashboard uses a card that a plugin can show, Homatic asks you first."),
                    style = TextStyle(fontSize = 15.sp), color = palette.secondary, modifier = Modifier.padding(16.dp))
            }
        } else {
            ProfileSection {
                installed.values.sortedBy { it.name }.forEachIndexed { i, p ->
                    if (i > 0) RowDivider(inset = true)
                    val (state, color) = when {
                        p.revokedReason != null -> tr("Removed") to Destructive
                        updates[p.id] != null -> tr("Update") to Warning
                        else -> (if (p.enabled) tr("On") else tr("Off")) to palette.secondary
                    }
                    ProfileRow(p.name, icon = "mdi:puzzle-outline", detail = "${p.version} · ${p.author}", chevron = true, onClick = { onOpen(p.id) },
                        trailing = { Text(state, style = TextStyle(fontSize = 16.sp), color = color) })
                }
            }
            ProfileSection {
                Row(Modifier.fillMaxWidth().clickable(enabled = !checking) {
                    checking = true
                    scope.launch { try { host.refresh(force = true) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {}; checking = false }
                }.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(tr("Check for updates"), style = TextStyle(fontSize = 16.sp), color = Theme.accent)
                    if (checking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = palette.secondary)
                }
            }
        }
        if (BuildConfig.DEBUG_TOOLS && LocalStore.current.connection.mock == null) {
            val context = LocalContext.current
            var channel by remember { mutableStateOf(debugChannel(context)) }
            ProfileSection(header = "Debug") {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Registry", style = TextStyle(fontSize = 16.sp), color = palette.primary, modifier = Modifier.weight(1f))
                    listOf(RegistryChannel.staging, RegistryChannel.prod).forEach { c ->
                        TextButton({ setDebugChannel(context, c); channel = c }) {
                            Text(c.name, color = if (c == channel) Theme.accent else palette.secondary)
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
    val palette = LocalPalette.current
    val uri = LocalUriHandler.current
    val installed by host.installedFlow.collectAsState()
    val updates by host.pendingUpdates.collectAsState()
    val epoch by store.epoch.collectAsState()
    var confirmRemove by remember { mutableStateOf(false) }
    var cards by remember { mutableStateOf<List<JSON>>(emptyList()) }
    val p = installed[id] ?: return
    LaunchedEffect(epoch, p.id) { cards = cardsOf(p, store) }
    ProfilePage(p.name, onBack) {
        p.revokedReason?.let { r ->
            ProfileSection {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.istvanmakary.homatic.ui.icons.MdiIcon("mdi:close-octagon-outline", Destructive, 18.dp)
                    Text(tr("Removed by Homatic: %@", r), style = TextStyle(fontSize = 15.sp), color = Destructive)
                }
            }
        }
        ProfileSection {
            ProfileRow(tr("Enabled"), trailing = {
                Switch(p.enabled, { host.setEnabled(id, it) }, enabled = p.revokedReason == null,
                    colors = SwitchDefaults.colors(checkedTrackColor = Theme.accent, checkedThumbColor = Color.White))
            })
            RowDivider()
            ProfileRow(tr("Version"), value = p.version.toString())
            RowDivider()
            ProfileRow(tr("Author"), value = p.author)
            RowDivider()
            ProfileRow(tr("License"), value = p.license)
            RowDivider()
            ProfileRow(tr("Source"), value = runCatching { java.net.URI(p.source).host }.getOrNull() ?: p.source)
        }
        updates[id]?.let { u ->
            ProfileSection(footer = tr("This update asks for more access. The current version keeps working until you decide.")) {
                ProfileRow(tr("Review update to %@", u.version.toString()), titleColor = Theme.accent, onClick = { host.requestConsent(u, cards) })
            }
        }
        ProfileSection(header = tr("Permissions"), footer = tr("Entities follow each card's configuration: editing a card changes what that card can see.")) {
            com.istvanmakary.homatic.plugins.host.PluginPermissionText.lines(p.granted, cards, store).forEachIndexed { i, l ->
                if (i > 0) RowDivider(inset = true)
                PermissionRow(l, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            }
        }
        ProfileSection {
            p.catalog?.takeIf { it.startsWith("https://") }?.let { url ->
                ProfileRow(tr("Details and source"), titleColor = Theme.accent, onClick = { runCatching { uri.openUri(url) } })
                RowDivider()
            }
            ProfileRow(tr("Report a problem"), titleColor = Theme.accent, onClick = {
                runCatching { uri.openUri("https://github.com/homatic-community/plugins/issues/new?template=report.yml&title=$id") }
            })
            RowDivider()
            ProfileRow(tr("Remove"), titleColor = Destructive, onClick = { confirmRemove = true })
        }
    }
    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        title = { Text(tr("Remove %@?", p.name)) },
        text = { Text(tr("Its cards go back to the placeholder and its saved data is deleted.")) },
        confirmButton = { TextButton({ confirmRemove = false; host.remove(id); onBack() }) { Text(tr("Remove"), color = Destructive) } },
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
