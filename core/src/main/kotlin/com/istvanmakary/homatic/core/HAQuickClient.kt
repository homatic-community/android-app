package com.istvanmakary.homatic.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.InterruptedIOException
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit

/** The app's live connection, while it has one: widgets / tiles / shortcuts use it instead of opening a second one. */
interface HALiveSource {
    suspend fun callService(call: EntityService.Call, entityID: String)
    fun existingEntity(id: String): Entity?
    fun allEntities(): List<Entity>
}

/**
 * One-shot Home Assistant calls for widgets, Quick Settings tiles, Device Controls and shortcuts, which can run with
 * no UI. Uses the foreground app's socket if it is up ([liveSource]); otherwise one REST request over the route
 * [HARoute.pick] picks, with the saved credentials. Service calls are sent **once** (never resent after a timeout).
 */
object HAQuickClient {
    sealed class Failure(message: String) : Exception(message) {
        class SignedOut : Failure(tr("Sign in to Homatic first."))
        class Http(val code: Int, detail: String?) : Failure(detail ?: tr("Home Assistant error (HTTP %lld)", code))
    }

    /** Set by the app. */
    @Volatile var credentialStore: CredentialStore? = null
    /** The app's store while foreground and connected. */
    @Volatile var liveSource: (() -> HALiveSource?)? = null
    /** The network right now (the app reads `ConnectivityManager.activeNetwork` once). */
    @Volatile var currentPath: (() -> NetworkPath?)? = null
    @Volatile var currentSSID: (suspend () -> String?)? = null

    /** Reused while the process lives, so OAuth refreshes the access token only when it expires. */
    @Volatile private var auth: HAAuth? = null
    private val routeLock = Mutex()
    /** The last pick, reused for a few seconds: a widget refreshing several entities probes the local address once. */
    private var lastRoute: Triple<Credentials, Pair<HttpUrl, HARoute>, Long>? = null

    suspend fun callService(call: EntityService.Call, entityID: String) {
        liveSource?.invoke()?.let { it.callService(call, entityID); return }
        request("api/services/${call.domain}/${call.service}", "POST", jsonOf("entity_id" to entityID).toString())
    }

    /** The entity's current state (null: no such entity). */
    suspend fun state(entityID: String): Entity? {
        liveSource?.invoke()?.let { return it.existingEntity(entityID) }
        return try { entity(request("api/states/$entityID")) } catch (e: Failure.Http) { if (e.code == 404) null else throw e }
    }

    /** Every entity's state: builds the shortcut catalog when the app hasn't saved one yet. */
    suspend fun allStates(): List<Entity> {
        liveSource?.invoke()?.let { return it.allEntities() }
        return request("api/states").array.orEmpty().mapNotNull(::entity)
    }

    /** Several entities' states, by id (missing ones left out). Few: one request each; many: one `api/states`. */
    suspend fun states(ids: List<String>): Map<String, Entity> {
        val wanted = ids.toSet()
        liveSource?.invoke()?.let { live -> return wanted.mapNotNull { live.existingEntity(it) }.associateBy { it.id } }
        if (wanted.size > 3) {
            return request("api/states").array.orEmpty().filter { it["entity_id"].string in wanted }.mapNotNull(::entity)
                .groupBy { it.id }.mapValues { it.value.first() }
        }
        return coroutineScope { wanted.map { async { state(it) } }.awaitAll() }.filterNotNull().associateBy { it.id }
    }

    /** A JSON POST (mobile_app registration, webhooks), over the same route and auth as everything else here. */
    suspend fun post(path: String, body: JSON): JSON = request(path, "POST", body.toString())

    /**
     * Any REST call, errors thrown (not read as an empty answer): the doorbell automation's config (GET / POST / DELETE,
     * `Failure.Http` 404 when there is none).
     */
    suspend fun send(path: String, method: String = "GET", body: JSON? = null): JSON {
        val bytes = raw(path, method, body?.toString(), 32L * 1024 * 1024)
        return runCatching { parseJson(bytes.decodeToString()) }.getOrDefault(kotlinx.serialization.json.JsonNull)
    }

    /**
     * The base URL of the route picked now and a valid access token: the doorbell's own WebSocket (iOS
     * `HAQuickClient.endpoint`), which rings with the app closed, where the app's connection isn't up.
     */
    suspend fun endpoint(): Pair<HttpUrl, String> {
        val c = credentialStore?.load() ?: throw Failure.SignedOut()
        val a = auth?.takeIf { it.auth == c.auth } ?: HAAuth(c.auth).also { auth = it }
        val (base, _) = route(c) ?: throw HAError.NotHome()
        return base to a.accessToken(base)
    }

