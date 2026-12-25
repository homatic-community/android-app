package com.istvanmakary.homatic.core.music

import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.HAError
import com.istvanmakary.homatic.core.Http
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.displayString
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.isNull
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * Music Assistant's own WebSocket API, reached through HA ingress with the HA token (no extra secret):
 * `supervisor/ingress/info` → add-on ingress URL, `supervisor/ingress/session` → a fresh session, then `<ingress>/ws` with that
 * cookie, over [Http.ha] (client certificate, same-origin). MA trusts ingress and logs the HA user in. Works for non-admin
 * users too while the MA panel isn't admin-only; when it fails the app sticks to HA services.
 *
 * No standing reconnect loop: a dropped socket fails what was pending, and the next command connects again.
 */
class MAClient(private val connection: HAConnection) {
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var socket: WebSocket? = null
    private var connecting: Deferred<Unit>? = null
    private var nextID = 1
    private val pending = HashMap<String, CompletableDeferred<JSON>>()
    private val partials = HashMap<String, MutableList<JSON>>()
    private var ready: CompletableDeferred<Unit>? = null

    /** The add-on slug (from the HA panel), e.g. `d5369777_music_assistant`. */
    @Volatile var addonSlug: String? = null

    /** Reachable at all: only through an add-on's ingress (MA running outside HA has none). */
    val available: Boolean get() = connection.mock is MockBackend || addonSlug != null

    /** Drops the socket (HA reconnected / route changed); the next command connects again. */
    fun reset() {
        val (s, c) = synchronized(lock) { socket.also { socket = null } to connecting.also { connecting = null } }
        s?.close(1001, null)
        c?.cancel()
        fail(HAError.NotConnected())
    }

    suspend fun command(command: String, args: Map<String, JSON> = emptyMap()): JSON {
        (connection.mock as? MockBackend)?.let { return it.maCommand(command, args) }
        ensureConnected()
        val (id, ws, reply) = synchronized(lock) {
            val ws = socket ?: throw HAError.NotConnected()
            val id = (nextID++).toString()
            val reply = CompletableDeferred<JSON>()
            pending[id] = reply
            Triple(id, ws, reply)
        }
        val text = JsonObject(mapOf("message_id" to JsonPrimitive(id), "command" to JsonPrimitive(command), "args" to JsonObject(args))).toString()
        if (!ws.send(text)) {
            synchronized(lock) { pending.remove(id) }
            throw HAError.NotConnected()
        }
        try { return reply.await() } finally { synchronized(lock) { pending.remove(id) } }
    }

    private suspend fun ensureConnected() {
        val job = synchronized(lock) {
            if (socket != null && connecting == null) return
            connecting ?: scope.async { connect() }.also { connecting = it }
        }
        try {
            job.await()
        } catch (e: Throwable) {
            val s = synchronized(lock) { socket.also { socket = null } }
            s?.cancel()
            fail(e)
            throw e
        } finally {
            synchronized(lock) { if (connecting === job) connecting = null }
        }
    }

    private suspend fun connect() {
        val slug = addonSlug
        val base = connection.baseURL.value
        if (slug == null || base == null) throw HAError.Server(tr("Music Assistant is unavailable"))
        val info = connection.command(jsonOf("type" to "supervisor/ingress/info", "slug" to slug))
        val session = connection.command(jsonOf("type" to "supervisor/ingress/session", "slug" to slug))
        val ingress = info["ingress_url"].string
        val cookie = session["session"].string
        if (ingress == null || cookie == null) throw HAError.Server(tr("No MA ingress"))
        val url = base.newBuilder().encodedPath((if (ingress.endsWith("/")) ingress else "$ingress/") + "ws").query(null).build()
        val client = Http.ha.newBuilder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(30, TimeUnit.SECONDS).build()
        val greeting = CompletableDeferred<Unit>()
        val ws: WebSocket
        synchronized(lock) {
            nextID = 1
            ready = greeting
            ws = client.newWebSocket(Request.Builder().url(url).header("Cookie", "ingress_session=$cookie").build(), Listener())
            socket = ws
        }
        // The server greets with its info (server_version) once the socket is up.
        try {
            withTimeout(10_000) { greeting.await() }
        } catch (e: TimeoutCancellationException) {
            throw HAError.Timeout()
        }
    }

    private inner class Listener : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            if (synchronized(lock) { socket !== webSocket }) return
            handle(runCatching { parseJson(text) }.getOrNull() ?: return)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = closed(webSocket, t)
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = closed(webSocket, HAError.NotConnected())

        private fun closed(webSocket: WebSocket, error: Throwable) {
            val mine = synchronized(lock) { (socket === webSocket).also { if (it) socket = null } }
            if (mine) fail(error)
        }
    }

    private fun handle(m: JSON) {
        if (m["server_version"] != null) { synchronized(lock) { ready.also { ready = null } }?.complete(Unit); return }
        val id = m["message_id"].string ?: return
        val done: Pair<CompletableDeferred<JSON>, Result<JSON>>? = synchronized(lock) {
            // Big lists arrive in chunks (`partial`), the last message completes them.
            if (m["partial"].bool == true) {
                partials.getOrPut(id) { mutableListOf() } += m["result"].array.orEmpty()
                return
            }
            val c = pending.remove(id) ?: return
            val code = m["error_code"]
            if (code != null && !code.isNull) {
                partials.remove(id)
                c to Result.failure(HAError.Server(m["details"].string ?: "MA hiba ${code.displayString}"))
            } else {
                val parts = partials.remove(id)
                c to Result.success(if (parts != null) JsonArray(parts + m["result"].array.orEmpty()) else m["result"] ?: kotlinx.serialization.json.JsonNull)
            }
        }
        done?.let { (c, r) -> r.fold({ c.complete(it) }, { c.completeExceptionally(it) }) }
    }

    private fun fail(error: Throwable) {
        val (waiting, greeting) = synchronized(lock) {
            val w = pending.values.toList()
            pending.clear(); partials.clear()
            w to ready.also { ready = null }
        }
        waiting.forEach { it.completeExceptionally(error) }
        greeting?.completeExceptionally(error)
    }
}
