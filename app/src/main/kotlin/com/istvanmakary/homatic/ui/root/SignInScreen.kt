package com.istvanmakary.homatic.ui.root

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.DemoServer
import com.istvanmakary.homatic.core.HAAuth
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.platform.LoginBroker
import com.istvanmakary.homatic.ui.theme.AppBackground
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import kotlinx.coroutines.launch

/**
 * Minimal sign-in until the onboarding port (phase 3) replaces it: HA login in the browser, a long-lived token, or the
 * public demo home. Addresses: http(s) local or https remote, like iOS `Credentials.normalize`.
 */
@Composable
fun SignInScreen(onSignedIn: (Credentials) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = LocalPalette.current
    var url by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun credentials(auth: Credentials.Auth): Credentials? {
        val u = Credentials.normalize(url, "http") ?: return null
        return if (u.isHttps) Credentials(remoteURL = u, auth = auth) else Credentials(localURL = u, auth = auth)
    }

    AppBackground(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Homatic", style = Typo.bigValue, color = palette.primary, modifier = Modifier.padding(top = 48.dp, bottom = 12.dp))
            OutlinedTextField(url, { url = it }, label = { Text(tr("Server address")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(enabled = !busy && url.isNotBlank(), modifier = Modifier.fillMaxWidth(), onClick = {
                val base = Credentials.normalize(url, "http") ?: run { error = tr("Invalid address"); return@Button }
                busy = true; error = null
                scope.launch {
                    runCatching { LoginBroker.login(ctx, base) }
                        .onSuccess { a -> credentials(a)?.let(onSignedIn) }
                        .onFailure { if (it !is kotlinx.coroutines.CancellationException) error = it.message }
                    busy = false
                }
            }) { Text(tr("Sign in with Home Assistant")) }
            OutlinedTextField(token, { token = it }, label = { Text(tr("Long-lived access token")) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            OutlinedButton(enabled = !busy && url.isNotBlank() && token.isNotBlank(), modifier = Modifier.fillMaxWidth(), onClick = {
                credentials(Credentials.Auth.LongLived(token.trim()))?.let(onSignedIn) ?: run { error = tr("Invalid address") }
            }) { Text(tr("Use token")) }
            OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                busy = true; error = null
                scope.launch {
                    runCatching { HAAuth.demoLogin() }
                        .onSuccess { onSignedIn(Credentials(remoteURL = DemoServer.url, auth = it)) }
                        .onFailure { error = it.message }
                    busy = false
                }
            }) { Text(tr("Try the demo home")) }
            error?.let { Text(it, color = androidx.compose.ui.graphics.Color(0xFFFF453A), style = Typo.caption) }
        }
    }
}
