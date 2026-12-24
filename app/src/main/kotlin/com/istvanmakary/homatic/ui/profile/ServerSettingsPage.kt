package com.istvanmakary.homatic.ui.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.onboarding.Onboarding
import com.istvanmakary.homatic.core.onboarding.ServerAddress
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.onboarding.FieldBox
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Profile → Server (iOS `ServerSettingsView`): local + remote (Nabu Casa) address and the home Wi-Fi networks the local
 * address belongs to – or, over a VPN, the local address only – the client certificate and the connection log.
 * "Save" validates (`ServerAddress.validate`), hands changed credentials to `onSave` (→ `HAConnection.update`) and leaves.
 * `onAddWifi`: the current Wi-Fi name, or a failure with the text to show (permission / not on Wi-Fi).
 */
@Composable
fun ServerSettingsPage(
    credentials: Credentials,
    statusText: String,
    entityCount: Int,
    log: List<HAConnection.LogEntry>,
    certificate: CertificateState,
    onBack: (() -> Unit)?,
    onSave: (Credentials) -> Unit,
    onAddWifi: suspend () -> Result<String>,
) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    var local by remember { mutableStateOf(credentials.localURL?.toString()?.trimEnd('/').orEmpty()) }
    var remote by remember { mutableStateOf(credentials.remoteURL?.toString()?.trimEnd('/').orEmpty()) }
    var vpn by remember { mutableStateOf(credentials.viaVPN) }
    val ssids = remember { mutableStateListOf<String>().apply { addAll(credentials.homeSSIDs) } }
    var error by remember { mutableStateOf<String?>(null) }
    var addingSSID by remember { mutableStateOf(false) }

    fun save() {
        error = null
        val c = try { ServerAddress.validate(local, remote, credentials.auth, ssids.toList(), vpn) }
        catch (e: ServerAddress.Invalid) { error = e.message; return }
        if (c != credentials) onSave(c)
        onBack?.invoke()
    }

    ProfilePage(tr("Server"), onBack, trailing = { TitleAction(tr("Save"), ::save) }) {
        ProfileSection(header = tr("Connection")) {
            ProfileRow(tr("Status"), value = statusText)
            if (entityCount > 0) {
                RowDivider()
                ProfileRow(tr("Entities"), value = "$entityCount")
            }
        }
        ProfileSection(footer = tr("The local address is used everywhere, through your own VPN (WireGuard, Tailscale…). No remote address needed.")) {
            ProfileRow(tr("Connect over VPN"), trailing = {
                Switch(vpn, { vpn = it }, colors = SwitchDefaults.colors(checkedTrackColor = Theme.accent, checkedThumbColor = Color.White))
            })
        }
        val warning = if (vpn) ServerAddress.vpnWarning(local) else null
        ProfileSection(
            header = tr("Local address"),
            footer = when {
                warning != null -> warning
                vpn -> tr("Always used, on any network.")
                else -> tr("Used on the home Wi-Fi. If no home Wi-Fi is set, it is tried first on any Wi-Fi, but the token is only sent here if the address answers as Home Assistant.")
            },
            footerColor = if (warning != null) Warning else null,
            footerIcon = if (warning != null) "alert" else null,
        ) {
            UrlField(local, { local = it }, if (vpn) "http://192.168.1.10:8123" else "http://homeassistant.local:8123")
        }
        if (!vpn) {
            ProfileSection(header = tr("Remote address (Nabu Casa)"), footer = tr("Away from home, and when the local address doesn't respond.")) {
                UrlField(remote, { remote = it }, "https://….ui.nabu.casa")
            }
            ProfileSection(
                header = tr("Home Wi-Fi"),
                footer = tr("On other Wi-Fi networks and on cellular the remote address is used. Android only reveals the Wi-Fi name with location access."),
            ) {
                ssids.forEach { ssid ->
                    ProfileRow(ssid, icon = "wifi", trailing = {
                        Box(Modifier.size(32.dp).clickable { ssids.remove(ssid) }, contentAlignment = Alignment.Center) {
                            MdiIcon("close-circle-outline", palette.secondary, 22.dp)
                        }
                    })
                    RowDivider(inset = true)
                }
                ProfileRow(tr("Add current Wi-Fi"), icon = "plus-circle-outline", titleColor = Theme.accent,
                    onClick = if (addingSSID) null else ({
                        error = null
                        addingSSID = true
                        scope.launch {
                            onAddWifi().fold({ ssids.clear(); ssids.addAll(Onboarding.adding(it, ssids.toList())) }, { error = it.message })
                            addingSSID = false
                        }
                    }),
                    trailing = { if (addingSSID) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) })
            }
        }
        ProfileSection(
            header = tr("Client certificate (mTLS)"),
            footer = tr("Only if your server or its reverse proxy asks for one. Sent only to your Home Assistant, only when it asks; the key stays in the Android system credential store on this device."),
        ) { ClientCertificateRow(certificate) }
        error?.let { ErrorNote(it) }
        if (log.isNotEmpty()) ProfileSection(header = tr("Connection log")) {
            val time = remember { DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault()) }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                log.asReversed().forEach { e ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val mono = TextStyle(fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        Text(time.format(e.date), style = mono, color = palette.secondary)
                        Text(e.text, style = mono, color = palette.primary, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun UrlField(value: String, onValue: (String) -> Unit, placeholder: String) {
    Box(Modifier.fillMaxWidth().padding(10.dp)) { FieldBox(value, onValue, placeholder) }
}
