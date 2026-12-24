package com.istvanmakary.homatic.ui.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.cards.MjpegFrames
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.ui.LocalStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit

/** What a [CameraStream] currently plays. */
sealed interface CameraSource {
    /** HLS through the platform [MediaPlayer]; views attach their surface to it. */
    class Hls(val player: MediaPlayer) : CameraSource
    /** HA's MJPEG proxy: the newest frame is in [CameraStream.frame]. */
    data object Mjpeg : CameraSource
}

/**
 * One live stream per camera, shared by every view showing it (dashboard card, more-info, full screen): opening or
 * closing a view doesn't reconnect, and HA serves one connection instead of one per view. A stream outlives its last
 * view by [linger]. Views acquire only while their lifecycle is started, so streams stop in the background and restart
 * on return if still on screen (iOS `CameraStreams`).
 */
class CameraStreams(private val store: HAStore, private val linger: Long = 5_000) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val streams = HashMap<String, CameraStream>()
    private val users = HashMap<String, Int>()
    private val teardown = HashMap<String, Job>()

    /** The camera's stream, started (or restarted on a new base URL) if needed. Balance with [release]. */
    fun acquire(entityID: String): CameraStream {
        teardown.remove(entityID)?.cancel()
        users[entityID] = (users[entityID] ?: 0) + 1
        val s = streams.getOrPut(entityID) { CameraStream(entityID, store, scope) }
        s.start()
        return s
    }

    fun release(entityID: String) {
        val n = (users[entityID] ?: 1) - 1
        users[entityID] = n
        if (n > 0) return
        val stream = streams[entityID]
        teardown[entityID] = scope.launch {
            delay(linger)
            stream?.stop()
            teardown.remove(entityID)
            users.remove(entityID)
        }
    }

    /** The streams of one store (a server switch gets a fresh store, so fresh streams). */
    companion object {
        private val byStore = WeakHashMap<HAStore, CameraStreams>()
        fun of(store: HAStore): CameraStreams = synchronized(byStore) { byStore.getOrPut(store) { CameraStreams(store) } }
    }
}

@Composable
fun rememberCameraStreams(): CameraStreams {
    val store = LocalStore.current
    return remember(store) { CameraStreams.of(store) }
}

/**
 * One camera's stream: HLS through [MediaPlayer] when the camera can stream (`camera/capabilities`) and the platform
 * can play it, else HA's MJPEG proxy (`/api/camera_proxy_stream`), reconnecting after drops. Stream and picture URLs
 * carry access tokens: never logged, never cached.
 */
class CameraStream(val entityID: String, private val store: HAStore, private val scope: CoroutineScope) {
    private val _source = MutableStateFlow<CameraSource?>(null)
    val source: StateFlow<CameraSource?> = _source
    /** MJPEG: the newest frame. Kept across a stop (shown again on a quick return), dropped when stale. */
    private val _frame = MutableStateFlow<Bitmap?>(null)
    val frame: StateFlow<Bitmap?> = _frame
    /** HLS: the first video frame is rendered. */
    private val _hlsReady = MutableStateFlow(false)
    val hlsReady: StateFlow<Boolean> = _hlsReady
    private val _videoSize = MutableStateFlow(0 to 0)
    val videoSize: StateFlow<Pair<Int, Int>> = _videoSize

    private var job: Job? = null
    private var base: String? = null
    private var frameTime = 0L
    private val connection get() = store.connection

    /** Starts unless already running on the current base URL. */
    fun start() {
        val b = connection.baseURL.value?.toString()
        if (job != null && b == base) return
        stop()
        base = b
        if (System.currentTimeMillis() - frameTime > 30_000) _frame.value = null
        job = scope.launch { run() }
    }

    fun stop() {
        job?.cancel()
        job = null
        _source.value = null
        _hlsReady.value = false
    }

