package com.istvanmakary.homatic.gallery

import com.istvanmakary.homatic.core.doorbell.DoorbellCall
import com.istvanmakary.homatic.core.doorbell.DoorbellConfig
import com.istvanmakary.homatic.core.doorbell.DoorbellMedia
import com.istvanmakary.homatic.core.doorbell.DoorbellRemote
import com.istvanmakary.homatic.core.doorbell.HomaticDevice
import java.time.Instant

/** The iOS `ProfileStory` doorbell cases ("Kaputelefon"): the setup and the moments of a call, by story id. */
object DoorbellStories {
    /** Homatic devices in HA for the admin's list (iOS `ProfileStory.ringDevices`). */
    val ringDevices = listOf(
        com.istvanmakary.homatic.ui.profile.RingDevice("Isti’s iPhone", "mobile_app_isti_s_iphone_homatic"),
        com.istvanmakary.homatic.ui.profile.RingDevice("Kiosk’s iPad", "mobile_app_kiosk_s_ipad_homatic"),
        com.istvanmakary.homatic.ui.profile.RingDevice("Lilla’s iPhone", "mobile_app_lilla_s_iphone_homatic"),
        com.istvanmakary.homatic.ui.profile.RingDevice("Lilla’s Pixel", "mobile_app_lilla_s_pixel_homatic"),
    )

    val config = DoorbellConfig("Bejárat", "sensor.main_door_call_state", ringValue = "ringing", camera = "camera.kapu",
        unlock = "switch.main_door_door_relay_0", answer = "button.main_door_answer_call_2", hangup = "button.main_door_hangup_call_2",
        go2rtcStream = "kapu")

    /** The doorbell as the Homatic integration hands it over (iOS `ProfileStory.remoteDoorbell`). */
    val remote = DoorbellRemote(listOf(config.copy(id = "01SUB")),
        DoorbellRemote.Device("dev-isti", "Isti’s iPhone Homatic", "mobile_app_isti_s_iphone_homatic", ring = true))

    /** Its device list for admins (iOS `ProfileStory.homaticDevices`). */
    val homaticDevices = listOf(
        HomaticDevice("dev-isti", "Isti’s iPhone", "mobile_app_isti_s_iphone_homatic", "Isti", ring = true),
        HomaticDevice("dev-kiosk", "Kiosk’s iPad", "mobile_app_kiosk_s_ipad_homatic", "Kiosk", ring = true),
        HomaticDevice("dev-lilla", "Lilla’s iPhone", "mobile_app_lilla_s_iphone_homatic", "Lilla", ring = true, problems = listOf("no_voip")),
        HomaticDevice("dev-pixel", "Lilla’s Pixel", "mobile_app_lilla_s_pixel_homatic", "Lilla", ring = false),
    )

    /** iOS `DoorbellStory`: `canTalk` null = no media object (the camera's still). */
    private data class Moment(
        val phase: DoorbellCall.Phase = DoorbellCall.Phase.Ringing,
        val canTalk: Boolean? = true,
        val muted: Boolean = false,
        val micConnecting: Boolean = false,
        val unlock: DoorbellCall.Unlock = DoorbellCall.Unlock.Idle,
        val camera: Boolean = true,
    )

    private val moments = mapOf(
        "kaputelefon-hivas-csenget" to Moment(),
        "kaputelefon-hivas-beszelgetes" to Moment(DoorbellCall.Phase.Active),
        "kaputelefon-hivas-nemitva" to Moment(DoorbellCall.Phase.Active, muted = true),
        "kaputelefon-hivas-mikrofon-kapcsolodik" to Moment(DoorbellCall.Phase.Active, micConnecting = true),
        "kaputelefon-hivas-csak-hallgatas" to Moment(DoorbellCall.Phase.Active, canTalk = false),
        "kaputelefon-hivas-nyitas-folyamatban" to Moment(unlock = DoorbellCall.Unlock.Busy),
        "kaputelefon-hivas-nyitas-hiba" to Moment(DoorbellCall.Phase.Active, unlock = DoorbellCall.Unlock.Failed("Entity not found")),
        "kaputelefon-hivas-kinyitva" to Moment(DoorbellCall.Phase.Ended, unlock = DoorbellCall.Unlock.Done),
        "kaputelefon-hivas-kamera-nelkul" to Moment(canTalk = null, camera = false),
    )

    /** A call 1:15 into the fixed clock (the screen gets `now` = 1 767 261 421). */
    fun call(id: String): Pair<DoorbellCall, DoorbellCall.State>? {
        val m = moments[id] ?: return null
        val c = if (m.camera) config else config.copy(camera = null, go2rtcStream = null)
        val state = DoorbellCall.State(m.phase, m.muted, m.micConnecting, speaker = true, unlock = m.unlock,
            media = m.canTalk?.let { DoorbellMedia.Preview(it) })
        return DoorbellCall("story", c, viaNotification = false, started = Instant.ofEpochSecond(1_767_261_346), initial = state) to state
    }
}
