package com.istvanmakary.homatic.core.doorbell

import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.Telemetry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant

private val log = AppLog.doorbell

/**
 * One call's picture and sound (iOS `DoorbellMedia`): a WebRTC peer connection receiving the camera's video and audio,
 * and – once answered (`talk`) – sending the microphone. Implemented by the app (org.webrtc); stories use [Preview].
 */
interface DoorbellMedia {
    sealed interface State {
        data object Connecting : State
        data object Live : State
        data class Failed(val message: String) : State
    }

    /** `canTalk`: the far end accepts our microphone (this connection may not send it yet). */
    data class Status(val state: State = State.Connecting, val canTalk: Boolean = false)

    val status: StateFlow<Status>
    /** Picks the route (`go2rtcStream` → go2rtc add-on, else HA's camera WebRTC) and connects. Never throws. */
    suspend fun start(config: DoorbellConfig, talk: Boolean)
    /** Microphone on / off (answered and not muted). */
    fun setTalking(on: Boolean)
    /** The door's sound on / off: silent while ringing (the ring tone plays), on once answered. */
    fun setAudible(on: Boolean)
    fun stop()

    /** Catalog stories: no connection, just what the screen shows. */
    class Preview(canTalk: Boolean, state: State = State.Connecting) : DoorbellMedia {
        override val status: StateFlow<Status> = MutableStateFlow(Status(state, canTalk))
        override suspend fun start(config: DoorbellConfig, talk: Boolean) {}
        override fun setTalking(on: Boolean) {}
        override fun setAudible(on: Boolean) {}
        override fun stop() {}
    }
}

/**
 * One ring at the door, from the first ring to hanging up (iOS `DoorbellCall`). `id`: the ring's own id (the signal's
 * timestamp), so the same ring seen twice – over the socket and as a push – is one call.
 */
class DoorbellCall(
    val id: String,
    val config: DoorbellConfig,
    /** Rung through the call notification (app closed / in the background); else the app's own screen and sound. */
    val viaNotification: Boolean,
    val started: Instant = Clock.now(),
    initial: State = State(),
) {
    enum class Phase { Ringing, Active, Ended }

    sealed interface Unlock {
        data object Idle : Unlock
        data object Busy : Unlock
        data object Done : Unlock
        data class Failed(val message: String) : Unlock
    }

    /**
     * `micConnecting`: answered, but the microphone doesn't reach the door yet (the intercom is letting go, the talking
     * connection is being made): the screen says so, otherwise the first words are lost. `media`: the live picture and
     * sound (null: no camera).
     */
    data class State(
        val phase: Phase = Phase.Ringing,
        val muted: Boolean = false,
        val micConnecting: Boolean = false,
        val speaker: Boolean = true,
        val unlock: Unlock = Unlock.Idle,
        val media: DoorbellMedia? = null,
    )

    private val _state = MutableStateFlow(initial)
    val state: StateFlow<State> = _state.asStateFlow()
    val phase: Phase get() = _state.value.phase

    /** Profile → Doorbell → Test ring: rings only here, never presses the intercom's answer / hang-up buttons. */
    val isTest: Boolean get() = id.startsWith("test-")

    internal fun update(f: (State) -> State) = _state.update(f)
}

/** What the call flow needs from the platform: sound, notification, audio routing, microphone, Home Assistant. */
interface DoorbellPlatform {
    /** The app is on screen with its socket watching the signal; otherwise the center polls the signal itself. */
    val inForeground: Boolean
    /** A new ring: the ring tone with the app's call screen, or the call notification ([DoorbellCall.viaNotification]). */
    fun startRinging(call: DoorbellCall)
    /** Answered, declined or over: the ring tone / call notification go. */
    fun stopRinging(call: DoorbellCall)
    /** Call audio (communication mode, the speaker choice) on or off; called again whenever the choice changes. */
    fun callAudio(active: Boolean, speaker: Boolean)
    /** Asks for the microphone where needed (true: allowed). */
    suspend fun requestMicrophone(): Boolean
    /** A new WebRTC connection (null: none on this platform, e.g. tests). */
    fun newMedia(): DoorbellMedia?
    /** Nobody answered: a notification with the camera's picture, like a missed call. */
    suspend fun notifyMissed(call: DoorbellCall)
    suspend fun callService(domain: String, service: String, entityID: String)
    /** The signal's current state over REST (null: unknown). */
    suspend fun signalState(entityID: String): String?
}

/**
 * The doorbell calls of this device (iOS `DoorbellCenter`): rings from the app's socket (the watcher, app open) and
 * from pushes (app closed or in the background), the ring tone or the call notification, the intercom's answer /
 * hang-up / open buttons. One at a time. Not thread-safe: `scope` must be single-threaded (the main thread).
 */
