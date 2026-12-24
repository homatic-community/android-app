package com.istvanmakary.homatic.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Server addresses + how we authenticate. The secret (long-lived token or OAuth refresh token) is stored only by the
 * app's [CredentialStore] (Keystore-wrapped file); OAuth access tokens are kept in memory ([HAAuth]).
 * `localURL`: on one of `homeSSIDs` when the Wi-Fi name is readable, otherwise when it answers like an HA server.
 * `remoteURL` (Nabu Casa) must be https. `viaVPN`: the local address is reached over a VPN from anywhere.
 */
data class Credentials(
    val localURL: HttpUrl? = null,
    val remoteURL: HttpUrl? = null,
    val homeSSIDs: List<String> = emptyList(),
    val viaVPN: Boolean = false,
    val auth: Auth,
) {
    @Serializable
    sealed class Auth {
        /** Pasted long-lived access token (HA → Profile → Security). */
        @Serializable @SerialName("longLived")
        data class LongLived(val token: String) : Auth() { override fun toString() = "LongLived(…)" }

        /** HA login (OAuth): short-lived access tokens are fetched with this refresh token. */
        @Serializable @SerialName("oauth")
        data class OAuth(val refresh: String) : Auth() { override fun toString() = "OAuth(…)" }

        /** Stable view identity for the signed-in session (changes on re-login / new token). */
        val id: String get() = when (this) {
            is LongLived -> "llat-" + token.takeLast(6)
            is OAuth -> "oauth-" + refresh.takeLast(6)
        }
    }

    companion object {
        /** OAuth client: the page lists `redirect` as an allowed redirect_uri (`auth-page/`, Cloudflare Worker). */
        const val CLIENT_ID = Homatic.OAUTH_CLIENT_ID
        const val REDIRECT = Homatic.OAUTH_REDIRECT

        fun websocketURL(base: HttpUrl): String =
            (if (base.isHttps) "wss" else "ws") + "://" + base.host + portSuffix(base) + "/api/websocket"

        private fun portSuffix(u: HttpUrl) = if (u.port == HttpUrl.defaultPort(u.scheme)) "" else ":${u.port}"

        /** "homeassistant.local:8123" → "http://homeassistant.local:8123"; drops path / trailing slash. Null if not a URL. */
        fun normalize(raw: String, defaultScheme: String): HttpUrl? {
            var s = raw.trim()
            if (s.isEmpty()) return null
            if (!s.contains("://")) s = "$defaultScheme://$s"
            val scheme = s.substringBefore("://").lowercase()
            if (scheme != "http" && scheme != "https") return null
            val u = ("$scheme://" + s.substringAfter("://")).toHttpUrlOrNull() ?: return null
            if (u.host.isEmpty()) return null
            return u.newBuilder().encodedPath("/").query(null).fragment(null).build()
        }
    }
}

/** Base URL + relative path, like Swift's `appendingPathComponent` on a bare origin. */
fun HttpUrl.path(p: String): HttpUrl = resolve("/" + p.trimStart('/')) ?: error("bad path $p")

/** The origin as text without the trailing slash ("http://homeassistant.local:8123"). */
val HttpUrl.origin: String
    get() = scheme + "://" + (if (host.contains(':')) "[$host]" else host) + (if (port == HttpUrl.defaultPort(scheme)) "" else ":$port")

/** Persists credentials. The app's implementation wraps the secret with an Android Keystore AES-GCM key. */
interface CredentialStore {
    fun load(): Credentials?
    fun save(c: Credentials)
    fun clear()
}
