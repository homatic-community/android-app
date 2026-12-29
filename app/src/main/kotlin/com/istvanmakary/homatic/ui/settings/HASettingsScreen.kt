package com.istvanmakary.homatic.ui.settings

import android.annotation.SuppressLint
import android.graphics.Color as AColor
import android.net.Uri
import android.view.ViewGroup
import android.webkit.ClientCertRequest
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.istvanmakary.homatic.HomaticApp
import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.common.LoadingView
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.AppBackground
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Profile → Home Assistant settings: HA's own `/config` pages in a WebView, signed in with the app's session (frontend
 * external auth, `?external_auth=1`). The page gets only the short-lived access token; the refresh token stays in the
 * app. On the external bus `config/get` is answered with `hasSidebar: true` (no web sidebar; back leaves). Admins only.
 *
 * Bridge: `WebViewCompat.addWebMessageListener` restricted to the server's origin, main frame only, replies through the
 * sender's `JavaScriptReplyProxy` – never `addJavascriptInterface`, which every frame and origin would see. A document-start
 * script (same origin rule) provides the `window.externalApp` the HA frontend calls on Android.
 * Cookies and web storage of this WebView are cleared when the screen closes (no per-instance ephemeral store on Android).
 */
@Composable
fun HASettingsScreen(preview: Boolean = false) {
    val store = LocalStore.current
    val base by store.connection.baseURL.collectAsState()
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val palette = LocalPalette.current
    AppBackground(Modifier.fillMaxSize()) {
        val b = base
        if (!preview && b != null) {
            androidx.compose.runtime.key(attempt) {
                HAFrontendView(b, store.connection, onLoaded = { loading = false }, onError = { loading = false; error = it },
                    modifier = Modifier.fillMaxSize().alpha(if (loading || error != null) 0f else 1f))
            }
        }
        when {
            error != null -> Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                MdiIcon("mdi:alert-outline", palette.secondary, 40.dp)
                Text(tr("Couldn't load"), style = Typo.sectionTitle, color = palette.primary, modifier = Modifier.padding(top = 10.dp))
                Text(error!!, style = Typo.rowName, color = palette.secondary, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
                OutlinedButton({ error = null; loading = true; attempt++ }, Modifier.padding(top = 16.dp)) { Text(tr("Try again")) }
            }
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingView() }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
@Composable
private fun HAFrontendView(base: HttpUrl, connection: HAConnection, onLoaded: () -> Unit, onError: (String) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as HomaticApp
    val scope = rememberCoroutineScope()
    val origin = remember(base) { originOf(base) }
    val holder = remember { arrayOfNulls<WebView>(1) }
    // The bridge is the only way the page gets its token: without it HA would show its own login page (not the app's session).
    val supported = remember {
        WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    }
    LaunchedEffect(supported) { if (!supported) onError(tr("This device's WebView is too old for the Home Assistant settings. Update Android System WebView.")) }
    // System back walks the page history first (iOS: the web view's back gesture), then leaves the screen.
    var canGoBack by remember { mutableStateOf(false) }
    BackHandler(enabled = canGoBack) { holder[0]?.goBack() }
    DisposableEffect(Unit) {
        onDispose {
            holder[0]?.let { w -> w.stopLoading(); w.destroy() }
            // Nothing of the session outlives the screen (the cache may stay: HA's own static files).
            CookieManager.getInstance().removeAllCookies(null)
            WebStorage.getInstance().deleteAllData()
        }
    }
    AndroidView(modifier = modifier, factory = { ctx ->
        WebView(ctx).apply {
            holder[0] = this
            // Without explicit MATCH_PARENT the view gets WRAP_CONTENT, and WebView then lays the page out with a zero
            // viewport height: 100vh = 0, so the whole HA frontend collapses to nothing (black page).
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundColor(AColor.TRANSPARENT)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                setSupportMultipleWindows(false) // target=_blank stays here; foreign URLs leave via shouldOverrideUrlLoading
                javaScriptCanOpenWindowsAutomatically = false
                safeBrowsingEnabled = true
            }
            if (supported) {
                WebViewCompat.addDocumentStartJavaScript(this, BRIDGE_JS, setOf(origin))
                WebViewCompat.addWebMessageListener(this, BRIDGE, setOf(origin)) { _, message, sourceOrigin, isMainFrame, reply ->
                    // Answers only to the HA page itself, never to an iframe or another site.
                    if (!isMainFrame || originOf(sourceOrigin) != origin) return@addWebMessageListener
                    handle(message, reply, connection, scope)
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url
                    if (sameOrigin(url, base) || url.scheme in setOf("about", "blob", "data")) return false
                    if (!request.isForMainFrame) return false
                    if (url.scheme in setOf("http", "https", "mailto", "tel")) {
                        runCatching { CustomTabsIntent.Builder().build().launchUrl(view.context, url) }
                    }
                    return true
                }

                override fun onPageFinished(view: WebView, url: String) = onLoaded()

                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) { canGoBack = view.canGoBack() }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) onError(error.description?.toString() ?: tr("Couldn't load"))
                }

                /** mTLS: the client certificate goes to HA's own host only. */
                override fun onReceivedClientCertRequest(view: WebView, request: ClientCertRequest) {
                    if (request.host != base.host) { request.cancel(); return }
                    scope.launch {
                        val kc = withContext(Dispatchers.IO) { app.clientCertificates.keyAndChain() }
                        if (kc != null) request.proceed(kc.first, kc.second) else request.cancel()
                    }
                }
            }
            if (supported) loadUrl(frontendURL(base, "/config"))
        }
    }, update = { w ->
        // Local ↔ remote switch: continue on the new address, same page.
        val current = w.url?.toHttpUrlOrNull()
        if (supported && current != null && !(current.scheme == base.scheme && current.host == base.host && current.port == base.port)) {
            val path = current.encodedPath.takeIf { it.startsWith("/config") } ?: "/config"
            w.loadUrl(frontendURL(base, path))
        }
    })
}

