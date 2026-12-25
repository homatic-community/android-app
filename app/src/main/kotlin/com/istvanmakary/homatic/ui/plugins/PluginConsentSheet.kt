package com.istvanmakary.homatic.ui.plugins

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.plugins.host.PermissionLine
import com.istvanmakary.homatic.plugins.host.PluginHost
import com.istvanmakary.homatic.plugins.host.PluginPermissionText
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.glass
import kotlinx.coroutines.launch

/** The MDI glyph of a permission line (iOS: SF Symbols eye / exclamationmark.shield / hand.tap / internaldrive / …). */
internal fun permissionIcon(kind: PermissionLine.Kind): String = when (kind) {
    PermissionLine.Kind.entities -> "mdi:eye-outline"
    PermissionLine.Kind.sensitive -> "mdi:shield-alert-outline"
    PermissionLine.Kind.service -> "mdi:gesture-tap"
    PermissionLine.Kind.storage -> "mdi:harddisk"
    PermissionLine.Kind.integration -> "mdi:vector-triangle"
    PermissionLine.Kind.templates -> "mdi:code-braces"
    PermissionLine.Kind.weatherRadar -> "mdi:weather-rainy"
    PermissionLine.Kind.other -> "mdi:help-circle-outline"
}

/**
 * Host-only consent UI (plugins can't draw into it): what the plugin is, who made it, where its source is, and in plain
 * language what it may do with the user's home. Install / Skip; Skip is remembered for this version.
 * `preview`: the gallery's static copy (buttons do nothing).
 */
@Composable
fun PluginConsentContent(request: PluginHost.ConsentRequest, preview: Boolean = false, modifier: Modifier = Modifier) {
    val store = LocalStore.current
    val host = rememberPluginHost()
    val palette = LocalPalette.current
    val uri = LocalUriHandler.current
    val e = request.entry
    val installed by host.installedFlow.collectAsState()
    val previous = installed[e.id]?.granted
    val install = request.kind is PluginHost.ConsentRequest.Kind.Install
    val lines = PluginPermissionText.lines(e.permissions, request.cards, store, if (install) null else previous)
    Column(modifier.fillMaxSize()) {
        Text(
            if (install) tr("Install plugin?") else tr("Update plugin?"), style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
            color = palette.primary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Section {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MdiIcon("mdi:puzzle", Theme.accent, 30.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(e.name, style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold), color = palette.primary)
                            Text(tr("by %@", e.author), style = TextStyle(fontSize = 15.sp), color = palette.secondary)
                        }
                    }
                    Text(e.description, style = TextStyle(fontSize = 15.sp), color = palette.primary)
                    when (val k = request.kind) {
                        is PluginHost.ConsentRequest.Kind.Update -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MdiIcon("mdi:arrow-up-circle-outline", Color(0xFFFF9F0A), 16.dp)
                            Text(tr("Update %@ → %@ asks for more access", k.from.toString(), e.version.toString()),
                                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium), color = Color(0xFFFF9F0A))
                        }
                        else -> if (request.cards.isNotEmpty()) Text(tr("Shows %lld card(s) on this dashboard", request.cards.size),
                            style = TextStyle(fontSize = 13.sp), color = palette.secondary)
                    }
                }
            }
            Header(tr("It can"))
            Section {
                lines.forEachIndexed { i, l ->
                    if (i > 0) Box(Modifier.padding(start = 56.dp).fillMaxWidth().height(0.5.dp).background(palette.separator))
                    PermissionRow(l, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                }
            }
            Box(Modifier.height(20.dp))
            Section {
                InfoRow(tr("Version"), e.version.toString())
                Divider()
                InfoRow(tr("License"), e.license)
                Divider()
                InfoRow(tr("Source"), e.sourceHost)
                e.catalog?.takeIf { it.startsWith("https://") }?.let { url ->
                    Divider()
                    Text(tr("Details and source"), style = TextStyle(fontSize = 16.sp), color = Theme.accent,
                        modifier = Modifier.fillMaxWidth().clickable { runCatching { uri.openUri(url) } }.padding(horizontal = 16.dp, vertical = 14.dp))
                }
            }
            Text(tr("Community plugins are reviewed and signed by Homatic. They run in a sandbox and can only do what is listed above."),
                style = TextStyle(fontSize = 13.sp), color = palette.secondary, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
        }
        Column(
            Modifier.fillMaxWidth().background(if (palette.dark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7)).padding(16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.fillMaxWidth().height(50.dp).clip(CircleShape).background(Theme.accent)
                    // The host's scope, not this sheet's: accepting closes the sheet, which would cancel the install mid-download.
                    .clickable { if (!preview) host.scope.launch { host.accept(request) } },
                contentAlignment = Alignment.Center,
            ) { Text(if (install) tr("Install") else tr("Update"), style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold), color = Color.White) }
            Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { if (!preview) host.skip(request) }, contentAlignment = Alignment.Center) {
                Text(if (install) tr("Skip") else tr("Not now"), style = TextStyle(fontSize = 17.sp), color = Theme.accent)
            }
        }
    }
}

/** A glass panel of rows (the grouped-list section). */
@Composable
private fun Section(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().glass(LocalPalette.current, RoundedCornerShape(22.dp)), content = content)
}

@Composable
private fun Header(text: String) {
    Text(text, style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = LocalPalette.current.secondary,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp))
}

@Composable
private fun Divider() {
    Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(LocalPalette.current.separator))
}

@Composable
private fun InfoRow(title: String, value: String) {
    val palette = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, style = TextStyle(fontSize = 16.sp), color = palette.primary)
        Text(value, style = TextStyle(fontSize = 16.sp), color = palette.secondary, textAlign = TextAlign.End, modifier = Modifier.weight(1f, fill = false).padding(start = 12.dp))
    }
}

/** One permission line: icon, title (+ a "New" badge when an update adds it), detail. */
@Composable
fun PermissionRow(line: PermissionLine, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.width(32.dp), contentAlignment = Alignment.TopCenter) {
            MdiIcon(permissionIcon(line.kind), if (line.kind == PermissionLine.Kind.sensitive) Color(0xFFFF9F0A) else Theme.accent, 24.dp)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(line.title, style = TextStyle(fontSize = 15.sp), color = palette.primary, modifier = Modifier.weight(1f, fill = false))
                if (line.isNew) Text(tr("New"), style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold), color = palette.primary,
                    modifier = Modifier.clip(CircleShape).background(Color(0xFFFF9F0A).copy(alpha = 0.2f)).padding(horizontal = 6.dp, vertical = 2.dp))
            }
            line.detail?.let { Text(it, style = TextStyle(fontSize = 12.sp), color = palette.secondary) }
        }
    }
}

/** The host's pending consent request over the dashboard (any other sheet can stay under it). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginConsentPresenter() {
    val host = rememberPluginHost()
    val request by host.consent.collectAsState()
    val r = request ?: return
    ModalBottomSheet(
        onDismissRequest = { host.dismissConsent() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        PluginConsentContent(r, modifier = Modifier.fillMaxWidth().heightIn(max = 760.dp))
    }
}