    private suspend fun run() {
        (connection.mock as? MockBackend)?.let { mock ->  // offline catalog: a still "live" frame, or none (the still stands in)
            mock.liveCameraFrame(entityID)?.let { bytes ->
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { _source.value = CameraSource.Mjpeg; show(it) }
            }
            return
        }
        if (connection.mock != null || connection.baseURL.value == null) return
        hlsURL()?.let { if (playHls(it)) return }
        if (!currentCoroutineContext().isActive) return
        _source.value = CameraSource.Mjpeg
        // Reconnects after a drop (HA restart, network switch) with a fresh token.
        while (currentCoroutineContext().isActive) {
            val u = mjpegURL() ?: return
            readMjpeg(u)
            delay(2_000)
        }
    }

    private fun show(b: Bitmap) {
        if (job == null) return // a late frame after stop
        _frame.value = b
        frameTime = System.currentTimeMillis()
    }

    /** The HLS playlist, if the camera supports it (needs the `stream` integration). */
    private suspend fun hlsURL(): String? {
        val caps = runCatching {
            connection.command(buildJsonObject { put("type", "camera/capabilities"); put("entity_id", entityID) }, 5_000)
        }.getOrNull() ?: return null
        if (caps["frontend_stream_types"].array?.any { it.string == "hls" } != true) return null
        val res = runCatching {
            connection.command(buildJsonObject { put("type", "camera/stream"); put("entity_id", entityID); put("format", "hls") }, 10_000)
        }.getOrNull() ?: return null
        return res["url"].string?.let { connection.absolute(it) }
    }

    /**
     * Plays until cancelled (then returns true); returns false when it fails or doesn't play for 15 s (slow start, a
     * dead stream, a server asking for a client certificate the platform player can't present) – MJPEG takes over.
     */
    private suspend fun playHls(url: String): Boolean {
        val player = MediaPlayer()
        var failed = false
        try {
            player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            player.setVolume(0f, 0f)
            player.setOnErrorListener { _, _, _ -> failed = true; true }
            player.setOnVideoSizeChangedListener { _, w, h -> _videoSize.value = w to h }
            player.setOnInfoListener { _, what, _ -> if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) _hlsReady.value = true; false }
            player.setOnPreparedListener { it.start() }
            player.setDataSource(url)
            player.prepareAsync()
            _hlsReady.value = false
            _source.value = CameraSource.Hls(player)
            var waiting = 0
            while (!failed && waiting < 15) {
                delay(1_000)
                waiting = if (player.isPlaying) 0 else waiting + 1
            }
            AppLog.dashboard.notice("camera ${entityID}: HLS gave up, using MJPEG")
            return false
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.dashboard.error("camera ${entityID}: HLS failed (${e::class.simpleName})")
            return false
        } finally {
            _source.value = null
            _hlsReady.value = false
            runCatching { player.release() }
        }
    }

    /** Read on every (re)connect: `entity_picture` carries the camera's access token, which HA rotates. */
    private fun mjpegURL(): String? {
        val pic = store.entity(entityID).value.attributes["entity_picture"].string ?: return null
        if (!pic.contains("/api/camera_proxy/")) return null
        return connection.absolute(pic.replace("/api/camera_proxy/", "/api/camera_proxy_stream/"))
    }

    /** Streams one `multipart/x-mixed-replace` connection until the server closes, an error or cancellation. */
    private suspend fun readMjpeg(url: String) = withContext(Dispatchers.IO) {
        val httpUrl = url.toHttpUrlOrNull() ?: return@withContext
        val client = connection.clientFor(httpUrl).newBuilder().readTimeout(15, TimeUnit.SECONDS).build()
        val call = client.newCall(Request.Builder().url(httpUrl).build())
        val handle = currentCoroutineContext().job.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { r ->
                if (!r.isSuccessful) return@use
                val input = r.body.byteStream()
                val chunk = ByteArray(32 * 1024)
                val frames = MjpegFrames()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(chunk)
                    if (n < 0) break
                    val jpeg = frames.feed(chunk, n) ?: continue
                    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.let { show(it) }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.dashboard.error("camera ${entityID}: stream from ${httpUrl.host} ended (${e::class.simpleName})")
        } finally {
            handle.dispose()
        }
    }
}
