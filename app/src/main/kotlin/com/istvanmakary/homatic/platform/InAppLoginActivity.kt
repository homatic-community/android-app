package com.istvanmakary.homatic.platform

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Bundle
import android.webkit.ClientCertRequest
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.net.http.SslError
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.istvanmakary.homatic.ui.icons.MdiIcon
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.istvanmakary.homatic.HomaticApp
import com.istvanmakary.homatic.core.ClientCertificate
import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.theme.AppBackground
import com.istvanmakary.homatic.ui.theme.HomaticTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * mTLS sign-in (iOS `InAppLogin`): a Custom Tab can't present the app's client certificate, so with one set, HA's login
 * page opens here instead – no website data kept, no script of ours on the page, the certificate only for the login
 * host. It catches the `homatic://auth` redirect and hands it to [LoginBroker] like the redirect activity does. Not
 * exported: only [LoginBroker] starts it.
 */
class InAppLoginActivity : ComponentActivity() {
    private var delivered = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(EXTRA_URL)?.let(Uri::parse)
        val host = url?.host
        if (url == null || host == null || url.scheme != "https" && url.scheme != "http") { finish(); return }
        clearWebData()
        val app = application as HomaticApp
        setContent {
            val appearance = com.istvanmakary.homatic.AppSettings(this).appearance
            HomaticTheme(dark = appearance != com.istvanmakary.homatic.AppSettings.Appearance.light &&
                (appearance == com.istvanmakary.homatic.AppSettings.Appearance.dark || androidx.compose.foundation.isSystemInDarkTheme())) {
                AppBackground(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().statusBarsPadding()) {
                        LoginBar(host) { finish() }
                        AndroidView({ ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true // HA's login page is a web app
                                settings.domStorageEnabled = true
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                        val u = request.url
                                        if (u.toString().startsWith(Credentials.REDIRECT)) {
                                            delivered = true
                                            LoginBroker.deliver(u)
                                            finish()
                                            return true
                                        }
                                        // Only the web: no intents or other schemes from the page.
                                        return u.scheme != "https" && u.scheme != "http"
                                    }

                                    /** A main-frame load error ends the login with the error on the sign-in screen (iOS didFailProvisionalNavigation). */
                                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                        if (!request.isForMainFrame) return
                                        failLogin(error.description?.toString() ?: tr("Couldn't load"))
                                    }

                                    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                                        handler.cancel()
                                        failLogin(tr("Couldn't load"))
                                    }

                                    /** The client certificate goes to the login host only. */
                                    override fun onReceivedClientCertRequest(view: WebView, request: ClientCertRequest) {
                                        if (request.host != host) { request.cancel(); return }
                                        lifecycleScope.launch {
                                            val kc = withContext(Dispatchers.IO) { app.clientCertificates.keyAndChain() }
                                            if (kc != null) request.proceed(kc.first, kc.second) else request.cancel()
                                        }
                                    }
                                }
                                loadUrl(url.toString())
                            }
                        }, Modifier.fillMaxSize())
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun LoginBar(host: String, onCancel: () -> Unit) {
        val cancel = tr("Cancel")
        CenterAlignedTopAppBar(
            title = { Text(host, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium) },
            navigationIcon = { IconButton(onCancel, Modifier.semantics { contentDescription = cancel }) { MdiIcon("mdi:close", MaterialTheme.colorScheme.onSurface, 24.dp) } },
            colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = Color.Transparent),
        )
    }

    private fun failLogin(text: String) {
        if (delivered) return
        delivered = true
        // The text may say why a server wanted a certificate it didn't get (iOS ClientCertificate.explain).
        LoginBroker.fail(java.io.IOException(ClientCertificate.explain(java.io.IOException(text)) ?: text))
        finish()
    }

    override fun onDestroy() {
        // Closed without the redirect (Cancel, back): the waiting login fails as cancelled.
        if (!delivered && isFinishing) LoginBroker.cancel()
        clearWebData()
        super.onDestroy()
    }

    /** Non-persistent like iOS's `.nonPersistent()` store: nothing of the login page outlives it. */
    private fun clearWebData() {
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
    }

    companion object {
        const val EXTRA_URL = "url"
    }
}
