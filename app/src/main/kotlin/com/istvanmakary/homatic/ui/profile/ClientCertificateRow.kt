package com.istvanmakary.homatic.ui.profile

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.HomaticApp
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.core.profile.CertificateExpiry
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.platform.ClientCertificates
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.onboarding.FieldBox
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * State of the client certificate part (iOS `ClientCertificateRow`'s `@State`), so the row itself is plain UI and the
 * gallery can show it without a Keystore. `info`: what is set; `picked`: the chosen .p12 waiting for its password.
 */
class CertificateState(
    info: ClientCertificates.Info?,
    /** Reconnect with the changed certificate (iOS `onChange`). */
    private val onChange: () -> Unit = {},
    private val certificates: ClientCertificates? = null,
) {
    var info by mutableStateOf(info)
    var error by mutableStateOf<String?>(null)
    var picked by mutableStateOf<ByteArray?>(null)
    var confirmRemove by mutableStateOf(false)
    internal var launchPicker: () -> Unit = {}
    internal var chooseFromSystem: () -> Unit = {}

    /** The picked file's password was entered: check, then move the key into the Keystore. */
    suspend fun install(password: String) {
        val data = picked ?: return
        picked = null
        val certs = certificates ?: return
        try {
            info = withContext(Dispatchers.IO) { certs.install(data, password) }
            error = null
            Telemetry.signal("Settings.clientCertificate", mapOf("action" to "imported"))
            onChange()
        } catch (e: Exception) {
            error = e.message ?: e.toString()
            Telemetry.signal("Settings.clientCertificate", mapOf("action" to "failed", "kind" to Telemetry.kind(e)))
        }
    }

    fun remove() {
        certificates?.remove()
        info = null
        Telemetry.signal("Settings.clientCertificate", mapOf("action" to "removed"))
        onChange()
    }

    fun picked(info: ClientCertificates.Info?) {
        if (info != null) { this.info = info; error = null; Telemetry.signal("Settings.clientCertificate", mapOf("action" to "imported")); onChange() }
    }
}

/** The real state: system credential picker + `.p12` / `.pfx` through the Storage Access Framework. */
@Composable
fun rememberCertificateState(host: String?, port: Int, onChange: () -> Unit): CertificateState {
    val context = LocalContext.current
    val certs = remember { (context.applicationContext as HomaticApp).clientCertificates }
    val state = remember { CertificateState(certs.info, onChange, certs) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        state.error = null
        try {
            // Read at once: the document grant is only for this result.
            state.picked = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) { state.error = e.message ?: e.toString() }
    }
    state.launchPicker = { picker.launch(arrayOf("application/x-pkcs12", "application/octet-stream", "application/pkcs12", "*/*")) }
    state.chooseFromSystem = {
        context.findActivity()?.let { a -> certs.chooseFromSystem(a, host, port) { info -> state.picked(info) } }
    }
    return state
}

/**
 * mTLS: choose a certificate from the system credential store, or import a `.p12` / `.pfx` + its password; show and
 * remove it. Takes effect at once (the key sits in the system store / Android Keystore); `onChange` reconnects.
 * The expiry shows as a warning in red once past (iOS `ClientCertificateRow`).
 */
@Composable
fun ClientCertificateRow(state: CertificateState) {
    val palette = LocalPalette.current
    val info = state.info
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    Column(Modifier.fillMaxWidth()) {
        if (info != null) {
            val expired = CertificateExpiry.isExpired(info.expires, Clock.now())
            ProfileRow(
                info.name, icon = if (expired) "alert" else "check-decagram", iconTint = if (expired) Warning else Positive,
                detail = info.expires?.let {
                    val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(it.atZone(ZoneId.systemDefault()))
                    if (expired) tr("Expired %@", date) else tr("Expires %@", date)
                },
                trailing = { Text(tr("Remove"), style = TextStyle(fontSize = 16.sp), color = Destructive, modifier = Modifier.padding(start = 8.dp)) },
                onClick = { state.confirmRemove = true },
            )
        } else {
            ProfileRow(tr("Import certificate…"), icon = "file-plus-outline", titleColor = Theme.accent, onClick = state.launchPicker)
            RowDivider(inset = true)
            ProfileRow(tr("Choose an installed certificate…"), icon = "shield-key-outline", titleColor = Theme.accent, onClick = state.chooseFromSystem)
        }
        state.error?.let { Text(it, style = TextStyle(fontSize = 12.sp), color = Destructive, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
    }
    if (state.picked != null) PasswordDialog(state)
    if (state.confirmRemove) AlertDialog(
        onDismissRequest = { state.confirmRemove = false },
        title = { Text(tr("Remove the client certificate?")) },
        text = { Text(tr("A server that asks for it can't be reached without it.")) },
        confirmButton = { TextButton({ state.confirmRemove = false; state.remove() }) { Text(tr("Remove"), color = Destructive) } },
        dismissButton = { TextButton({ state.confirmRemove = false }) { Text(tr("Cancel")) } },
    )
}

@Composable
private fun PasswordDialog(state: CertificateState) {
    var password by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { state.picked = null },
        title = { Text(tr("Certificate password")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("The password the file was exported with."))
                FieldBox(password, { password = it }, tr("Password"), secret = true)
            }
        },
        confirmButton = { TextButton({ val p = password; password = ""; scope.launch { state.install(p) } }) { Text(tr("Import")) } },
        dismissButton = { TextButton({ state.picked = null }) { Text(tr("Cancel")) } },
    )
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
