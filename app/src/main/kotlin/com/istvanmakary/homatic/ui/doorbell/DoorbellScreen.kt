package com.istvanmakary.homatic.ui.doorbell

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.doorbell.DoorbellCall
import com.istvanmakary.homatic.core.doorbell.DoorbellCenter
import com.istvanmakary.homatic.core.doorbell.DoorbellMedia
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.doorbell.Doorbell
import com.istvanmakary.homatic.doorbell.WebRtcMedia
import com.istvanmakary.homatic.ui.LocalStillFrames
import com.istvanmakary.homatic.ui.camera.CameraFeed
import com.istvanmakary.homatic.ui.icons.MdiIcon
import io.getstream.webrtc.android.ui.VideoTextureViewRenderer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import org.webrtc.RendererCommon
import org.webrtc.VideoTrack
import java.time.Duration
import java.time.Instant

/** What the call screen's buttons do (the center in the app, nothing in the catalog). */
class DoorbellActions(
    val answer: () -> Unit = {},
    val decline: () -> Unit = {},
    val hangUp: () -> Unit = {},
    val mute: (Boolean) -> Unit = {},
    val speaker: (Boolean) -> Unit = {},
    val unlock: () -> Unit = {},
    val dismiss: () -> Unit = {},
) {
    companion object {
        fun of(center: DoorbellCenter) = DoorbellActions(center::answer, center::decline, center::hangUp, center::setMuted,
            center::setSpeaker, center::unlockDoor, center::dismiss)
    }
}

/**
 * The live call screen in the app: the call's state, the microphone permission asked here when the call needs it (the
 * platform waits for this host), back = decline / close.
 */
@Composable
fun DoorbellCallHost(call: DoorbellCall, center: DoorbellCenter) {
    val context = LocalContext.current
    val platform = remember { Doorbell.of(context).platform }
    val pending = remember { arrayOfNulls<CompletableDeferred<Boolean>>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> pending[0]?.complete(ok) }
    DisposableEffect(platform) {
        val request: suspend () -> Boolean = {
            val d = CompletableDeferred<Boolean>().also { pending[0] = it }
            launcher.launch(Manifest.permission.RECORD_AUDIO)
            d.await()
        }
        platform.microphoneRequest = request
        onDispose { if (platform.microphoneRequest === request) platform.microphoneRequest = null }
    }
    val state by call.state.collectAsState()
    BackHandler { if (state.phase == DoorbellCall.Phase.Ended) center.dismiss() else center.decline() }
    DoorbellScreen(call, state, DoorbellActions.of(center))
}

/**
 * The doorbell call over everything (iOS `DoorbellScreen`): the camera live, answer / decline while it rings, mute /
 * speaker / hang up while talking, and opening the door any time. Material 3 on a dark picture. `now`: a fixed clock
 * for the call's duration (catalog).
 */
@Composable
fun DoorbellScreen(call: DoorbellCall, state: DoorbellCall.State, actions: DoorbellActions, modifier: Modifier = Modifier, now: Instant? = null) {
    var confirmUnlock by remember { mutableStateOf(false) }
    val media = state.media
    val status by (media?.status ?: remember { kotlinx.coroutines.flow.MutableStateFlow(DoorbellMedia.Status()) }).collectAsState()
    Box(modifier.fillMaxSize().background(Color.Black)) {
        // The whole picture (a doorbell's wide frame cropped to a portrait phone loses the sides); pinch or double-tap to
        // zoom, drag to pan. Sized by the screen, never by the picture.
        ZoomablePicture(Modifier.fillMaxSize()) { Picture(call, media, status) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.75f), 0.3f to Color.Transparent, 0.65f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.85f))))
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 20.dp)) {
            Header(call, state, status, now)
            Spacer(Modifier.weight(1f))
            (state.unlock as? DoorbellCall.Unlock.Failed)?.let { f ->
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = CircleShape, modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 16.dp)) {
                    Text(f.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
            }
            Controls(call, state, status, actions) { confirmUnlock = true }
        }
    }
    if (confirmUnlock) AlertDialog(
        onDismissRequest = { confirmUnlock = false },
        title = { Text(tr("Open the door?")) },
        confirmButton = { TextButton({ confirmUnlock = false; actions.unlock() }) { Text(tr("Open door")) } },
        dismissButton = { TextButton({ confirmUnlock = false }) { Text(tr("Cancel")) } },
    )
}

