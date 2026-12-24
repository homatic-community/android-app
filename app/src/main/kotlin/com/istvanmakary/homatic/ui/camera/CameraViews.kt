package com.istvanmakary.homatic.ui.camera

import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.ui.LocalStillFrames
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.entityState
import com.istvanmakary.homatic.ui.images.ImageLoader
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.max
import kotlin.math.min

/**
 * An image from the server or the web as state: the previous picture stays up while the next one loads (no flash on a
 * refresh); `file:` pictures (offline catalog) are in at once. Never disk-cached (camera URLs carry tokens).
 */
@Composable
fun rememberBitmap(url: String?, maxPx: Int, diskCache: Boolean = false): ImageBitmap? {
    val context = LocalContext.current
    val store = LocalStore.current
    val local = remember(url, maxPx) { url?.let { ImageLoader.loadLocal(it, maxPx) ?: ImageLoader.cached(it, maxPx) }?.asImageBitmap() }
    var loaded by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url, maxPx) {
        if (url != null && local == null) ImageLoader.load(context, store.connection, url, maxPx, diskCache)?.let { loaded = it.asImageBitmap() }
    }
    return local ?: loaded
}

/**
 * An entity's picture (reloaded every 10 s) with, when `live`, the camera stream on top – the still stops refreshing
 * once frames show. Fills its box: `contain` letterboxes, else it crops. Picture-entity cards and the camera more-info.
 */
@Composable
fun CameraFeed(entityID: String, contain: Boolean, live: Boolean, modifier: Modifier = Modifier) {
    val store = LocalStore.current
    val still = LocalStillFrames.current
    val e by entityState(entityID)
    val pic = e.attributes["entity_picture"].string
    val liveOn = live && entityID.startsWith("camera.") && pic != null
    var tick by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    val refreshing by rememberUpdatedState(!(liveOn && playing))
    if (!still) LaunchedEffect(Unit) {
        while (true) {
            delay(10_000)
            if (refreshing) tick++
        }
    }
    BoxWithConstraints(modifier) {
        val maxPx = with(LocalDensity.current) { max(maxWidth.roundToPx(), maxHeight.roundToPx()) }.coerceIn(64, 2048)
        val url = pic?.let { p ->
            val u = if (still || p.startsWith("file:")) p else p + (if (p.contains("?")) "&" else "?") + "t=$tick"
            store.connection.absolute(u)
        }
        val bitmap = rememberBitmap(url, maxPx)
        bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = if (contain) ContentScale.Fit else ContentScale.Crop) }
        if (liveOn) LiveCameraView(entityID, contain, Modifier.fillMaxSize()) { playing = it }
    }
}

/**
 * `camera_view: live`: the camera's shared stream ([CameraStreams]) – transparent until the first frame, the card's
 * still shows through meanwhile. Runs only while on screen (lifecycle started); a route switch restarts it (the stream
 * URLs belong to one base URL). Gallery screenshots show the mock's fixed frame, never a running stream.
 */
@Composable
fun LiveCameraView(entityID: String, contain: Boolean, modifier: Modifier = Modifier, onPlaying: (Boolean) -> Unit = {}) {
    val scale = if (contain) ContentScale.Fit else ContentScale.Crop
    if (LocalStillFrames.current) {
        val store = LocalStore.current
        val frame = remember(entityID) {
            (store.connection.mock as? MockBackend)?.liveCameraFrame(entityID)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap()
        }
        frame?.let { Image(it, null, modifier, contentScale = scale) }
        return
    }
    val store = LocalStore.current
    val streams = rememberCameraStreams()
    val owner = LocalLifecycleOwner.current
    var started by remember { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, _ -> started = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val base by store.connection.baseURL.collectAsState()
    var stream by remember { mutableStateOf<CameraStream?>(null) }
    LaunchedEffect(base, started, entityID) {
        if (!started) { stream = null; return@LaunchedEffect }
        stream = streams.acquire(entityID)
        try { awaitCancellation() } finally { streams.release(entityID) }
    }
    val s = stream
    val source by (s?.source ?: noSource).collectAsState()
    val frame by (s?.frame ?: noFrame).collectAsState()
    val hlsReady by (s?.hlsReady ?: notReady).collectAsState()
    val size by (s?.videoSize ?: noSize).collectAsState()
    val src = source
    val showing = when (src) { is CameraSource.Hls -> hlsReady; CameraSource.Mjpeg -> frame != null; null -> false }
    LaunchedEffect(showing) { onPlaying(showing) }
    when (src) {
        is CameraSource.Hls -> HlsSurface(src.player, size, contain, hlsReady, modifier)
        CameraSource.Mjpeg -> frame?.let { f ->
            val img = remember(f) { f.asImageBitmap() }
            Image(img, null, modifier, contentScale = scale)
        }
        null -> {}
    }
}

private val noSource = MutableStateFlow<CameraSource?>(null)
private val noFrame = MutableStateFlow<android.graphics.Bitmap?>(null)
private val notReady = MutableStateFlow(false)
private val noSize = MutableStateFlow(0 to 0)

/** A surface on the shared player: each view attaches its own, the newest wins; sized like the video (fit / fill). */
@Composable
private fun HlsSurface(player: android.media.MediaPlayer, size: Pair<Int, Int>, contain: Boolean, ready: Boolean, modifier: Modifier) {
    Box(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        private var surface: Surface? = null
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                            surface = Surface(st).also { runCatching { player.setSurface(it) } }
                        }
                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            runCatching { player.setSurface(null) }
                            surface?.release(); surface = null
                            return true
                        }
                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                    }
                }
            },
            modifier = Modifier.alpha(if (ready) 1f else 0f).layout { m, c ->
                val (vw, vh) = size
                val w = c.maxWidth.toFloat(); val h = c.maxHeight.toFloat()
                val k = if (vw <= 0 || vh <= 0) 1f else if (contain) min(w / vw, h / vh) else max(w / vw, h / vh)
                val pw = if (vw <= 0) w.toInt() else (vw * k).toInt(); val ph = if (vh <= 0) h.toInt() else (vh * k).toInt()
                val p = m.measure(Constraints.fixed(pw.coerceAtLeast(1), ph.coerceAtLeast(1)))
                layout(c.maxWidth, c.maxHeight) { p.place((c.maxWidth - pw) / 2, (c.maxHeight - ph) / 2) }
            },
        )
    }
}
