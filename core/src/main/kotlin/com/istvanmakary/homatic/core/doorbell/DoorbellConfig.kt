package com.istvanmakary.homatic.core.doorbell

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import kotlinx.serialization.json.JsonObject

/**
 * One doorbell (video intercom) in Home Assistant, from any vendor: what signals a ring, the camera to show, what
 * opens the door and, optionally, the intercom's own answer / hang-up buttons (iOS `DoorbellConfig`). Set up in
 * Profile → Doorbell, guessed from the entities ([detect]). Also what a call carries (`homatic_call` in the push), so a
 * phone that rings with the app closed needs nothing else.
 */
data class DoorbellConfig(
    /** Shown on the call screen and in the call notification ("Bejárat"). */
    val name: String,
    /**
     * The ring: a sensor reaching [ringValue] (Hikvision `call_state` → `ringing`), a doorbell `event` entity's new
     * timestamp, or a `binary_sensor` turning on.
     */
    val signal: String,
    /** For a plain sensor: the state that means "ringing". */
    val ringValue: String? = null,
    val camera: String? = null,
    /** A switch / lock / button / script that opens the door. */
    val unlock: String? = null,
    val answer: String? = null,
    val hangup: String? = null,
    /**
     * Press [hangup] right after [answer] instead of at the end: the intercom answers (silencing the indoor stations)
     * and then lets go of the door station, whose audio channel is free for talking from here (Hikvision: while the
     * indoor station holds the call, the door station takes no one else's voice). Optional: older saved setups lack it.
     */
    val hangUpOnAnswer: Boolean? = null,
    /**
     * Talk through a go2rtc add-on stream (HA's own camera chain carries no backchannel for e.g. Hikvision ISAPI).
     * null: HA's two-way audio, where the camera supports it (`camera/capabilities` → `two_way_audio`).
     */
    val go2rtcStream: String? = null,
    /** Seconds an unanswered call rings (null: [DoorbellCenter.ringTimeoutMs]). Set in the Homatic integration. */
    val timeout: Int? = null,
    /** The Homatic integration's id of this doorbell (null: set up on this device). Not part of [payload]. */
    val id: String? = null,
) {
    sealed interface SignalKind {
        data class State(val ringValue: String) : SignalKind
        data object Event : SignalKind
        data object Binary : SignalKind
    }

    val signalKind: SignalKind
        get() = when (domain(signal)) {
            "event" -> SignalKind.Event
            "binary_sensor", "input_boolean" -> SignalKind.Binary
            else -> SignalKind.State(ringValue ?: "ringing")
        }

    /** The signal's state (and its previous one) means a new ring. */
    fun isRing(state: String, previous: String?): Boolean {
        if (unknown(state) || state == previous) return false
        return when (val k = signalKind) {
            is SignalKind.State -> state == k.ringValue
            SignalKind.Event -> previous?.let { !unknown(it) } ?: false // the first value after a reconnect isn't a ring
            SignalKind.Binary -> state == "on"
        }
    }

    /**
     * The ring is over on the intercom's side (answered elsewhere, dismissed, hung up). Event entities have no end:
     * only the call's timeout ends them.
     */
    fun isOver(state: String): Boolean = when (val k = signalKind) {
        is SignalKind.State -> state != k.ringValue && !unknown(state)
        SignalKind.Event -> false
        SignalKind.Binary -> state == "off"
    }

    val hasEndSignal: Boolean get() = signal.isNotEmpty() && signalKind != SignalKind.Event

    /** The service (domain to service) that opens the door with [unlock]. */
    val unlockService: Pair<String, String>?
        get() {
            val u = unlock ?: return null
            return when (val d = domain(u)) {
                "lock" -> "lock" to "unlock"
                "button", "input_button" -> d to "press"
                "script" -> "script" to "turn_on"
                else -> "homeassistant" to "turn_on"
            }
        }

    // Call payload

    /** The `homatic_call` object of a doorbell push (sent by the Homatic integration, or written by [DoorbellAutomation]); also how this device stores it. */
    val payload: JsonObject
        get() = JsonObject(buildMap {
            put("name", json(name))
            put("signal", json(signal))
            ringValue?.let { put("ring_value", json(it)) }
            camera?.let { put("camera", json(it)) }
            unlock?.let { put("unlock", json(it)) }
            answer?.let { put("answer", json(it)) }
            hangup?.let { put("hangup", json(it)) }
            if (hangUpOnAnswer == true) put("hangup_on_answer", json(true))
            go2rtcStream?.let { put("go2rtc_stream", json(it)) }
            timeout?.let { put("timeout", json(it)) }
        })

    /** Detected again over a saved setup: what the user picked themselves (camera, talk stream, name) stays. */
    fun redetected(d: DoorbellConfig): DoorbellConfig =
        d.copy(name = name, camera = camera ?: d.camera, go2rtcStream = go2rtcStream ?: d.go2rtcStream)

    companion object {
        fun domain(id: String): String = id.substringBefore('.')
        private fun unknown(s: String) = s == "unknown" || s == "unavailable" || s.isEmpty()

        /** From a `homatic_call` object (null without a `signal`). */
        fun fromPayload(j: JSON?): DoorbellConfig? {
            val signal = j["signal"].string ?: return null
            return DoorbellConfig(
                name = j["name"].string ?: tr("Doorbell"), signal = signal, ringValue = j["ring_value"].string,
                camera = j["camera"].string, unlock = j["unlock"].string, answer = j["answer"].string,
                hangup = j["hangup"].string, hangUpOnAnswer = j["hangup_on_answer"].bool, go2rtcStream = j["go2rtc_stream"].string,
                timeout = j["timeout"].int,
            )
        }

        /**
         * A guess from the entities: the Hikvision Doorbell add-on's (`sensor.<door>_call_state` with
         * `button.<door>_answer_call` next to it), else any doorbell `event` entity, with a camera / lock on the same
         * device. null: nothing looks like one.
         */
        fun detect(ids: List<String>, attributes: (String) -> Map<String, JSON>, device: (String) -> String?): DoorbellConfig? {
            val all = ids.toSet()
            fun name(id: String, fallback: String) = attributes(id)["friendly_name"].string ?: fallback
            fun sameDevice(id: String, domain: String): String? {
                val d = device(id) ?: return null
                return ids.firstOrNull { it.startsWith("$domain.") && device(it) == d }
            }
            // Hikvision Doorbell add-on (MQTT): sensor.<door>_call_state, button.<door>_answer_call[_2], switch.<door>_door_relay_0.
            for (id in ids) {
                if (!id.startsWith("sensor.") || !id.endsWith("_call_state")) continue
                val door = id.removePrefix("sensor.").removeSuffix("_call_state")
                // An indoor station has a call state too (and sorts first, "indoor_…" < "main_door_…"): not the door.
                if ("button.${door}_broadcast_on" in all) continue
                fun find(domain: String, suffix: String): String? {
                    val base = "$domain.${door}_$suffix"
                    return listOf(base, base + "_2").firstOrNull { it in all }
                }
                val answer = find("button", "answer_call") ?: continue
                val unlock = find("switch", "door_relay_0")
                // An indoor station in the add-on too (it has indoor-only buttons): the door station's own "answer" often
                // does nothing (firmware, no Hik-Connect binding). The indoor station answers (every indoor station goes
                // quiet), then hangs up at once, which frees the door station for talking – without the reject tone.
                val indoor = ids.asSequence().mapNotNull { b ->
                    if (!b.startsWith("button.") || !b.endsWith("_answer_call")) return@mapNotNull null
                    val unit = b.removePrefix("button.").removeSuffix("_answer_call")
                    unit.takeIf { it != door && "button.${it}_broadcast_on" in all && "button.${it}_hangup_call" in all }
                }.firstOrNull()
                val name = unlock?.let { name(it, door) } ?: door
                if (indoor != null) {
                    return DoorbellConfig(name, id, ringValue = "ringing", camera = sameDevice(id, "camera"), unlock = unlock,
                        answer = "button.${indoor}_answer_call", hangup = "button.${indoor}_hangup_call", hangUpOnAnswer = true)
                }
                return DoorbellConfig(name, id, ringValue = "ringing", camera = sameDevice(id, "camera"), unlock = unlock,
                    answer = answer, hangup = find("button", "hangup_call"))
            }
            // Any doorbell event entity (Reolink, UniFi Protect, Ring, Matter…).
            val event = ids.firstOrNull { it.startsWith("event.") && attributes(it)["device_class"].string == "doorbell" } ?: return null
            return DoorbellConfig(name(event, tr("Doorbell")), event, camera = sameDevice(event, "camera"), unlock = sameDevice(event, "lock"))
        }
    }
}

/**
 * A doorbell call in an FCM message (iOS `DoorbellVoIP.call`): the relay's `data` (JSON text) is HA's notification
 * `data`, with the automation's `homatic_call` inside. null: an ordinary notification.
 */
object DoorbellPush {
    /** The setup and the ring's id (`id` from the automation: the trigger's timestamp, a string or a number). */
    fun call(fcm: Map<String, String>): Pair<DoorbellConfig, String>? {
        val data = fcm["data"]?.let { runCatching { com.istvanmakary.homatic.core.parseJson(it) }.getOrNull() } ?: return null
        val call = data["homatic_call"] as? JsonObject ?: return null
        val config = DoorbellConfig.fromPayload(call) ?: return null
        return config to (call["id"].string ?: java.util.UUID.randomUUID().toString())
    }
}