@Composable
private fun Picture(call: DoorbellCall, media: DoorbellMedia?, status: DoorbellMedia.Status) {
    val video = (media as? WebRtcMedia)?.video?.collectAsState()?.value
    val camera = call.config.camera
    when {
        video != null && status.state == DoorbellMedia.State.Live -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { VideoView(video, Modifier.fillMaxSize()) }
        camera != null -> CameraFeed(camera, contain = true, live = media == null || status.state is DoorbellMedia.State.Failed, modifier = Modifier.fillMaxSize())
        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            MdiIcon("doorbell-video", Color.White.copy(alpha = 0.4f), 96.dp)
        }
    }
}

/** A WebRTC video track in a TextureView (scales with the zoom, unlike a SurfaceView), letterboxed. */
@Composable
private fun VideoView(track: VideoTrack, modifier: Modifier) {
    var attached by remember { mutableStateOf<Pair<VideoTextureViewRenderer, VideoTrack>?>(null) }
    AndroidView(
        factory = { ctx ->
            VideoTextureViewRenderer(ctx).apply {
                init(WebRtcMedia.egl.eglBaseContext, object : RendererCommon.RendererEvents {
                    override fun onFirstFrameRendered() = Unit
                    override fun onFrameResolutionChanged(videoWidth: Int, videoHeight: Int, rotation: Int) = Unit
                })
            }
        },
        update = { v ->
            if (attached?.second !== track) {
                attached?.let { (view, old) -> runCatching { old.removeSink(view) } }
                track.addSink(v)
                attached = v to track
            }
        },
        onRelease = { v -> attached?.second?.let { runCatching { it.removeSink(v) } } },
        modifier = modifier,
    )
}

@Composable
private fun Header(call: DoorbellCall, state: DoorbellCall.State, status: DoorbellMedia.Status, now: Instant?) {
    val dim = Color.White.copy(alpha = 0.8f)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(call.config.name, style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
        if (state.phase == DoorbellCall.Phase.Active && state.micConnecting) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Busy(Color.White, 16.dp)
                Text(tr("Connecting the microphone…"), style = MaterialTheme.typography.bodyLarge, color = dim)
            }
        } else {
            Text(statusText(call, state, now ?: ticking(call.started, state.phase == DoorbellCall.Phase.Active)),
                style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"), color = dim)
        }
        if (state.phase == DoorbellCall.Phase.Active && !state.micConnecting && state.media != null && !status.canTalk) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MdiIcon("microphone-off", Color.White.copy(alpha = 0.7f), 16.dp)
                Text(tr("Listening only – this camera can't take your voice"), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.7f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

/** Now, once a second while the call is up (the catalog pins the clock: no ticking there). */
@Composable
private fun ticking(from: Instant, running: Boolean): Instant {
    var t by remember { mutableStateOf(Clock.now()) }
    if (running && !LocalStillFrames.current) LaunchedEffect(from) {
        while (true) {
            t = Clock.now()
            delay(1_000 - (Duration.between(from, t).toMillis() % 1_000))
        }
    }
    return t
}

private fun statusText(call: DoorbellCall, state: DoorbellCall.State, now: Instant): String = when (state.phase) {
    DoorbellCall.Phase.Ringing -> tr("Ringing…")
    DoorbellCall.Phase.Ended -> if (state.unlock == DoorbellCall.Unlock.Done) tr("Door opened") else tr("Call ended")
    DoorbellCall.Phase.Active -> {
        val s = Duration.between(call.started, now).seconds.coerceAtLeast(0)
        "%d:%02d".format(s / 60, s % 60)
    }
}

/** The system dialer's answer / hang-up colours (fixed: the call screen is always dark over the picture). */
private val Green = Color(0xFF1E8E3E)
private val Red = Color(0xFFD93025)

@Composable
private fun Controls(call: DoorbellCall, state: DoorbellCall.State, status: DoorbellMedia.Status, actions: DoorbellActions, onUnlock: () -> Unit) {
    when (state.phase) {
        DoorbellCall.Phase.Ringing -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
            CallButton(tr("Decline"), "phone-hangup", Red, Color.White, onClick = actions.decline)
            if (call.config.unlock != null) UnlockButton(state, onUnlock)
            CallButton(tr("Answer"), "phone", Green, Color.White, onClick = actions.answer)
        }
        DoorbellCall.Phase.Active -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(28.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                val canTalk = state.media != null && status.canTalk
                CallButton(if (state.muted) tr("Unmute") else tr("Mute"), if (state.muted) "microphone-off" else "microphone",
                    if (state.muted) Color.White else Color.White.copy(alpha = 0.25f), if (state.muted) Color.Black else Color.White,
                    busy = state.micConnecting, enabled = canTalk, onClick = { actions.mute(!state.muted) })
                CallButton(tr("Speaker"), "volume-high", if (state.speaker) Color.White else Color.White.copy(alpha = 0.25f),
                    if (state.speaker) Color.Black else Color.White, onClick = { actions.speaker(!state.speaker) })
                if (call.config.unlock != null) UnlockButton(state, onUnlock) else Spacer(Modifier.width(88.dp))
            }
            CallButton(tr("Hang up"), "phone-hangup", Red, Color.White, onClick = actions.hangUp)
        }
        DoorbellCall.Phase.Ended -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            FilledTonalButton(actions.dismiss) { Text(tr("Done")) }
        }
    }
}

