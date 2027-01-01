package com.istvanmakary.homatic.core.doorbell

import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HAError
import com.istvanmakary.homatic.core.HAQuickClient
import com.istvanmakary.homatic.core.Http
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.core.AppLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** One ICE candidate as the signaling carries it (org.webrtc's IceCandidate stays in the app). */
data class DoorbellCandidate(val sdp: String, val mLineIndex: Int, val mid: String?)

/** One ICE server from HA's `camera/webrtc/get_client_config`. */
data class DoorbellIceServer(val urls: List<String>, val username: String? = null, val credential: String? = null) {
    companion object {
        /** `configuration.iceServers`: `urls` a string or a list. */
        fun parse(j: JSON?): List<DoorbellIceServer> = j.array.orEmpty().mapNotNull { s ->
            val urls = s["urls"].array?.mapNotNull { it.string } ?: listOfNotNull(s["urls"].string)
            if (urls.isEmpty()) null else DoorbellIceServer(urls, s["username"].string, s["credential"].string)
        }

        val fallback = listOf(DoorbellIceServer(listOf("stun:stun.cloudflare.com:3478")))
    }
}

/**
 * A small Home Assistant WebSocket of its own for a doorbell call (iOS `HASocket`): the call may ring with the app in
 * the background or not running at all (FCM), where the app's [com.istvanmakary.homatic.core.HAConnection] isn't up.
 * Auth with the saved credentials ([HAQuickClient.endpoint]), commands and subscriptions, nothing else. Subscription
 * events arrive on OkHttp's thread.
 */
class HASocket {
    private var socket: WebSocket? = null
    private val ids = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSON>>()
    private val handlers = ConcurrentHashMap<Int, (JSON) -> Unit>()
    /** Messages before `auth_ok` (the handshake reads them in order). */
    private val handshake = Channel<JSON>(Channel.UNLIMITED)
    @Volatile private var authed = false
    var base: HttpUrl? = null; private set

    suspend fun open() {
        val (base, token) = HAQuickClient.endpoint()
        this.base = base
        val client = Http.ha.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()
        socket = client.newWebSocket(Request.Builder().url(Credentials.websocketURL(base)).build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { parseJson(text) }.getOrNull() ?: return
                if (!authed) handshake.trySend(msg) else dispatch(msg)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = closed()
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = closed()
        })
        withTimeout(10_000) {
            if (handshake.receive()["type"].string != "auth_required") throw HAError.Server("websocket: no auth_required")
            socket?.send(jsonOf("type" to "auth", "access_token" to token).toString())
            val reply = handshake.receive()
            if (reply["type"].string != "auth_ok") throw HAError.AuthFailed(reply["message"].string ?: "auth")
            authed = true
        }
    }

    fun close() {
        socket?.close(1000, null)
        socket = null
        closed()
    }

    private fun closed() {
        handshake.close(HAError.NotConnected())
        pending.values.forEach { it.completeExceptionally(HAError.NotConnected()) }
        pending.clear()
        handlers.clear()
    }

    suspend fun command(msg: JsonObject): JSON = send(ids.getAndIncrement(), msg)

    /** The subscription's events go to `handler` (OkHttp's thread); returns once HA accepted it. */
    suspend fun subscribe(msg: JsonObject, handler: (JSON) -> Unit) {
        val id = ids.getAndIncrement()
        handlers[id] = handler
        send(id, msg)
    }

    /** A command whose result nobody waits for (ICE candidates). */
    fun fire(msg: JsonObject) {
        socket?.send(withID(ids.getAndIncrement(), msg))
    }

    private suspend fun send(id: Int, msg: JsonObject): JSON {
        val d = CompletableDeferred<JSON>()
        pending[id] = d
        if (socket?.send(withID(id, msg)) != true) {
            pending.remove(id)
            handlers.remove(id)
            throw HAError.NotConnected()
        }
        return d.await()
    }

    private fun withID(id: Int, msg: JsonObject) = JsonObject(msg + ("id" to kotlinx.serialization.json.JsonPrimitive(id))).toString()

    private fun dispatch(msg: JSON) {
        for (m in msg.array ?: listOf(msg)) {
            val id = m["id"].int ?: continue
            when (m["type"].string) {
                "result" -> if (m["success"].bool == true) pending.remove(id)?.complete(m["result"] ?: JsonNull) else {
                    handlers.remove(id)
                    pending.remove(id)?.completeExceptionally(HAError.Server(m["error"]["message"].string ?: "error"))
                }
                "event" -> handlers[id]?.invoke(m["event"] ?: JsonNull)
            }
        }
    }
}