private const val BRIDGE = "homaticBridge"

/** `window.externalApp` as the HA frontend expects it on Android, forwarding to the restricted message listener. */
private val BRIDGE_JS = """
    (function () {
      var b = window.$BRIDGE; if (!b) return;
      b.onmessage = function (e) {
        try { var m = JSON.parse(e.data);
          if (m.bus) { window.externalBus && window.externalBus(m.bus); return; }
          var f = window[m.callback]; if (typeof f === "function") f.apply(null, m.args);
        } catch (err) {}
      };
      function send(h, p) { b.postMessage(JSON.stringify({ h: h, p: p })); }
      window.externalApp = Object.freeze({
        getExternalAuth: function (p) { send("getExternalAuth", p); },
        revokeExternalAuth: function (p) { send("revokeExternalAuth", p); },
        externalBus: function (p) { send("externalBus", p); }
      });
    })();
""".trimIndent()

private val CALLBACK = Regex("[A-Za-z_$][A-Za-z0-9_$]*")

private fun handle(message: WebMessageCompat, reply: JavaScriptReplyProxy, connection: HAConnection, scope: CoroutineScope) {
    val outer = runCatching { parseJson(message.data ?: return) }.getOrNull() ?: return
    // The frontend passes its payload as a JSON string (Android) – parse it once more.
    val p = outer["p"].string?.let { runCatching { parseJson(it) }.getOrNull() } ?: outer["p"]
    when (outer["h"].string) {
        "externalBus" -> {
            // Only `config/get` is answered (`hasSidebar`); the rest needs nothing from the app.
            if (p["type"].string != "config/get") return
            val id = p["id"].int ?: return
            reply.postMessage(jsonOf("bus" to jsonOf("id" to id, "type" to "result", "success" to true, "result" to jsonOf("hasSidebar" to true))).toString())
        }
        "getExternalAuth" -> {
            val cb = p["callback"].string?.takeIf { CALLBACK.matches(it) } ?: return
            val force = p["force"].bool ?: false
            scope.launch {
                val args = runCatching { connection.frontendAccessToken(force) }.fold(
                    { (token, expiresIn) -> json(listOf(true, jsonOf("access_token" to token, "expires_in" to expiresIn))) },
                    { json(listOf(false)) },
                )
                reply.postMessage(jsonOf("callback" to cb, "args" to args).toString())
            }
        }
        "revokeExternalAuth" -> {
            // Log out on the web page: the app's session is signed out in the app (Profile → Sign out), not here.
            val cb = p["callback"].string?.takeIf { CALLBACK.matches(it) } ?: return
            reply.postMessage(jsonOf("callback" to cb, "args" to listOf(false)).toString())
        }
    }
}

private fun frontendURL(base: HttpUrl, path: String) =
    base.newBuilder().encodedPath(path).query(null).addQueryParameter("external_auth", "1").build().toString()

private fun originOf(u: HttpUrl) = u.scheme + "://" + u.host + (if (u.port == HttpUrl.defaultPort(u.scheme)) "" else ":${u.port}")
private fun originOf(u: Uri): String {
    val scheme = u.scheme ?: return ""
    val port = if (u.port == -1 || u.port == HttpUrl.defaultPort(scheme)) "" else ":${u.port}"
    return "$scheme://${u.host}$port"
}

private fun sameOrigin(u: Uri, base: HttpUrl): Boolean = originOf(u) == originOf(base)