    /** Raw bytes (notification images: `camera_proxy`, `/api/image/...`), capped at `maxBytes`. */
    suspend fun data(path: String, maxBytes: Long = 10L * 1024 * 1024): ByteArray = raw(path, "GET", null, maxBytes)

    fun entity(j: JSON): Entity? {
        val id = j["entity_id"].string ?: return null
        val lc = j["last_changed"].string?.let(::parseDate)
        return Entity(
            id = id, exists = true, state = j["state"].string ?: "unknown", attributes = j["attributes"].obj ?: emptyMap(),
            lastChanged = lc ?: Instant.EPOCH, lastUpdated = j["last_updated"].string?.let(::parseDate) ?: lc ?: Instant.EPOCH,
        )
    }

    /** HA's ISO 8601 timestamps, with or without fractional seconds. */
    fun parseDate(s: String): Instant? = runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull()

    private suspend fun request(path: String, method: String = "GET", body: String? = null): JSON =
        runCatching { parseJson(raw(path, method, body, 32L * 1024 * 1024).decodeToString()) }.getOrElse { if (it is Failure || it is HAError) throw it else kotlinx.serialization.json.JsonNull }

    private suspend fun raw(path: String, method: String, body: String?, maxBytes: Long): ByteArray {
        val c = credentialStore?.load() ?: throw Failure.SignedOut()
        val a = auth?.takeIf { it.auth == c.auth } ?: HAAuth(c.auth).also { auth = it }
        val (base, route) = route(c) ?: throw HAError.NotHome()
        return try {
            send(path, method, body, base, route, a, maxBytes)
        } catch (e: Failure.Http) {
            if (e.code != 401) {
                routeLock.withLock { lastRoute = null } // any non-401 failure: pick the route again next time
                throw e
            }
            val remote = c.remoteURL
            if (route == HARoute.local && remote != null) {
                // Another HA on the "local" address (someone else's network): ours is the remote one.
                send(path, method, body, remote, HARoute.remote, a, maxBytes)
            } else {
                // OAuth: the cached access token may have been revoked: once more with a fresh one.
                if (c.auth !is Credentials.Auth.OAuth) throw HAError.AuthFailed("HTTP 401")
                a.forgetAccessToken()
                send(path, method, body, base, route, a, maxBytes)
            }
        } catch (e: Throwable) {
            routeLock.withLock { lastRoute = null } // e.g. just left the Wi-Fi: pick again next time
            throw e
        }
    }

    private suspend fun route(c: Credentials): Pair<HttpUrl, HARoute>? = routeLock.withLock {
        lastRoute?.let { (cc, r, at) -> if (cc == c && monoMillis() - at < 15_000) return@withLock r }
        val picked = HARoute.pick(c, currentPath?.invoke(), currentSSID = currentSSID)
        lastRoute = picked?.let { Triple(c, it, monoMillis()) }
        picked
    }

    private suspend fun send(path: String, method: String, body: String?, base: HttpUrl, route: HARoute, auth: HAAuth, maxBytes: Long): ByteArray {
        // Only to the route just picked: https remote, or a local address that answered as HA.
        val token = auth.accessToken(base)
        return withContext(Dispatchers.IO) {
            val client = Http.ha.newBuilder().callTimeout(if (route == HARoute.remote) 10L else 6L, TimeUnit.SECONDS).build()
            val req = Request.Builder().url(base.path(path)).header("Authorization", "Bearer $token")
                .method(method, body?.toRequestBody("application/json".toMediaType())).build()
            try {
                client.newCall(req).execute().use { r ->
                    val src = r.body.source()
                    // Size cap: a hostile or broken server can't make a widget / notification load an unbounded body.
                    if (r.body.contentLength() > maxBytes) throw Failure.Http(413, null)
                    val bytes = okio.Buffer().also { buf ->
                        while (buf.size <= maxBytes && src.read(buf, 64 * 1024) != -1L) Unit
                    }
                    if (bytes.size > maxBytes) throw Failure.Http(413, null)
                    val data = bytes.readByteArray()
                    if (r.code !in 200..299) throw Failure.Http(r.code, runCatching { parseJson(data.decodeToString())["message"].string }.getOrNull())
                    data
                }
            } catch (e: InterruptedIOException) {
                throw HAError.Timeout()
            }
        }
    }

}