/**
 * How a call's WebRTC offer reaches the camera (iOS `DoorbellSignaling`): HA's own camera WebRTC
 * (`camera/webrtc/offer`), or a go2rtc add-on stream through HA ingress (Hikvision & co: HA's generic camera has no
 * audio backchannel). Callbacks run on OkHttp's thread.
 */
interface DoorbellSignaling {
    val iceServers: List<DoorbellIceServer>
    /** The far end can take our microphone. */
    val canTalk: Boolean
    /** Connects and hands over the offer; answers and remote candidates come through the callbacks. */
    suspend fun start(offer: String, onAnswer: (String) -> Unit, onCandidate: (DoorbellCandidate) -> Unit, onError: (String) -> Unit)
    fun send(candidate: DoorbellCandidate)
    fun close()
}

/** HA's camera WebRTC. Talk only where HA says the camera can (`two_way_audio`, HA 2026.11+ Labs feature). */
class HACameraSignaling(val camera: String) : DoorbellSignaling {
    private val socket = HASocket()
    @Volatile private var sessionID: String? = null
    private val queued = mutableListOf<DoorbellCandidate>()
    override var iceServers: List<DoorbellIceServer> = emptyList(); private set
    override var canTalk = false; private set

    /** Opens the socket and reads the camera's ICE servers and capabilities (before the offer is made). */
    suspend fun prepare() {
        socket.open()
        val caps = socket.command(jsonOf("type" to "camera/capabilities", "entity_id" to camera))
        if (caps["frontend_stream_types"].array?.any { it.string == "web_rtc" } != true) throw HAError.Server("camera has no WebRTC")
        canTalk = caps["two_way_audio"].bool == true
        val cfg = socket.command(jsonOf("type" to "camera/webrtc/get_client_config", "entity_id" to camera))
        iceServers = DoorbellIceServer.parse(cfg["configuration"]["iceServers"])
    }

    override suspend fun start(offer: String, onAnswer: (String) -> Unit, onCandidate: (DoorbellCandidate) -> Unit, onError: (String) -> Unit) {
        socket.subscribe(jsonOf("type" to "camera/webrtc/offer", "entity_id" to camera, "offer" to offer)) { ev ->
            when (ev["type"].string) {
                "session" -> {
                    sessionID = ev["session_id"].string
                    val q = synchronized(queued) { queued.toList().also { queued.clear() } }
                    q.forEach(::send)
                }
                "answer" -> ev["answer"].string?.let(onAnswer)
                "candidate" -> {
                    val c = ev["candidate"]
                    c["candidate"].string?.takeIf { it.isNotEmpty() }?.let { onCandidate(DoorbellCandidate(it, c["sdpMLineIndex"].int ?: 0, c["sdpMid"].string)) }
                }
                "error" -> onError(ev["message"].string ?: ev["code"].string ?: "WebRTC error")
            }
        }
    }

    override fun send(candidate: DoorbellCandidate) {
        val session = sessionID ?: run { synchronized(queued) { queued += candidate }; return }
        val c = buildMap<String, Any?> {
            put("candidate", candidate.sdp)
            put("sdpMLineIndex", candidate.mLineIndex)
            candidate.mid?.let { put("sdpMid", it) }
        }
        val msg = jsonOf("type" to "camera/webrtc/candidate", "entity_id" to camera, "session_id" to session, "candidate" to c)
        socket.fire(msg)
    }

    override fun close() = socket.close()
}

/**
 * A go2rtc stream (iOS `Go2RTCSignaling`): the go2rtc WebSocket API (`webrtc/offer` / `answer` / `candidate`), reached
 * through Home Assistant – no port opened, also away from home (Nabu Casa). go2rtc talks to e.g. Hikvision ISAPI two-way
 * audio, so the microphone works. Two ways in, the first that exists:
 * - the WebRTC Camera integration (AlexxIT) proxy `/api/webrtc/ws?url=<stream>` with a signed path – any HA user;
 * - the go2rtc add-on's ingress (`<ingress_url>api/ws?src=<stream>` with an ingress session) – admin users only.
 */
class Go2RTCSignaling(val stream: String) : DoorbellSignaling {
    private val socket = HASocket()
    private var ws: WebSocket? = null
    override var iceServers: List<DoorbellIceServer> = emptyList(); private set
    override val canTalk = true
    private var url: HttpUrl? = null
    private var cookie: String? = null

