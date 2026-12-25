package com.istvanmakary.homatic.ui.onboarding

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.ClientCertificate
import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.ui.profile.CertificateState
import com.istvanmakary.homatic.ui.profile.ClientCertificateRow
import com.istvanmakary.homatic.ui.profile.rememberCertificateState
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.istvanmakary.homatic.core.DemoServer
import com.istvanmakary.homatic.core.HAAuth
import com.istvanmakary.homatic.core.HAError
import com.istvanmakary.homatic.core.HARoute
import com.istvanmakary.homatic.core.Http
import com.istvanmakary.homatic.core.onboarding.ServerAddress
import com.istvanmakary.homatic.core.path
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.platform.LoginBroker
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.Request

/** What the server step shows once signed in: the store loading (iOS `OnboardingServerStep.Status`). */
sealed interface ServerStatus {
    data object Loading : ServerStatus
    data class Ready(val entities: Int, val dashboards: Int) : ServerStatus
    data class Failed(val message: String) : ServerStatus
}

/**
 * Local + remote address (or the local one over a VPN), then sign-in on HA's own page (OAuth in a Custom Tab, two-step
 * code) – no password field in the app. A long-lived token still works, folded away. Once signed in, a card shows the
 * store loading. `vpn` / `local` / `error`: catalog presets.
 */
