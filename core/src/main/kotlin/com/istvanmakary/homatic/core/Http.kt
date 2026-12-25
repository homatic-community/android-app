package com.istvanmakary.homatic.core

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509KeyManager
import javax.net.ssl.X509TrustManager

/**
 * HTTP clients. [ha] talks to the HA server: it presents the client certificate (mTLS) when one is set and asked for,
 * and follows redirects only within the same origin (a token in a header or form body must never be re-sent elsewhere).
 * [plain] is for everything else (plugin registries, radar tiles, feedback): never the client certificate.
 */
object Http {
    /** The app installs the system-credential-store / imported-PKCS#12 key manager here ([ClientCertificate]). */
    @Volatile private var keyManager: X509KeyManager? = null
    @Volatile private var haClient: OkHttpClient? = null

    private val base: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    }

    /** Everything that isn't the HA server: plain http only toward local addresses (iOS ATS NSAllowsLocalNetworking). */
    val plain: OkHttpClient by lazy { base.newBuilder().addNetworkInterceptor(LocalCleartextOnly).build() } // network interceptor: also sees every redirect hop

    val ha: OkHttpClient
        get() = haClient ?: synchronized(this) { haClient ?: build(keyManager).also { haClient = it } }

    fun setClientKeyManager(km: X509KeyManager?) = synchronized(this) {
        keyManager = km
        haClient?.let { old -> old.dispatcher.executorService.shutdown(); old.connectionPool.evictAll() }
        haClient = null
    }

    private fun build(km: X509KeyManager?): OkHttpClient {
        val b = base.newBuilder()
            .followRedirects(false).followSslRedirects(false)
            .addInterceptor(SameOriginRedirects)
            .pingInterval(0, TimeUnit.SECONDS)
        // Always a key manager: without a certificate it answers "none" but notes that the server asked.
        run {
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }
            val tm = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
            val ctx = SSLContext.getInstance("TLS").apply { init(arrayOf<KeyManager>(CertAskNoting(km ?: NoClientCert)), arrayOf(tm), null) }
            b.sslSocketFactory(ctx.socketFactory, tm)
        }
        return b.build()
    }

    fun sameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.scheme.equals(b.scheme, true) && a.host.equals(b.host, true) && a.port == b.port
}

/**
 * Refuses cleartext http unless the host is a private / link-local / loopback IP, `*.local` or `localhost`. The HA client
 * is exempt (the user's own server may be any LAN name); every other client must not send anything unencrypted
 * to the internet. Throws before a connection is opened.
 */
object LocalCleartextOnly : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url
        if (!url.isHttps && !isLocalHost(url.host)) throw java.io.IOException("Cleartext http is only allowed to local addresses")
        return chain.proceed(chain.request())
    }

    fun isLocalHost(host: String): Boolean {
        val h = host.trim('[', ']').trimEnd('.').lowercase()
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local")) return true
        val v4 = h.split('.')
        if (v4.size == 4 && v4.all { p -> p.isNotEmpty() && p.length <= 3 && p.all { it.isDigit() } }) {
            val o = v4.map { it.toInt() }
            if (o.any { it > 255 }) return false
            return o[0] == 10 || o[0] == 127 || (o[0] == 172 && o[1] in 16..31) || (o[0] == 192 && o[1] == 168) || (o[0] == 169 && o[1] == 254)
        }
        if (':' in h && h.all { it.isLetterOrDigit() || it == ':' || it == '.' || it == '%' }) {
            val bytes = runCatching { java.net.InetAddress.getByName(h.substringBefore('%')).address }.getOrNull() ?: return false
            if (bytes.size == 4) return isLocalHost(bytes.joinToString(".") { (it.toInt() and 0xff).toString() })
            val b0 = bytes[0].toInt() and 0xff; val b1 = bytes[1].toInt() and 0xff
            val loop = bytes.take(15).all { it.toInt() == 0 } && bytes[15].toInt() == 1
            return loop || (b0 == 0xfe && (b1 and 0xc0) == 0x80) || (b0 and 0xfe) == 0xfc
        }
        return false
    }
}

/** Follows up to 5 redirects, only to the same scheme + host + port; a cross-origin redirect is returned as is. */
object SameOriginRedirects : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        var request = chain.request()
        var response = chain.proceed(request)
        repeat(5) {
            if (response.code !in setOf(301, 302, 303, 307, 308)) return response
            val target = response.header("Location")?.let { request.url.resolve(it) } ?: return response
            if (!Http.sameOrigin(request.url, target)) return response
            response.close()
            val keepBody = response.code == 307 || response.code == 308
            request = request.newBuilder().url(target).apply {
                if (!keepBody && request.method != "GET" && request.method != "HEAD") method("GET", null)
            }.build()
            response = chain.proceed(request)
        }
        return response
    }
}

/** Notes when a server asked for a certificate we had no alias for, so the error can say so ([ClientCertificate.explain]). */
private class CertAskNoting(private val km: X509KeyManager) : X509KeyManager by km {
    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, socket: java.net.Socket?): String? =
        km.chooseClientAlias(keyType, issuers, socket).also { if (it == null) ClientCertificate.noteAskedWithout() }
}

private object NoClientCert : X509KeyManager {
    override fun getClientAliases(keyType: String?, issuers: Array<out java.security.Principal>?) = null
    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, socket: java.net.Socket?) = null
    override fun getServerAliases(keyType: String?, issuers: Array<out java.security.Principal>?) = null
    override fun chooseServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, socket: java.net.Socket?) = null
    override fun getCertificateChain(alias: String?) = null
    override fun getPrivateKey(alias: String?) = null
}

/** mTLS state shared with the app's certificate screen. Storage (KeyChain alias / Keystore PKCS#12) lives in the app. */
object ClientCertificate {
    @Volatile var isSet: Boolean = false
    @Volatile private var askedWithoutAt: Long? = null

    fun noteAskedWithout() { askedWithoutAt = monoMillis() }

    /** A failure right after a server asked for a certificate we don't have: the message says so. */
    fun explain(error: Throwable): String? {
        if (error is javax.net.ssl.SSLHandshakeException && error.message?.contains("certificate_required") == true && isSet) {
            return tr("The server rejected the client certificate")
        }
        val at = askedWithoutAt ?: return null
        if (isSet || monoMillis() - at > 30_000) return null
        return tr("The server asks for a client certificate (mTLS) – import it under Client certificate.")
    }
}