    /** The WebRTC Camera proxy if it's installed, else the add-on (slug containing "go2rtc"), its ingress URL and a session. */
    suspend fun prepare(camera: String?) {
        socket.open()
        val base = socket.base ?: throw HAError.NotConnected()
        if (camera != null) runCatching { socket.command(jsonOf("type" to "camera/webrtc/get_client_config", "entity_id" to camera)) }.getOrNull()?.let {
            iceServers = DoorbellIceServer.parse(it["configuration"]["iceServers"])
        }
        if (iceServers.isEmpty()) iceServers = DoorbellIceServer.fallback
        webRTCCameraProxy(base)?.let {
            url = it
            AppLog.doorbell.notice("doorbell media: go2rtc through the WebRTC Camera integration")
            return
        }
        val addons = socket.command(jsonOf("type" to "supervisor/api", "endpoint" to "/addons", "method" to "get"))
        val slug = addons["addons"].array?.mapNotNull { it["slug"].string }?.firstOrNull { it.contains("go2rtc") }
            ?: throw HAError.Server(tr("The go2rtc add-on isn't installed."))
        val info = socket.command(jsonOf("type" to "supervisor/api", "endpoint" to "/addons/$slug/info", "method" to "get"))
        val ingress = info["ingress_url"].string ?: throw HAError.Server("go2rtc: no ingress")
        val session = socket.command(jsonOf("type" to "supervisor/api", "endpoint" to "/ingress/session", "method" to "post"))
        val s = session["session"].string ?: throw HAError.Server("go2rtc: no ingress session")
        cookie = "ingress_session=$s"
        url = ingressURL(base, ingress, stream)
        AppLog.doorbell.notice("doorbell media: go2rtc through the add-on's ingress")
    }

    /**
     * The integration's signed WebSocket URL, if it answers (a plain GET without the upgrade is refused by it, but isn't a
     * 404). Signed like the integration's own card does: HA signs the path, only `authSig` is taken.
     */
    private suspend fun webRTCCameraProxy(base: HttpUrl): HttpUrl? {
        val signed = runCatching {
            socket.command(jsonOf("type" to "auth/sign_path", "path" to proxyPath(stream), "expires" to 300))["path"].string
        }.getOrNull() ?: return null
        val url = proxyURL(base, stream, signed) ?: return null
        val code = withContext(Dispatchers.IO) {
            runCatching { Http.ha.newCall(Request.Builder().url(url).build()).execute().use { it.code } }.getOrNull()
        }
        return url.takeIf { code != null && code != 404 }
    }

    override suspend fun start(offer: String, onAnswer: (String) -> Unit, onCandidate: (DoorbellCandidate) -> Unit, onError: (String) -> Unit) {
        val url = url ?: throw HAError.NotConnected()
        val client = Http.ha.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()
        val request = Request.Builder().url(url).apply { cookie?.let { header("Cookie", it) } }.build()
        val t = client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val j = runCatching { parseJson(text) }.getOrNull()?.takeIf { it.obj != null } ?: return
                when (j["type"].string) {
                    "webrtc/answer" -> j["value"].string?.let(onAnswer)
                    "webrtc/candidate" -> j["value"].string?.takeIf { it.isNotEmpty() }?.let { onCandidate(DoorbellCandidate(it, 0, "0")) }
                    "error" -> onError(j["value"].string ?: "go2rtc error")
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (ws === webSocket) onError("go2rtc: ${response?.code ?: t::class.simpleName}")
            }
        })
        ws = t
        t.send(jsonOf("type" to "webrtc/offer", "value" to offer).toString())
    }

    override fun send(candidate: DoorbellCandidate) {
        ws?.send(jsonOf("type" to "webrtc/candidate", "value" to candidate.sdp).toString())
    }

    override fun close() {
        ws?.close(1000, null)
        ws = null
        socket.close()
    }

    companion object {
        /** The WebRTC Camera integration's WebSocket path for a go2rtc stream name. */
        fun proxyPath(stream: String): String = "/api/webrtc/ws?url=" + java.net.URLEncoder.encode(stream, "UTF-8").replace("+", "%20")

        /** `<base>/api/webrtc/ws?url=<stream>&authSig=…` from HA's signed path (only its `authSig` is used). */
        fun proxyURL(base: HttpUrl, stream: String, signedPath: String): HttpUrl? {
            val sig = signedPath.substringAfter('?', "").split('&').firstOrNull { it.startsWith("authSig=") } ?: return null
            return (base.toString().trimEnd('/') + proxyPath(stream) + "&" + sig).toHttpUrlOrNull()
        }

        /** `<base><ingress_url>api/ws?src=<stream>` (the ingress URL is an absolute path like `/api/hassio_ingress/<token>/`). */
        fun ingressURL(base: HttpUrl, ingress: String, stream: String): HttpUrl =
            base.newBuilder().encodedPath("/").addPathSegments(ingress.trim('/') + "/api/ws").addQueryParameter("src", stream).build()
    }
}