@Composable
fun OnboardingServerStep(
    nav: OnboardingNav,
    status: ServerStatus?,
    onSignedIn: (Credentials) -> Unit,
    error: String? = null,
    vpn: Boolean = false,
    local: String? = null,
    /** Catalog: shown instead of the device's client certificate. */
    certificate: CertificateState? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var localText by remember { mutableStateOf(local ?: "http://homeassistant.local:8123") }
    var remote by remember { mutableStateOf("") }
    var vpnOn by remember { mutableStateOf(vpn) }
    var token by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var signingIn by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var demoSigningIn by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf(error) }
    // mTLS (iOS `ClientCertificateRow` in a disclosure): a set certificate opens it; sign-in then uses the in-app login.
    val host = (remote.ifBlank { localText }).toHttpUrlOrNull()
    val cert = certificate ?: rememberCertificateState(host?.host, host?.port ?: 443) {}
    var showCertificate by remember { mutableStateOf(cert.info != null) }

    /** Browser login (Custom Tab) on the remote address, else on the local one if it answers like HA. Null: cancelled. */
    suspend fun login(c: Credentials): Credentials? = LoginBroker.signIn(ctx, c)

    fun fail(e: Throwable) { errorText = ClientCertificate.explain(e) ?: e.message ?: e.toString() }
    fun failureKind(e: Throwable) = if (e is ServerAddress.Invalid) "invalidAddress" else Telemetry.kind(e)

    fun signIn() {
        errorText = null
        signingIn = true
        scope.launch {
            try {
                val c = ServerAddress.validate(localText, remote, Credentials.Auth.LongLived(""), vpn = vpnOn)
                Telemetry.signal("Onboarding.signIn", mapOf("method" to "login", "result" to "started", "local" to (c.localURL != null).toString(),
                    "remote" to (c.remoteURL != null).toString(), "vpn" to vpnOn.toString()))
                val signedIn = login(c)
                if (signedIn != null) {
                    Telemetry.signal("Onboarding.signIn", mapOf("method" to "login", "result" to "ok"))
                    onSignedIn(signedIn)
                } else Telemetry.signal("Onboarding.signIn", mapOf("method" to "login", "result" to "cancelled"))
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                fail(e)
                Telemetry.signal("Onboarding.signIn", mapOf("method" to "login", "result" to "failed", "kind" to failureKind(e)))
            } finally { signingIn = false }
        }
    }

    /** The demo server as the (remote) address, signed in with the demo account; if that fails, its login page in the browser. */
    fun tryDemo() {
        errorText = null
        demoSigningIn = true
        localText = ""; vpnOn = false; remote = DemoServer.url.toString().trimEnd('/')
        scope.launch {
            val c = Credentials(remoteURL = DemoServer.url, auth = Credentials.Auth.LongLived(""))
            Telemetry.signal("Onboarding.signIn", mapOf("method" to "demo", "result" to "started"))
            try {
                val signedIn = c.copy(auth = HAAuth.demoLogin())
                Telemetry.signal("Onboarding.signIn", mapOf("method" to "demo", "result" to "ok"))
                onSignedIn(signedIn)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                Telemetry.signal("Onboarding.signIn", mapOf("method" to "demo", "result" to "browserFallback", "kind" to Telemetry.kind(e)))
                try {
                    val signedIn = login(c)
                    if (signedIn != null) {
                        Telemetry.signal("Onboarding.signIn", mapOf("method" to "demo", "result" to "ok"))
                        onSignedIn(signedIn)
                    } else Telemetry.signal("Onboarding.signIn", mapOf("method" to "demo", "result" to "cancelled"))
                } catch (e2: CancellationException) { throw e2 } catch (e2: Exception) {
                    fail(e2)
                    Telemetry.signal("Onboarding.signIn", mapOf("method" to "demo", "result" to "failed", "kind" to Telemetry.kind(e2)))
                }
            } finally { demoSigningIn = false }
        }
    }

    /** With a remote address the token is only checked over https. */
    fun testToken() {
        errorText = null
        testing = true
        scope.launch {
            try {
                val tok = token.trim()
                val c = try { ServerAddress.validate(localText, remote, Credentials.Auth.LongLived(tok), vpn = vpnOn) } catch (e: ServerAddress.Invalid) {
                    fail(e)
                    Telemetry.signal("Onboarding.signIn", mapOf("method" to "token", "result" to "failed", "kind" to "invalidAddress"))
                    return@launch
                }
                Telemetry.signal("Onboarding.signIn", mapOf("method" to "token", "result" to "started", "local" to (c.localURL != null).toString(),
                    "remote" to (c.remoteURL != null).toString(), "vpn" to vpnOn.toString()))
                try {
                    probe(c.remoteURL ?: c.localURL!!, tok, if (c.remoteURL == null) 5_000 else 10_000)
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    fail(e)
                    Telemetry.signal("Onboarding.signIn", mapOf("method" to "token", "result" to "failed", "kind" to Telemetry.kind(e)))
                    return@launch
                }
                Telemetry.signal("Onboarding.signIn", mapOf("method" to "token", "result" to "ok"))
                onSignedIn(c)
            } finally { testing = false }
        }
    }

    OnboardingPage(nav, primary = if (status == null) tr("Sign in") else tr("Continue"), primaryBusy = signingIn,
        primaryDisabled = testing || demoSigningIn,
        action = { if (status == null) signIn() else nav.next() }) {
        IconTile("server", 52.dp, ring = true)
        OnboardingTitle(tr("Connect your server"),
            tr("You sign in on your Home Assistant's own page; your password never reaches the app."))
        if (status != null) StatusCard(status) else Form(
            local = localText, onLocal = { localText = it }, remote = remote, onRemote = { remote = it },
            vpn = vpnOn, onVpn = { vpnOn = it }, error = errorText,
            demoBusy = demoSigningIn, busyElsewhere = signingIn || testing || demoSigningIn, onDemo = ::tryDemo,
            token = token, onToken = { token = it }, showToken = showToken, onShowToken = { showToken = it },
            testing = testing, canConnect = token.isNotEmpty() && !testing && !signingIn && !demoSigningIn, onConnect = ::testToken,
            certificate = cert, showCertificate = showCertificate, onShowCertificate = { showCertificate = it },
        )
    }
}

