package com.istvanmakary.homatic.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.util.UUID
import java.util.concurrent.TimeUnit

/** The public demo home (`demo-server/`, a mock HA on Cloudflare) and its published, shared account. */
object DemoServer {
    val url: HttpUrl = "https://demo.homatic.app/".toHttpUrl()
    const val USERNAME = "demo"
    const val PASSWORD = "homatic-demo"
}

/**
 * HA login (OAuth / IndieAuth) and access tokens. Long-lived tokens are used as is; with OAuth a 30-minute access
 * token is fetched with the refresh token and kept in memory only. The refresh token goes only where the access token
 * would: the route [HARoute.pick] chose (https remote, or a local address that answered as HA).
 */
class HAAuth(val auth: Credentials.Auth) {
    sealed class Failure(message: String) : Exception(message) {
        /** `invalid_grant`: the refresh token was revoked (HA → Profile → Security) or the user was removed. */
        class Revoked : Failure(tr("The session has expired. Please sign in again."))
        class BadState : Failure(tr("Sign-in failed. Please try again."))
        class Http(val code: Int) : Failure(tr("Sign-in failed (HTTP %lld)", code))
    }

    data class Token(val value: String, val expiresAtMs: Long) { override fun toString() = "Token(…)" }

    @Volatile private var access: Token? = (auth as? Credentials.Auth.OAuth)?.let { handoff.remove(it.refresh) }
    private val lock = Mutex()
    /** The refresh in flight and the address it went to. */
    private var refreshing: Pair<HttpUrl, CompletableDeferred<Token>>? = null

    /** Milliseconds the cached access token is still valid for (null: none / long-lived). */
    val validForMs: Long? get() = access?.let { it.expiresAtMs - System.currentTimeMillis() }

    /** The server rejected the access token: the next call refreshes. */
    fun forgetAccessToken() { access = null }

    /**
     * A usable access token: the cached one if valid for > `minValidityMs` more, else one refresh (concurrent callers on
     * the same address share it; a caller on another route doesn't wait for one stuck on the old, e.g. a dead local address).
     */
    suspend fun accessToken(base: HttpUrl, minValidityMs: Long = 60_000): String {
        val refresh = when (auth) {
            is Credentials.Auth.LongLived -> return auth.token
            is Credentials.Auth.OAuth -> auth.refresh
        }
        val (deferred, owner) = lock.withLock {
            access?.let { if (it.expiresAtMs - System.currentTimeMillis() > minValidityMs && !forceExpired) return it.value }
            refreshing?.let { (b, d) -> if (b == base) return@withLock d to false }
            val d = CompletableDeferred<Token>()
            refreshing = base to d
            d to true
        }
        if (owner) {
            try {
                val t = refresh(refresh, base)
                access = t
                deferred.complete(t)
            } catch (e: Throwable) {
                deferred.completeExceptionally(e)
            } finally {
                lock.withLock { if (refreshing?.second === deferred) refreshing = null }
            }
        }
        return deferred.await().value
    }

    /** Sign out: deletes the refresh token on the server (and every access token made with it). Best effort. */
    suspend fun revoke(base: HttpUrl) {
        val refresh = (auth as? Credentials.Auth.OAuth)?.refresh ?: return
        runCatching { post(base, "auth/revoke", mapOf("token" to refresh), timeoutMs = 5_000) }
        access = null
    }

    /** A browser login in progress: the state is checked once and then forgotten (replay of the callback fails). */
    class PendingLogin internal constructor(val base: HttpUrl, private var state: String?) {
        val authorizeURL: HttpUrl = base.path("auth/authorize").newBuilder()
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", Credentials.CLIENT_ID)
            .addQueryParameter("redirect_uri", Credentials.REDIRECT)
            .addQueryParameter("state", state)
            .build()

        /** Callback (`homatic://auth?code=…&state=…`) → tokens; the fresh access token is handed to the first connect. */
        suspend fun complete(callback: String): Credentials.Auth {
            val expected = synchronized(this) { state.also { state = null } } ?: throw Failure.BadState()
            return exchange(callback, expected, base)
        }
    }

    companion object {
        /** `HA_AUTH_EXPIRED=1` (debug): the cached access token always counts as expired. */
        @Volatile var forceExpired = false

        /** Access tokens from a login that just happened, so the first connect doesn't refresh again. Keyed by refresh token. */
        private val handoff = java.util.concurrent.ConcurrentHashMap<String, Token>()

        fun beginLogin(base: HttpUrl): PendingLogin = PendingLogin(base, UUID.randomUUID().toString())

        /**
         * The demo server's shared account, signed in without a browser: its login page is a plain form, so the app posts
         * the published demo credentials itself and reads the code from the redirect. Only ever sent to [DemoServer.url].
         */
        suspend fun demoLogin(): Credentials.Auth = withContext(Dispatchers.IO) {
            val base = DemoServer.url
            val state = UUID.randomUUID().toString()
            val form = FormBody.Builder()
                .add("client_id", Credentials.CLIENT_ID).add("redirect_uri", Credentials.REDIRECT)
                .add("state", state).add("username", DemoServer.USERNAME).add("password", DemoServer.PASSWORD).build()
            val client = Http.plain.newBuilder().followRedirects(false).followSslRedirects(false)
                .callTimeout(10, TimeUnit.SECONDS).build()
            val location = client.newCall(Request.Builder().url(base.path("auth/authorize")).post(form).build()).execute().use { r ->
                val loc = r.header("Location")
                if (r.code != 302 || loc == null || !loc.startsWith(Credentials.REDIRECT)) throw Failure.Http(r.code)
                loc
            }
            exchange(location, state, base)
        }

        private suspend fun exchange(callback: String, state: String, base: HttpUrl): Credentials.Auth {
            // homatic://auth?… isn't an http URL; read the query through a stand-in.
            val q = ("http://x/?" + callback.substringAfter('?', "")).toHttpUrlOrNull() ?: throw Failure.BadState()
            if (q.queryParameter("state") != state) throw Failure.BadState()
            val code = q.queryParameter("code") ?: throw Failure.BadState()
            val json = post(base, "auth/token", mapOf("grant_type" to "authorization_code", "code" to code, "client_id" to Credentials.CLIENT_ID))
            val refresh = json["refresh_token"].string ?: throw Failure.BadState()
            val token = token(json) ?: throw Failure.BadState()
            handoff.clear(); handoff[refresh] = token
            return Credentials.Auth.OAuth(refresh)
        }

        private suspend fun refresh(refresh: String, base: HttpUrl): Token {
            val started = monoMillis()
            val json = post(base, "auth/token", mapOf("grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to Credentials.CLIENT_ID))
            val t = token(json) ?: throw Failure.BadState()
            AppLog.connection.notice("token refreshed via ${base.host} in ${monoMillis() - started} ms")
            return t
        }

        private fun token(json: JSON): Token? {
            val t = json["access_token"].string ?: return null
            return Token(t, System.currentTimeMillis() + ((json["expires_in"].double ?: 1800.0) * 1000).toLong())
        }

        private suspend fun post(base: HttpUrl, path: String, form: Map<String, String>, timeoutMs: Long = 10_000): JSON =
            withContext(Dispatchers.IO) {
                val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
                val client = Http.ha.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
                client.newCall(Request.Builder().url(base.path(path)).post(body).build()).execute().use { r ->
                    val json = runCatching { parseJson(r.body.string()) }.getOrNull()
                    if ((r.code == 400 || r.code == 403) && json["error"].string == "invalid_grant") throw Failure.Revoked()
                    if (r.code != 200 || json == null) throw Failure.Http(r.code)
                    json
                }
            }
    }
}