@Composable
private fun UnlockButton(state: DoorbellCall.State, onClick: () -> Unit) {
    val done = state.unlock == DoorbellCall.Unlock.Done
    val scheme = MaterialTheme.colorScheme
    CallButton(if (done) tr("Opened") else tr("Open door"), if (done) "lock-open-variant" else "key-variant",
        if (done) Green else scheme.tertiary, if (done) Color.White else scheme.onTertiary,
        busy = state.unlock == DoorbellCall.Unlock.Busy, enabled = state.unlock != DoorbellCall.Unlock.Busy && !done, onClick = onClick)
}

/** A round call button with its label under it (the system dialer's incoming-call layout). */
@Composable
private fun CallButton(label: String, icon: String, container: Color, content: Color, busy: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val alpha by animateFloatAsState(if (enabled || busy) 1f else 0.45f, label = "enabled")
    Column(Modifier.width(88.dp).graphicsLayer { this.alpha = alpha }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(onClick = onClick, enabled = enabled, shape = CircleShape, color = container, contentColor = content,
            modifier = Modifier.size(72.dp).semantics { contentDescription = label; role = Role.Button }) {
            Box(contentAlignment = Alignment.Center) {
                if (busy) Busy(content, 28.dp) else MdiIcon(icon, content, 32.dp)
            }
        }
        Text(label, style = MaterialTheme.typography.labelLarge, color = Color.White, maxLines = 1)
    }
}

@Composable
private fun Busy(color: Color, size: Dp) {
    if (LocalStillFrames.current) CircularProgressIndicator(progress = { 0.75f }, Modifier.size(size), color = color, strokeWidth = 2.5.dp, trackColor = Color.Transparent)
    else CircularProgressIndicator(Modifier.size(size), color = color, strokeWidth = 2.5.dp)
}

/** Pinch to zoom (1–5×), drag to pan while zoomed, double-tap between the whole picture and 2.5×. */
@Composable
private fun ZoomablePicture(modifier: Modifier, content: @Composable () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(modifier.clipToBounds()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        /** Keeps the zoomed picture over the screen (no black gap at the edges). */
        fun clamp(o: Offset, s: Float): Offset {
            val mx = w * (s - 1) / 2
            val my = h * (s - 1) / 2
            return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
        }
        Box(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 5f)
                        offset = clamp(offset + pan, scale)
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = {
                        scale = if (scale > 1f) 1f else 2.5f
                        offset = Offset.Zero
                    })
                }
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
        ) { content() }
    }
}

