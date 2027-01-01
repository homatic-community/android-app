package com.istvanmakary.homatic.doorbell

import android.content.Context
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.HAError
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.core.doorbell.DoorbellCandidate
import com.istvanmakary.homatic.core.doorbell.DoorbellConfig
import com.istvanmakary.homatic.core.doorbell.DoorbellMedia
import com.istvanmakary.homatic.core.doorbell.DoorbellSignaling
import com.istvanmakary.homatic.core.doorbell.Go2RTCSignaling
import com.istvanmakary.homatic.core.doorbell.HACameraSignaling
import com.istvanmakary.homatic.core.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private val log = AppLog.doorbell

/**
 * One call's picture and sound over org.webrtc (iOS `DoorbellMedia`): a peer connection receiving the camera's video
 * and audio, and – once answered (`talk`) – sending the microphone. Ringing connects without it: an intercom still
 * ringing (e.g. Hikvision ISAPI) keeps its audio channel busy, so the talking connection is made only after the
 * answer stopped the ring. The door's sound stays off until the call is answered ([setAudible]).
 */
class WebRtcMedia(private val context: Context) : DoorbellMedia {
    private val _status = MutableStateFlow(DoorbellMedia.Status())
    override val status: StateFlow<DoorbellMedia.Status> = _status.asStateFlow()
    private val _video = MutableStateFlow<VideoTrack?>(null)
    /** The camera's picture, once it arrives (the call screen renders it). */
    val video: StateFlow<VideoTrack?> = _video.asStateFlow()

    @Volatile private var pc: PeerConnection? = null
    @Volatile private var signaling: DoorbellSignaling? = null
    @Volatile private var mic: AudioTrack? = null
    @Volatile private var remoteAudio: AudioTrack? = null
    @Volatile private var audible = false
    @Volatile private var stopped = false

    override suspend fun start(config: DoorbellConfig, talk: Boolean) {
        try {
            val stream = config.go2rtcStream
            val camera = config.camera
            val sig: DoorbellSignaling = when {
                stream != null -> Go2RTCSignaling(stream).also { it.prepare(camera) }
                camera != null -> HACameraSignaling(camera).also { it.prepare() }
                else -> throw HAError.Server(tr("No camera set for the doorbell."))
            }
            signaling = sig
            if (stopped) { sig.close(); return }
            _status.update { it.copy(canTalk = sig.canTalk) }
            log.notice("doorbell media: ${if (stream != null) "go2rtc" else "HA camera"}, can talk ${sig.canTalk}, talk $talk")
            connect(sig, talk && sig.canTalk)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            log.error("doorbell media: ${Telemetry.describe(e)}")
            _status.update { it.copy(state = DoorbellMedia.State.Failed(e.message ?: tr("Couldn't connect to the camera."))) }
            stop()
        }
    }

    private suspend fun connect(sig: DoorbellSignaling, talk: Boolean) {
        val factory = factory(context)
        val cfg = PeerConnection.RTCConfiguration(sig.iceServers.map { s ->
            PeerConnection.IceServer.builder(s.urls).setUsername(s.username.orEmpty()).setPassword(s.credential.orEmpty()).createIceServer()
        }).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        val pc = factory.createPeerConnection(cfg, Observer()) ?: throw HAError.Server("WebRTC")
        this.pc = pc
        pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY))
        if (talk) {
            val track = factory.createAudioTrack("mic", factory.createAudioSource(MediaConstraints()))
            track.setEnabled(false)
            mic = track
            pc.addTransceiver(track, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV, listOf("doorbell")))
        } else {
            pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY))
        }
        val offer = pc.await<SessionDescription> { o -> createOffer(o, MediaConstraints()) }
        pc.await<Unit> { o -> setLocalDescription(o, offer) }
        sig.start(offer.description, onAnswer = { sdp ->
            this.pc?.setRemoteDescription(object : Sdp() {
                override fun onSetFailure(error: String?) = fail(error ?: "WebRTC")
            }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
        }, onCandidate = { c ->
            this.pc?.addIceCandidate(IceCandidate(c.mid ?: "0", c.mLineIndex, c.sdp))
        }, onError = ::fail)
    }

    private fun fail(message: String) {
        log.error("doorbell media: $message")
        _status.update { it.copy(state = DoorbellMedia.State.Failed(message)) }
    }

    override fun setTalking(on: Boolean) {
        mic?.setEnabled(on && _status.value.canTalk)
    }

    override fun setAudible(on: Boolean) {
        audible = on
        remoteAudio?.setEnabled(on)
    }

    override fun stop() {
        stopped = true
        mic?.setEnabled(false)
        pc?.dispose()
        pc = null
        mic = null
        remoteAudio = null
        signaling?.close()
        signaling = null
        _video.value = null
    }

    /** Runs on WebRTC's signaling thread. */
    private inner class Observer : PeerConnection.Observer {
        override fun onIceCandidate(c: IceCandidate) { signaling?.send(DoorbellCandidate(c.sdp, c.sdpMLineIndex, c.sdpMid)) }
        override fun onTrack(transceiver: RtpTransceiver) = receiver(transceiver.receiver)
        override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
            log.notice("doorbell media: ice $state")
            when (state) {
                PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED ->
                    _status.update { it.copy(state = DoorbellMedia.State.Live) }
                PeerConnection.IceConnectionState.FAILED ->
                    _status.update { it.copy(state = DoorbellMedia.State.Failed(tr("Couldn't connect to the camera."))) }
                else -> Unit
            }
        }
        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(channel: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
    }

    private fun receiver(r: RtpReceiver) {
        when (val t = r.track()) {
            is VideoTrack -> _video.value = t
            is AudioTrack -> { remoteAudio = t; t.setEnabled(audible) }
        }
    }

    private open class Sdp : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String?) = Unit
        override fun onSetFailure(error: String?) = Unit
    }

    companion object {
        /** Shared with the video renderer (the decoder writes into its textures). */
        val egl: EglBase by lazy { EglBase.create() }
        @Volatile private var factory: PeerConnectionFactory? = null

        /** One factory for the process: the audio device module plays the door and records the microphone (echo cancelled). */
        fun factory(context: Context): PeerConnectionFactory = factory ?: synchronized(this) {
            factory ?: run {
                val app = context.applicationContext
                PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(app).createInitializationOptions())
                val adm = JavaAudioDeviceModule.builder(app)
                    .setUseHardwareAcousticEchoCanceler(true)
                    .setUseHardwareNoiseSuppressor(true)
                    .createAudioDeviceModule()
                PeerConnectionFactory.builder()
                    .setAudioDeviceModule(adm)
                    .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
                    .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
                    .createPeerConnectionFactory()
                    .also { factory = it }
            }
        }
    }
}

/** An SDP step (create / set) as a suspend call. */
private suspend fun <T> PeerConnection.await(block: PeerConnection.(SdpObserver) -> Unit): T = suspendCancellableCoroutine { c ->
    block(object : SdpObserver {
        @Suppress("UNCHECKED_CAST")
        override fun onCreateSuccess(sdp: SessionDescription?) { if (c.isActive) c.resume(sdp as T) }
        @Suppress("UNCHECKED_CAST")
        override fun onSetSuccess() { if (c.isActive) c.resume(Unit as T) }
        override fun onCreateFailure(error: String?) { if (c.isActive) c.resumeWithException(HAError.Server(error ?: "WebRTC offer")) }
        override fun onSetFailure(error: String?) { if (c.isActive) c.resumeWithException(HAError.Server(error ?: "WebRTC")) }
    })
}