class DoorbellCenter(private val scope: CoroutineScope, private val platform: DoorbellPlatform) {
    enum class EndReason { Declined, AnsweredElsewhere, Unanswered }

    private val _call = MutableStateFlow<DoorbellCall?>(null)
    /** The call on screen, kept a moment after it ended. */
    val call: StateFlow<DoorbellCall?> = _call.asStateFlow()
    /** How long an unanswered ring lasts (unless the doorbell sets its own, [DoorbellConfig.timeout]). */
    var ringTimeoutMs = 45_000L
    /** Rings already handled (id → when): the other source of the same ring is ignored. */
    private val seen = HashMap<String, Instant>()
    private var watch: Job? = null

    // Ringing

    /** A new ring. `push`: from an FCM message (the app may be closed), else from the app's socket. */
    fun ring(config: DoorbellConfig, id: String, push: Boolean = false) {
        prune()
        if (seen.containsKey(id) || _call.value?.id == id) return
        seen[id] = Clock.now()
        // Another ring while a call is up (the same visitor ringing again): keep the call.
        if (_call.value?.let { it.phase != DoorbellCall.Phase.Ended } == true) return
        val viaNotification = push && !platform.inForeground
        val c = DoorbellCall(id, config, viaNotification)
        _call.value = c
        // "callkit": iOS's name for the system call UI, kept so one dashboard reads both platforms.
        Telemetry.signal("Doorbell.ring", mapOf("source" to if (push) "push" else "socket", "callkit" to viaNotification.toString()))
        log.notice("doorbell: ring $id (${if (push) "push" else "socket"}), answer ${config.answer ?: "-"}, camera ${config.camera ?: "-"}, go2rtc ${config.go2rtcStream ?: "-"}")
        platform.startRinging(c)
        if (config.camera != null || config.go2rtcStream != null) platform.newMedia()?.let { m ->
            c.update { it.copy(media = m) }
            scope.launch { m.start(config, talk = false) }
        }
        watchRing(c)
    }

    /**
     * The signal changed (the watcher while the app is open, or polled): the intercom stopped ringing (answered on the
     * indoor station, or dismissed) ends a call that is still ringing here. `signal`: whose state it is (with several
     * doorbells one's state mustn't end another's call).
     */
    fun signalChanged(state: String, signal: String) {
        val c = _call.value ?: return
        if (c.phase == DoorbellCall.Phase.Ringing && c.config.signal == signal && c.config.isOver(state)) end(c, EndReason.AnsweredElsewhere)
    }

    /** Timeout, and – without the app's socket (background, push) – polling the signal for the end of the ring. */
    private fun watchRing(c: DoorbellCall) {
        watch?.cancel()
        watch = scope.launch {
            withTimeoutOrNull(c.config.timeout?.let { it * 1_000L } ?: ringTimeoutMs) {
                while (c.phase == DoorbellCall.Phase.Ringing) {
                    delay(2_000)
                    if (c.phase != DoorbellCall.Phase.Ringing) break
                    if (!platform.inForeground && c.config.hasEndSignal) {
                        runCatching { platform.signalState(c.config.signal) }.getOrNull()?.let { signalChanged(it, c.config.signal) }
                    }
                }
            }
            if (c.phase == DoorbellCall.Phase.Ringing) end(c, EndReason.Unanswered)
        }
    }

    // User actions (call screen, notification)

    fun answer() {
        val c = _call.value ?: return
        if (c.phase != DoorbellCall.Phase.Ringing) return
        platform.stopRinging(c)
        c.update { it.copy(phase = DoorbellCall.Phase.Active) }
        watch?.cancel()
        Telemetry.signal("Doorbell.answer", mapOf("callkit" to c.viaNotification.toString()))
        log.notice("doorbell: answered, pressing ${if (c.isTest) "nothing (test)" else c.config.answer ?: "-"}")
        platform.callAudio(true, c.state.value.speaker)
        c.state.value.media?.setAudible(true)
        if (!c.isTest) {
            press(c.config.answer)
            val hangup = c.config.hangup
            if (c.config.hangUpOnAnswer == true && hangup != null) scope.launch {
                delay(1_000)
                log.notice("doorbell: releasing the intercom, pressing $hangup")
                press(hangup)
            }
        }
        scope.launch {
            val allowed = platform.requestMicrophone()
            log.notice("doorbell: microphone ${if (allowed) "allowed" else "not allowed"}")
            connectTalk(c)
            applyMute(c, c.state.value.muted || !allowed)
            if (c.phase == DoorbellCall.Phase.Active) platform.callAudio(true, c.state.value.speaker)
        }
    }

