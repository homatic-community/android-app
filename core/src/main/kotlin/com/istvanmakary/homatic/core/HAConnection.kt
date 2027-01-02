package com.istvanmakary.homatic.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.time.Instant
import java.util.concurrent.TimeUnit

/** Offline backend (gallery stories, fixtures): no socket, every command / subscription is answered locally. */
interface OfflineBackend {
    suspend fun command(msg: JsonObject): JSON
    fun subscribe(msg: JsonObject, handler: (JSON) -> Unit): Int
    fun unsubscribe(id: Int)
    fun dropSubscriptions()
    /** Placeholder for server-relative pictures (`/local/…`, camera proxy), which can't load offline. */
    fun placeholder(path: String): String
}

/**
 * Home Assistant WebSocket API client: commands, subscriptions, automatic reconnect, and local ↔ remote (Nabu Casa)
 * switching when the network changes. All state lives on one confined dispatcher (the iOS `@MainActor`), so no locks;
 * UI reads the [StateFlow]s.
 */
class HAConnection(
    credentials: Credentials,
    private val store: CredentialStore? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
) {
    sealed class Status {
        data object Disconnected : Status()
        data object Connecting : Status()
        data object Connected : Status()
        data class Failed(val message: String) : Status()
    }

    /** Connected, but not usable / settled yet: checking a socket that may have died in the background, or still syncing. */
    enum class Busy { verifying, syncing }

    data class LogEntry(val id: Int, val date: Instant, val text: String)

    private val confined = dispatcher
    val scope = CoroutineScope(SupervisorJob() + confined)

    private val _status = MutableStateFlow<Status>(Status.Disconnected)
    val status: StateFlow<Status> = _status.asStateFlow()
    private val _credentials = MutableStateFlow(credentials)
    val credentialsFlow: StateFlow<Credentials> = _credentials.asStateFlow()
    val credentials: Credentials get() = _credentials.value
    private val _route = MutableStateFlow<HARoute?>(null)
    /** Route of the current (or last) connection. */
    val route: StateFlow<HARoute?> = _route.asStateFlow()
    private val _baseURL = MutableStateFlow(credentials.localURL ?: credentials.remoteURL)
    val baseURL: StateFlow<HttpUrl?> = _baseURL.asStateFlow()
    /** From `auth_ok` (e.g. "2026.12.1"), for the feedback form's metadata. */
    @Volatile var haVersion: String? = null; private set
    private val _needsLogin = MutableStateFlow(false)
    /** The refresh token was revoked: stopped until the user signs in again. */
    val needsLogin: StateFlow<Boolean> = _needsLogin.asStateFlow()
    private val _busy = MutableStateFlow<Busy?>(null)
    val busy: StateFlow<Busy?> = _busy.asStateFlow()
    private val _log = MutableStateFlow<List<LogEntry>>(emptyList())
    /** The last events of the connection (route picks, token, auth, drops, timeouts) for Server settings: hosts only. */
    val log: StateFlow<List<LogEntry>> = _log.asStateFlow()

    /** Called after every (re)connect so the store can resubscribe. */
    var onConnected: (suspend () -> Unit)? = null
    /** Offline backend (debug: gallery, fixtures). */
    var mock: OfflineBackend? = null
    /** The Wi-Fi name, where it can be read (needs location permission on Android). */
    var currentSSID: (suspend () -> String?)? = null
    /** "active" / "background", for drop telemetry. */
    var appPhase: () -> String = { "active" }

    private var socket: WebSocket? = null
    private var nextID = 1
    private val pending = HashMap<Int, CompletableDeferred<JSON>>()
    private val subscriptions = HashMap<Int, (JSON) -> Unit>()
    private var authWait: CompletableDeferred<Unit>? = null
    private var reconnectDelay = 1L
    private var reconnectJob: Job? = null
    private var stopped = true
    /** Local failed recently (HA restarting, or right Wi-Fi name but no server) → remote for a while. */
    private var localFailedAt: Long? = null
    private var lastPong = 0L
    /** Any message: a socket still delivering is alive, even if the pong is queued behind a big answer. */
    private var lastReceived = 0L
    private var logID = 0
    private var path: NetworkPath? = null
    private var pathSignature: String? = null
    private var auth = HAAuth(credentials.auth)
    private var pendingToken: Deferred<String>? = null
    /** While connected: refreshes the access token before it expires, so a route switch never waits for it. */
    private var tokenKeeper: Job? = null

    fun start() = scope.launch {
        if (mock != null) { startMock(); return@launch }
        if (_needsLogin.value) return@launch
        if (!(stopped || (socket == null && reconnectJob == null && _status.value != Status.Connecting))) return@launch
        stopped = false
        reconnectNow()
    }

    fun stop() = scope.launch { stopNow() }

    private fun stopNow() {
        stopped = true
        reconnectJob?.cancel(); reconnectJob = null
        socket?.close(1001, null); socket = null
        failAll(HAError.NotConnected())
        _status.value = Status.Disconnected
        _busy.value = null
        tokenKeeper?.cancel(); tokenKeeper = null
    }

    /** Drops the socket and connects again (pull-to-refresh). */
    fun restart() = scope.launch {
        mock?.let { it.dropSubscriptions(); startMock(); return@launch } // a new socket has no subscriptions, like real HA
        if (_needsLogin.value) return@launch
        stopped = false
        localFailedAt = null
        reconnectNow()
    }

    /** New addresses / home networks: saved, then reconnect over the right route. */
    fun update(c: Credentials) = scope.launch {
        if (mock != null) return@launch // never touch the real saved credentials from an offline session
        store?.save(c)
        if (c.auth != credentials.auth) auth = HAAuth(c.auth)
        _credentials.value = c
        if (_needsLogin.value) return@launch // iOS restart() guard: nothing to reconnect until the user signs in again
        stopped = false
        localFailedAt = null
        reconnectNow()
    }

    /** From the app's `ConnectivityManager.NetworkCallback`. */
    fun pathChanged(p: NetworkPath) = scope.launch {
        path = p
        val first = pathSignature == null
        if (p.signature == pathSignature) return@launch
        pathSignature = p.signature
        if (first || stopped || !p.satisfied) return@launch
        note("network: ${if (p.wifi) "Wi-Fi" else if (p.cellular) "cellular" else "other"}")
        localFailedAt = null
        reevaluateRoute()
        // A fresh Wi-Fi can need a moment before the local server is reachable.
        delay(2_000)
        reevaluateRoute()
    }

    /** App came to the foreground: the socket may have died in the background, or we may have left / arrived home. */
    fun appBecameActive() = scope.launch {
        if (mock != null || _needsLogin.value) return@launch
        if (stopped) { stopped = false; reconnectNow(); return@launch }
        val t = socket
        if (_status.value != Status.Connected || t == null) {
            note("foreground: ${if (_status.value == Status.Connecting) "connecting" else "not connected"}")
            if (t == null || _status.value != Status.Connecting) reconnectNow()
            return@launch
        }
        // Until the pong: shown as connecting, and user actions wait instead of going into a dead socket.
        _busy.value = Busy.verifying
        val sent = monoMillis()
        sendRaw(withID(jsonOf("type" to "ping")).second)
        val wanted = pickRoute()?.second
        if (socket !== t) return@launch
        if (wanted != _route.value) { note("foreground: route ${wanted ?: "none"} wanted"); reconnectNow(); return@launch }
        val window = if (_route.value == HARoute.remote) 4_000 else 2_000
        while (lastPong < sent && monoMillis() - sent < window) delay(100)
        if (socket !== t || _status.value != Status.Connected) return@launch
        if (_busy.value == Busy.verifying) _busy.value = null
        if (lastPong < sent) { note("foreground: no pong in ${window / 1000} s, reconnecting"); reconnectNow() }
        else note("foreground: socket alive (pong ${monoMillis() - sent} ms)")
    }

    /** Sign out: revokes the refresh token where it is safe to send it (the connected server, else the https remote). */
    suspend fun signOut() {
        val (base, a) = withContext(confined) {
            val b = if (_status.value == Status.Connected) _baseURL.value else credentials.remoteURL
            stopNow()
            b to auth
        }
        if (base != null) a.revoke(base)
    }

    private fun startMock() {
        stopped = false
        _route.value = HARoute.local
        _baseURL.value = HttpUrl.Builder().scheme("http").host("mock.local").build()
        _status.value = Status.Connected
        scope.launch { onConnected?.invoke() }
    }

    // Route selection

    private suspend fun pickRoute(): Pair<HttpUrl, HARoute>? =
        HARoute.pick(credentials, path, localFailedAt?.let { monoMillis() - it }, currentSSID)

    private suspend fun reevaluateRoute() {
        if (stopped) return
        val wanted = pickRoute()?.second
        if (_status.value != Status.Connected || wanted != _route.value) reconnectNow()
    }

    // Socket

    private fun reconnectNow() {
        reconnectJob?.cancel(); reconnectJob = null
        reconnectDelay = 1
        scope.launch { connect() }
    }

    private suspend fun connect() {
        if (stopped) return
        socket?.close(1001, null); socket = null
        failAll(HAError.NotConnected())
        _status.value = Status.Connecting
        _busy.value = null
        val picking = monoMillis()
        val picked = pickRoute()
        if (picked == null) {
            note("no route")
            _status.value = Status.Failed(HAError.NotHome().message ?: "")
            return
        }
        val (url, r) = picked
        if (stopped || socket != null) return
        _route.value = r
        _baseURL.value = url
        note("connecting $r ${url.host} (route picked in ${monoMillis() - picking} ms)")
        val started = monoMillis()
        // Only to the route just picked: https remote, or a local address that answered as HA.
        val a = auth
        pendingToken = scope.async(Dispatchers.IO) {
            try {
                a.accessToken(url).also { note("token ready in ${monoMillis() - started} ms") }
            } catch (e: Throwable) {
                if (e !is CancellationException) note("token failed after ${monoMillis() - started} ms: ${Telemetry.describe(e, url.host)}")
                throw e
            }
        }
        val timeoutMs = if (r == HARoute.local) 4_000L else 12_000L
        val client = Http.ha.newBuilder().connectTimeout(timeoutMs, TimeUnit.MILLISECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build()
        val wait = CompletableDeferred<Unit>()
        authWait = wait
        nextID = 1
        lateinit var t: WebSocket
        t = client.newWebSocket(Request.Builder().url(Credentials.websocketURL(url)).build(), Listener { block -> scope.launch { if (socket === t) block() } })
        socket = t
        val timeout = scope.launch {
            delay(timeoutMs)
            if (socket === t && _status.value != Status.Connected) handleDisconnect(HAError.Timeout())
        }
        try {
            wait.await()
            timeout.cancel()
            if (socket !== t) return
            _status.value = Status.Connected
            _busy.value = Busy.syncing
            reconnectDelay = 1
            val took = monoMillis() - started
            note("connected via $r in $took ms")
            Telemetry.once("Connection.connected", "connected.$r", mapOf("route" to r.name), took.toDouble())
            keepTokenFresh()
            onConnected?.invoke()
            if (socket === t && _busy.value == Busy.syncing) {
                _busy.value = null
                note("synced in ${monoMillis() - started} ms")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            timeout.cancel()
            if (socket !== t) return
            if (e is HAAuth.Failure.Revoked) { signedOutByServer(); return }
            handleDisconnect(e)
        }
    }

    /** The refresh token is gone (revoked in HA): nothing to retry until the user signs in again. */
    private fun signedOutByServer() {
        stopped = true
        _needsLogin.value = true
        _busy.value = null
        note("refresh token revoked: sign-in needed")
        Telemetry.signal("Connection.signedOutByServer")
        socket?.close(1001, null); socket = null
        failAll(HAError.NotConnected())
        tokenKeeper?.cancel(); tokenKeeper = null
        _status.value = Status.Failed(HAAuth.Failure.Revoked().message ?: "")
    }

    /** 5 min before the access token expires (~25 min after each refresh) fetch the next one, while in the foreground. */
    private fun keepTokenFresh() {
        if (credentials.auth !is Credentials.Auth.OAuth || tokenKeeper != null) return
        tokenKeeper = scope.launch {
            while (true) {
                val wait = maxOf(30_000L, (auth.validForMs ?: 0L) - 300_000L)
                delay(wait)
                if (stopped) return@launch
                val base = _baseURL.value
                if (_status.value != Status.Connected || base == null) continue
                try { auth.accessToken(base, minValidityMs = 360_000) }
                catch (e: HAAuth.Failure.Revoked) { signedOutByServer(); return@launch }
                catch (e: CancellationException) { throw e }
                catch (_: Throwable) {}
            }
        }
    }

    /** OkHttp callbacks hop onto the confined dispatcher, and only count while their socket is the current one. */
    private inner class Listener(private val post: (suspend () -> Unit) -> Unit) : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            val json = runCatching { parseJson(text) }.getOrNull()
            post {
                lastReceived = monoMillis()
                when (json) {
                    is JsonArray -> json.forEach { handle(it) }
                    null -> {}
                    else -> handle(json)
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket, bytes.utf8())
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = post { handleDisconnect(t) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = post { handleDisconnect(HAError.NotConnected()) }
    }

    private fun handle(msg: JSON) {
        when (msg["type"].string) {
            "auth_required" -> {
                val tokenTask = pendingToken ?: return
                val t = socket ?: return
                scope.launch {
                    try {
                        val token = tokenTask.await()
                        if (socket === t) sendRaw(jsonOf("type" to "auth", "access_token" to token))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        if (socket === t) { authWait?.completeExceptionally(e); authWait = null }
                    }
                }
            }
            "auth_ok" -> {
                haVersion = msg["ha_version"].string
                authWait?.complete(Unit); authWait = null
            }
            "auth_invalid" -> {
                val m = msg["message"].string ?: "invalid token"
                // Another HA on a "local" address (someone else's network): not our server, go remote.
                if (_route.value == HARoute.local && credentials.remoteURL != null) {
                    authWait?.completeExceptionally(HAError.AuthFailed(m)); authWait = null
                    return
                }
                // OAuth: retry with a fresh access token; a revoked refresh token then ends in `needsLogin`.
                if (credentials.auth is Credentials.Auth.OAuth) {
                    auth.forgetAccessToken()
                    authWait?.completeExceptionally(HAError.AuthFailed(m)); authWait = null
                    return
                }
                stopped = true
                authWait?.completeExceptionally(HAError.AuthFailed(m)); authWait = null
                _status.value = Status.Failed(tr("Authentication failed: %@", m))
            }
            "result" -> {
                val id = msg["id"].int ?: return
                val c = pending.remove(id) ?: return
                if (msg["success"].bool == true) c.complete(msg["result"] ?: JsonNull)
                else {
                    val code = msg["error"]["code"].string ?: "?"
                    val m = msg["error"]["message"].string ?: ""
                    AppLog.connection.error("command #$id failed ($code): $m")
                    c.completeExceptionally(if (code == "config_not_found") HAError.ConfigNotFound()
                        else if (code == "unknown_command") HAError.UnknownCommand(m.ifEmpty { code })
                        else HAError.Server(m.ifEmpty { tr("Unknown error") }))
                }
            }
            "event" -> {
                val id = msg["id"].int ?: return
                subscriptions[id]?.invoke(msg["event"] ?: JsonNull)
            }
            "pong" -> {
                lastPong = monoMillis()
                msg["id"].int?.let { pending.remove(it)?.complete(JsonNull) }
            }
        }
    }

    private fun failAll(error: Throwable) {
        pending.values.forEach { it.completeExceptionally(error) }
        pending.clear()
        subscriptions.clear()
        authWait?.completeExceptionally(error); authWait = null
    }

    private fun handleDisconnect(error: Throwable) {
        val wasRoute = _route.value
        socket?.cancel(); socket = null
        failAll(error)
        _busy.value = null
        if (stopped) return
        note("dropped (${wasRoute ?: "?"}): ${Telemetry.describe(error, _baseURL.value?.host)}")
        val phase = appPhase()
        val kind = Telemetry.kind(error)
        Telemetry.once("Connection.dropped", "dropped.$kind.$phase", mapOf("route" to (wasRoute?.name ?: "-"), "kind" to kind, "phase" to phase))
        _status.value = Status.Failed(ClientCertificate.explain(error) ?: error.message ?: kind)
        // Local didn't work: go remote immediately instead of backing off.
        if (wasRoute == HARoute.local && credentials.remoteURL != null) {
            localFailedAt = monoMillis()
            reconnectNow()
            return
        }
        val d = reconnectDelay
        reconnectDelay = minOf(reconnectDelay * 2, 30)
        note("retry in $d s")
        reconnectJob = scope.launch {
            delay(d * 1000)
            reconnectJob = null
            connect()
        }
    }

    /** Adds a line to [log] (newest last, the last 60). */
    private fun note(text: String) {
        logID += 1
        _log.value = (_log.value + LogEntry(logID, Instant.now(), text)).takeLast(60)
        AppLog.connection.notice(text)
    }

    private fun sendRaw(msg: JSON) { socket?.send(msg.toString()) }

    private fun withID(msg: JsonObject): Pair<Int, JsonObject> {
        val id = nextID++
        return id to JsonObject(msg + ("id" to JsonPrimitive(id)))
    }

    /** Absolute URL for a server-relative path (images), over the current route. */
    fun absolute(path: String): String? {
        if (path.startsWith("http") || path.startsWith("file:")) return path
        mock?.let { if (path.startsWith("/")) return it.placeholder(path) }
        val base = _baseURL.value ?: return null
        return base.resolve(path)?.toString()
    }

    /** The client for a picture / file URL: the HA server's (client certificate) for its own host, the plain one elsewhere. */
    fun clientFor(url: HttpUrl) = if (url.host == _baseURL.value?.host) Http.ha else Http.plain

    /**
     * Access token for the HA frontend in the settings web view (external auth): only the short-lived access token for
     * the current route, the refresh token never leaves the app. `force`: the page's token was rejected.
     */
    suspend fun frontendAccessToken(force: Boolean): Pair<String, Int> {
        val (base, a) = withContext(confined) { (_baseURL.value ?: throw HAError.NotConnected()) to auth }
        if (force) a.forgetAccessToken()
        val token = a.accessToken(base)
        return token to ((a.validForMs ?: 1_800_000L) / 1000).toInt()
    }

    /**
     * Sends a command and returns its `result`. With `timeoutMs`: gives up after that long ([HAError.Timeout]) and checks
     * the socket. While data is still arriving (a resync on a slow link) it waits longer, up to 15 s.
     */
    suspend fun command(msg: JsonObject, timeoutMs: Long? = null): JSON {
        mock?.let { return it.command(msg) }
        return withContext(confined) {
            val t = socket
            if (_status.value != Status.Connected || t == null) throw HAError.NotConnected()
            val (id, full) = withID(msg)
            val c = CompletableDeferred<JSON>()
            pending[id] = c
            sendRaw(full)
            val timer = timeoutMs?.let { ms ->
                scope.launch {
                    val sent = monoMillis()
                    delay(ms)
                    while (socket === t && pending[id] != null && monoMillis() - lastReceived < 2_000 && monoMillis() - sent < 15_000) delay(500)
                    // Ids restart on every connect: only this socket's pending entry.
                    if (socket !== t) return@launch
                    val p = pending.remove(id) ?: return@launch
                    note("${msg["type"].string ?: "command"} timed out after ${monoMillis() - sent} ms")
                    p.completeExceptionally(HAError.Timeout())
                    checkAlive(t)
                }
            }
            try { c.await() } finally { timer?.cancel() }
        }
    }

    /** A command went unanswered: ping, and reconnect unless anything comes back within 2 s (local) / 4 s (remote). */
    private fun checkAlive(t: WebSocket) {
        val sent = monoMillis()
        val window = if (_route.value == HARoute.remote) 4_000 else 2_000
        sendRaw(withID(jsonOf("type" to "ping")).second)
        scope.launch {
            while (socket === t && lastReceived < sent && monoMillis() - sent < window) delay(100)
            if (socket !== t || lastReceived >= sent) return@launch
            note("silent for ${window / 1000} s after a timeout, reconnecting")
            reconnectNow()
        }
    }

    /** Subscribes; returns the subscription id (needed to unsubscribe). The handler runs on the confined dispatcher. */
    suspend fun subscribe(msg: JsonObject, handler: (JSON) -> Unit): Int {
        mock?.let { return it.subscribe(msg, handler) }
        return withContext(confined) {
            if (_status.value != Status.Connected) throw HAError.NotConnected()
            val (id, full) = withID(msg)
            subscriptions[id] = handler
            val c = CompletableDeferred<JSON>()
            pending[id] = c
            sendRaw(full)
            try { c.await() } catch (e: Throwable) { subscriptions.remove(id); throw e }
            id
        }
    }

    fun unsubscribe(id: Int) {
        mock?.let { it.unsubscribe(id); return }
        scope.launch {
            if (subscriptions.remove(id) == null || _status.value != Status.Connected) return@launch
            runCatching { command(jsonOf("type" to "unsubscribe_events", "subscription" to id)) }
        }
    }

    private fun serviceMessage(domain: String, service: String, entityID: String?, data: Map<String, JSON>, returnResponse: Boolean = false) =
        JsonObject(buildMap {
            put("type", JsonPrimitive("call_service"))
            put("domain", JsonPrimitive(domain))
            put("service", JsonPrimitive(service))
            put("service_data", JsonObject(data))
            if (entityID != null) put("target", jsonOf("entity_id" to entityID))
            if (returnResponse) put("return_response", JsonPrimitive(true))
        })

    /** Fire-and-forget (sliders, music): failures only go to the log. */
    suspend fun callService(domain: String, service: String, entityID: String? = null, data: Map<String, JSON> = emptyMap()) {
        try { command(serviceMessage(domain, service, entityID, data)) }
        catch (e: CancellationException) { throw e }
        catch (e: Throwable) { AppLog.actions.error("$domain.$service on ${entityID ?: "-"} failed: ${Telemetry.describe(e)}") }
    }

    /**
     * A user action's service call: waits up to 5 s (local) / 10 s (remote) for a connection, then sends it **once**.
     * Throws NotConnected, Timeout (6 s local / 10 s remote) or the server's error; never resends, since after a timeout
     * it may already have run (a toggle would flip back, a script run twice).
     */
    suspend fun performService(domain: String, service: String, entityID: String? = null, data: Map<String, JSON> = emptyMap()) {
        val msg = serviceMessage(domain, service, entityID, data)
        if (mock != null) { command(msg); return }
        if (!waitUntilConnected()) {
            note("$domain.$service: no connection in time")
            throw HAError.NotConnected()
        }
        command(msg, timeoutMs = if (_route.value == HARoute.remote) 10_000 else 6_000)
    }

    /**
     * Waits up to 5 s (local) / 10 s (remote) for a usable socket – a reconnect, local ↔ remote switch, or checking the
     * socket after the app was in the background; skips a running reconnect backoff. False when there is none by then.
     */
    suspend fun waitUntilConnected(): Boolean {
        if (mock != null) return true
        return withContext(confined) {
            if (_status.value == Status.Connected && _busy.value != Busy.verifying) return@withContext true
            if (stopped) return@withContext false
            if (_status.value != Status.Connected && _status.value != Status.Connecting) reconnectNow()
            val deadline = monoMillis() + if (_route.value == HARoute.local) 5_000 else 10_000
            while ((_status.value != Status.Connected || _busy.value == Busy.verifying) && monoMillis() < deadline) delay(100)
            _status.value == Status.Connected
        }
    }

    /** Service call with `return_response`: returns the service's `response`. */
    suspend fun callServiceResponse(domain: String, service: String, entityID: String? = null, data: Map<String, JSON> = emptyMap()): JSON =
        command(serviceMessage(domain, service, entityID, data, returnResponse = true))["response"] ?: JsonNull

    /** `media_player/browse_media`; without an id it returns the player's root. */
    suspend fun browseMedia(entityID: String, id: String? = null, type: String? = null): JSON =
        command(JsonObject(buildMap {
            put("type", JsonPrimitive("media_player/browse_media"))
            put("entity_id", JsonPrimitive(entityID))
            id?.let { put("media_content_id", JsonPrimitive(it)) }
            type?.let { put("media_content_type", JsonPrimitive(it)) }
        }))
}