@Composable
private fun Form(
    local: String, onLocal: (String) -> Unit, remote: String, onRemote: (String) -> Unit,
    vpn: Boolean, onVpn: (Boolean) -> Unit, error: String?,
    demoBusy: Boolean, busyElsewhere: Boolean, onDemo: () -> Unit,
    token: String, onToken: (String) -> Unit, showToken: Boolean, onShowToken: (Boolean) -> Unit,
    testing: Boolean, canConnect: Boolean, onConnect: () -> Unit,
    certificate: CertificateState, showCertificate: Boolean, onShowCertificate: (Boolean) -> Unit,
) {
    OnboardingCard {
        Field("home-outline", tr("Local address"), if (vpn) tr("Through your VPN, on any network") else tr("On your home network"),
            local, onLocal, if (vpn) "http://192.168.1.10:8123" else "http://homeassistant.local:8123")
        if (vpn) ServerAddress.vpnWarning(local)?.let { warning ->
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                MdiIcon("alert", MaterialTheme.colorScheme.tertiary, 14.dp, Modifier.padding(top = 1.dp))
                Text(warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            }
        }
        Divider()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile("shield-lock-outline", 36.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(tr("Connect over VPN"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                Text(tr("WireGuard, Tailscale… – no remote address needed"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(vpn, onVpn)
        }
        if (!vpn) {
            Divider()
            Field("web", tr("Remote address (optional)"), tr("Nabu Casa or your own domain, away from home"),
                remote, onRemote, "https://….ui.nabu.casa")
        }
    }
    error?.let {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
            MdiIcon("alert", MaterialTheme.colorScheme.error, 14.dp, Modifier.padding(top = 1.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
    // No Home Assistant (yet), or App Review: the shared demo home, signed in with its published account.
    OnboardingCard(onClick = onDemo, enabled = !busyElsewhere) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile("creation", 36.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(tr("Try the demo home"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                Text(tr("No Home Assistant? Explore a shared demo home."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (demoBusy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else MdiIcon("chevron-right", MaterialTheme.colorScheme.outline, 22.dp)
        }
    }
    Disclosure(tr("Use a token instead"), showToken, onShowToken) {
        Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FieldBox(token, onToken, tr("Long-lived access token"), secret = true)
            Text(tr("HA → Profile → Security → Long-lived access tokens. The token is stored in the Android Keystore, only on this device."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onConnect, enabled = canConnect) {
                if (testing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(tr("Connect"))
            }
        }
    }
    Disclosure(tr("Client certificate (mTLS)"), showCertificate, onShowCertificate) {
        Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ClientCertificateRow(certificate)
            Text(tr("Only if your server or its reverse proxy asks for one (.p12 / .pfx). Sent only to your Home Assistant; then the sign-in page opens in the app."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Divider() {
    HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

/** A Material expandable row: the title with an expand icon, content folded away. */
@Composable
private fun Disclosure(title: String, expanded: Boolean, onToggle: (Boolean) -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        ListItem(
            headlineContent = { Text(title) },
            modifier = Modifier.clickable(role = Role.Button) { onToggle(!expanded) }.semantics { stateDescription = if (expanded) "expanded" else "collapsed" },
            trailingContent = { MdiIcon(if (expanded) "chevron-up" else "chevron-down", MaterialTheme.colorScheme.onSurfaceVariant, 24.dp) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        if (expanded) content()
    }
}

@Composable
private fun Field(icon: String, title: String, detail: String, value: String, onValue: (String) -> Unit, placeholder: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        IconTile(icon, 36.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FieldBox(value, onValue, placeholder)
        }
    }
}

/** A Material 3 outlined text field. */
@Composable
internal fun FieldBox(value: String, onValue: (String) -> Unit, placeholder: String, secret: Boolean = false, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value, onValue, modifier.fillMaxWidth(), singleLine = true, textStyle = MaterialTheme.typography.bodyMedium,
        placeholder = { Text(placeholder) },
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Uri, autoCorrectEnabled = false),
    )
}

@Composable
private fun StatusCard(status: ServerStatus) {
    OnboardingCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                when (status) {
                    ServerStatus.Loading -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    is ServerStatus.Ready -> MdiIcon("check-circle", MaterialTheme.colorScheme.primary, 30.dp)
                    is ServerStatus.Failed -> MdiIcon("wifi-alert", MaterialTheme.colorScheme.tertiary, 26.dp)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                when (status) {
                    ServerStatus.Loading -> {
                        Text(tr("Signed in"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                        Text(tr("Loading your home…"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    is ServerStatus.Ready -> {
                        Text(tr("Connected"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                        Text(tr("%lld entities · %lld dashboards", status.entities, status.dashboards), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    is ServerStatus.Failed -> {
                        Text(tr("Signed in"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                        Text(status.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
        }
    }
}

/** GET /api/ with the token: 200 if it is valid. */
private suspend fun probe(base: HttpUrl, token: String, timeoutMs: Long) = withContext(Dispatchers.IO) {
    val client = Http.ha.newBuilder().callTimeout(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS).build()
    val req = Request.Builder().url(base.path("api/")).header("Authorization", "Bearer $token").build()
    client.newCall(req).execute().use { r -> if (r.code != 200) throw HAError.AuthFailed("HTTP ${r.code}") }
}