    /** Declining only stops it here – the other devices and the indoor station keep ringing. */
    fun decline() {
        val c = _call.value ?: return
        end(c, EndReason.Declined)
    }

    fun hangUp() = decline()

    fun setMuted(on: Boolean) {
        _call.value?.let { applyMute(it, on) }
    }

    fun setSpeaker(on: Boolean) {
        val c = _call.value ?: return
        c.update { it.copy(speaker = on) }
        if (c.phase == DoorbellCall.Phase.Active) platform.callAudio(true, on)
    }

    /** Opens the door; the call ends a few seconds later (the visitor gets in, nobody needs to talk). */
    fun unlockDoor() {
        val c = _call.value ?: return
        if (c.state.value.unlock == DoorbellCall.Unlock.Busy) return
        val (domain, service) = c.config.unlockService ?: return
        val entity = c.config.unlock ?: return
        c.update { it.copy(unlock = DoorbellCall.Unlock.Busy) }
        Telemetry.signal("Doorbell.unlock")
        scope.launch {
            try {
                platform.callService(domain, service, entity)
                c.update { it.copy(unlock = DoorbellCall.Unlock.Done) }
                delay(4_000)
                if (c.phase != DoorbellCall.Phase.Ended) end(c, EndReason.Declined)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                c.update { it.copy(unlock = DoorbellCall.Unlock.Failed(e.message ?: e::class.simpleName.orEmpty())) }
            }
        }
    }

    /** The screen after the end: closes it. */
    fun dismiss() {
        _call.value?.let { if (it.phase != DoorbellCall.Phase.Ended) decline() }
        _call.value = null
    }

    // Call flow

    /**
     * After the answer: once the intercom stopped ringing (its audio channel is free then), a new connection that also
     * sends the microphone replaces the ringing one. Without a talk path the ringing one stays.
     */
    private suspend fun connectTalk(c: DoorbellCall) {
        val old = c.state.value.media ?: return
        if (!old.status.value.canTalk && c.config.go2rtcStream == null) return
        c.update { it.copy(micConnecting = true) }
        try {
            if (c.config.hasEndSignal && !c.isTest) {
                for (i in 0 until 15) {
                    if (c.phase != DoorbellCall.Phase.Active) return
                    val s = runCatching { platform.signalState(c.config.signal) }.getOrNull()
                    if (s != null && c.config.isOver(s)) break
                    delay(300)
                }
            }
            if (c.phase != DoorbellCall.Phase.Active) return
            log.notice("doorbell: connecting with the microphone")
            val m = platform.newMedia() ?: return
            m.start(c.config, talk = true)
            if (c.phase != DoorbellCall.Phase.Active) { m.stop(); return }
            old.stop()
            m.setAudible(true)
            c.update { it.copy(media = m) }
            // Until the connection is up (ICE), nothing reaches the door.
            for (i in 0 until 50) {
                if (m.status.value.state != DoorbellMedia.State.Connecting || c.phase != DoorbellCall.Phase.Active) break
                delay(100)
            }
        } finally {
            c.update { it.copy(micConnecting = false) }
        }
    }

    private fun applyMute(c: DoorbellCall, on: Boolean) {
        c.update { it.copy(muted = on) }
        c.state.value.media?.setTalking(c.phase == DoorbellCall.Phase.Active && !on)
    }

    /** Over: from here (declined, hung up), the intercom (answered elsewhere) or the timeout (unanswered). */
    private fun end(c: DoorbellCall, reason: EndReason) {
        if (c.phase == DoorbellCall.Phase.Ended) return
        val wasActive = c.phase == DoorbellCall.Phase.Active
        c.update { it.copy(phase = DoorbellCall.Phase.Ended) }
        platform.stopRinging(c)
        watch?.cancel()
        c.state.value.media?.stop()
        if (wasActive && !c.isTest && c.config.hangUpOnAnswer != true) press(c.config.hangup)
        if (wasActive) platform.callAudio(false, false)
        log.notice("doorbell: call ended (${reason.name})")
        if (reason == EndReason.Unanswered) scope.launch { runCatching { platform.notifyMissed(c) } }
        // The screen stays a moment ("Call ended"), unless the user closed it.
        scope.launch {
            delay(if (wasActive) 1_500 else 800)
            if (_call.value === c) _call.value = null
        }
    }

    private fun press(button: String?) {
        button ?: return
        scope.launch {
            try { platform.callService(DoorbellConfig.domain(button), "press", button) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                log.error("doorbell $button: ${Telemetry.describe(e)}")
            }
        }
    }

    private fun prune() {
        val cutoff = Clock.now().minusSeconds(600)
        seen.entries.removeAll { it.value < cutoff }
    }
}
