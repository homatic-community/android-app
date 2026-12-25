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
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.widthIn
import com.istvanmakary.homatic.ui.common.SectionCard
import com.istvanmakary.homatic.ui.common.SectionDivider
import com.istvanmakary.homatic.ui.common.SectionHeader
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
    val scheme = MaterialTheme.colorScheme
    Column(modifier.fillMaxSize()) {
        Text(
            if (install) tr("Install plugin?") else tr("Update plugin?"), style = MaterialTheme.typography.titleLarge,
            color = scheme.onSurface, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            SectionCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MdiIcon("mdi:puzzle", scheme.primary, 30.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(e.name, style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
                            Text(tr("by %@", e.author), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                        }
                    }
                    Text(e.description, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
                    when (val k = request.kind) {
                        is PluginHost.ConsentRequest.Kind.Update -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MdiIcon("mdi:arrow-up-circle-outline", scheme.tertiary, 16.dp)
                            Text(tr("Update %@ → %@ asks for more access", k.from.toString(), e.version.toString()),
                                style = MaterialTheme.typography.labelLarge, color = scheme.tertiary)
                        }
                        else -> if (request.cards.isNotEmpty()) Text(tr("Shows %lld card(s) on this dashboard", request.cards.size),
                            style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                }
            }
            SectionHeader(tr("It can"))
            SectionCard {
                lines.forEachIndexed { i, l ->
                    if (i > 0) SectionDivider()
                    PermissionRow(l)
                }
            }
            Spacer(Modifier.height(8.dp))
            SectionCard {
                InfoRow(tr("Version"), e.version.toString())
                SectionDivider()
                InfoRow(tr("License"), e.license)
                SectionDivider()
                InfoRow(tr("Source"), e.sourceHost)
                e.catalog?.takeIf { it.startsWith("https://") }?.let { url ->
                    SectionDivider()
                    ListItem(
                        headlineContent = { Text(tr("Details and source"), color = scheme.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { runCatching { uri.openUri(url) } },
                    )
                }
            }
            Text(tr("Community plugins are reviewed and signed by Homatic. They run in a sandbox and can only do what is listed above."),
                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 8.dp))
        }
        Column(
            Modifier.fillMaxWidth().background(scheme.surfaceContainerLow).padding(horizontal = 16.dp, vertical = 12.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // The host's scope, not this sheet's: accepting closes the sheet, which would cancel the install mid-download.
            Button({ if (!preview) host.scope.launch { host.accept(request) } }, Modifier.fillMaxWidth()) { Text(if (install) tr("Install") else tr("Update")) }
            TextButton({ if (!preview) host.skip(request) }, Modifier.fillMaxWidth()) { Text(if (install) tr("Skip") else tr("Not now")) }
        }
    }
}

@Composable
private fun InfoRow(title: String, value: String) {
    val scheme = MaterialTheme.colorScheme
    ListItem(
        headlineContent = { Text(title) },
        trailingContent = { Text(value, color = scheme.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 220.dp)) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** One permission line: icon, title (+ a "New" badge when an update adds it), detail. */
@Composable
fun PermissionRow(line: PermissionLine, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    ListItem(
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(line.title, modifier = Modifier.weight(1f, fill = false))
                if (line.isNew) Text(tr("New"), style = MaterialTheme.typography.labelSmall, color = scheme.onTertiaryContainer,
                    modifier = Modifier.clip(CircleShape).background(scheme.tertiaryContainer).padding(horizontal = 6.dp, vertical = 2.dp))
            }
        },
        supportingContent = line.detail?.let { d -> { Text(d) } },
        leadingContent = { MdiIcon(permissionIcon(line.kind), if (line.kind == PermissionLine.Kind.sensitive) scheme.tertiary else scheme.primary, 24.dp) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier,
    )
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
