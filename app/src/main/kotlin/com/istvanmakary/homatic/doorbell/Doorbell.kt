package com.istvanmakary.homatic.doorbell

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import androidx.core.content.ContextCompat
import com.istvanmakary.homatic.R
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.HAQuickClient
import com.istvanmakary.homatic.core.doorbell.DoorbellCall
import com.istvanmakary.homatic.core.doorbell.DoorbellCenter
import com.istvanmakary.homatic.core.doorbell.DoorbellConfig
import com.istvanmakary.homatic.core.doorbell.DoorbellIntegration
import com.istvanmakary.homatic.core.doorbell.DoorbellMedia
import com.istvanmakary.homatic.core.doorbell.DoorbellPlatform
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.parseJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * This device's doorbell (iOS `DoorbellConfig` storage + `DoorbellCenter.shared`): the setup per server, the on / off
 * switch, and the one [DoorbellCenter] of the process, on the main thread. Rings come from the app's watcher
 * (`DoorbellWatcher`, app open) and from FCM (`HomaticMessagingService`, app closed).
 */
class Doorbell private constructor(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("doorbell", Context.MODE_PRIVATE)
    val platform = AndroidDoorbellPlatform(app)
    val center = DoorbellCenter(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), platform)

    private val _version = MutableStateFlow(0)
    /** Bumped when the settings change the setup or the switch (the watcher reads them again). */
    val version: StateFlow<Int> = _version.asStateFlow()

    /** Off: this device doesn't react to the doorbell at all, not even with the app open. */
    var enabled: Boolean
        get() = prefs.getBoolean(ENABLED, true)
        set(v) { prefs.edit().putBoolean(ENABLED, v).apply(); _version.update { it + 1 } }

    /** Per server: each device picks its own (the automation that rings phones carries the setup itself). Stored as the call payload. */
    fun load(server: String): DoorbellConfig? =
        prefs.getString(key(server), null)?.let { runCatching { DoorbellConfig.fromPayload(parseJson(it)) }.getOrNull() }

    fun save(c: DoorbellConfig?, server: String) {
        prefs.edit().apply { if (c != null) putString(key(server), c.payload.toString()) else remove(key(server)) }.apply()
        _version.update { it + 1 }
    }

    /**
     * The Homatic integration's doorbells per server (iOS `DoorbellIntegration.shared`), kept in the same prefs; its
     * [DoorbellIntegration.configs] is what the watcher observes – this device's own setup ([load]) without it.
     */
    val integration = DoorbellIntegration(object : DoorbellIntegration.Storage {
        override fun get(key: String) = prefs.getString(key, null)
        override fun put(key: String, value: String?) = prefs.edit().apply { if (value != null) putString(key, value) else remove(key) }.apply()
    }, ::load)

    companion object {
        private const val ENABLED = "doorbell_enabled"
        private fun key(server: String) = "doorbell_config.$server"

        @Volatile private var instance: Doorbell? = null
        fun of(context: Context): Doorbell = instance ?: synchronized(this) { instance ?: Doorbell(context).also { instance = it } }
    }
}

/** The Android side of the call flow: ring tone, call notification, audio routing, microphone, WebRTC, REST. */
class AndroidDoorbellPlatform(private val app: Context) : DoorbellPlatform {
    /** Set by the app's watcher while MainActivity is started and watching the signal. */
    @Volatile var watching = false
    override val inForeground: Boolean get() = watching

    /** The call screen on display asks for the microphone (a permission dialog needs an activity). */
    @Volatile var microphoneRequest: (suspend () -> Boolean)? = null

    private var ringer: MediaPlayer? = null
    private var routeCallback: AudioDeviceCallback? = null
    private val audio get() = app.getSystemService(AudioManager::class.java)

    override fun startRinging(call: DoorbellCall) {
        if (call.viaNotification) DoorbellNotifications.showIncoming(app, call)
        else startRinger()
    }

    override fun stopRinging(call: DoorbellCall) {
        ringer?.run { runCatching { stop() }; release() }
        ringer = null
        DoorbellNotifications.cancelIncoming(app, call)
    }

    /** The app's own ring (app open): the doorbell sound on the ringtone stream, looping, like a call. */
    private fun startRinger() {
        if (ringer != null) return
        ringer = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                app.resources.openRawResourceFd(R.raw.doorbell).use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                isLooping = true
                prepare()
                start()
            }
        }.onFailure { AppLog.doorbell.error("doorbell: ring tone ${it::class.simpleName}") }.getOrNull()
    }

    /**
     * A two-way call: communication mode (echo cancelled), on the loudspeaker by default – the camera picture is being
     * watched. Headphones and Bluetooth are left alone; re-applied whenever a device comes or goes.
     */
    override fun callAudio(active: Boolean, speaker: Boolean) {
        val am = audio
        routeCallback?.let(am::unregisterAudioDeviceCallback)
        routeCallback = null
        if (!active) {
            if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice() else @Suppress("DEPRECATION") { am.isSpeakerphoneOn = false }
            am.mode = AudioManager.MODE_NORMAL
            return
        }
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        route(am, speaker)
        routeCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(devices: Array<out AudioDeviceInfo>) = route(am, speaker)
            override fun onAudioDevicesRemoved(devices: Array<out AudioDeviceInfo>) = route(am, speaker)
        }.also { am.registerAudioDeviceCallback(it, null) }
    }

    private fun route(am: AudioManager, speaker: Boolean) {
        val external = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in EXTERNAL }
        if (Build.VERSION.SDK_INT >= 31) {
            val builtIn = am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            if (speaker && !external && builtIn != null) am.setCommunicationDevice(builtIn) else am.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = speaker && !external
        }
    }

    override suspend fun requestMicrophone(): Boolean {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true
        // Answered from the notification: the call screen (which asks) is still coming up.
        repeat(30) { microphoneRequest?.let { return it() }; kotlinx.coroutines.delay(100) }
        return false
    }

    override fun newMedia(): DoorbellMedia = WebRtcMedia(app)

    override suspend fun notifyMissed(call: DoorbellCall) = DoorbellNotifications.showMissed(app, call)

    override suspend fun callService(domain: String, service: String, entityID: String) {
        HAQuickClient.send("api/services/$domain/$service", "POST", jsonOf("entity_id" to entityID))
    }

    override suspend fun signalState(entityID: String): String? = HAQuickClient.state(entityID)?.state

    private companion object {
        /** Outputs that take the sound themselves: no loudspeaker over them. */
        val EXTERNAL = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET, 26 /* TYPE_BLE_HEADSET, API 31 */)
    }
}
