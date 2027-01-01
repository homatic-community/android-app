package com.istvanmakary.homatic.core.doorbell

import com.istvanmakary.homatic.core.HAQuickClient
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * The automation in Home Assistant that rings phones with the app closed (iOS `DoorbellAutomation`): on the doorbell's
 * signal it sends a `homatic_call` notification to every device that turned "Ring when the app is closed" on, which
 * the relay turns into a VoIP push (iOS) or a high-priority FCM data message (here). Written by the app itself (no
 * blueprint): each device adds or removes its own `notify` action; the last one out deletes it. Needs an admin user
 * (HA's automation config API). iOS writes the very same automation (the latest writer wins), so the JSON must stay
 * identical in shape to the iOS one.
 */
object DoorbellAutomation {
    /** One per doorbell signal, so two doorbells get two automations. */
    fun id(c: DoorbellConfig): String =
        "homatic_doorbell_" + c.signal.map { if (it.isLetterOrDigit()) it else '_' }.joinToString("")

    private fun path(c: DoorbellConfig) = "api/config/automation/config/${id(c)}"

    /**
     * The ring's id, the same the app computes from the signal's `last_changed` ([ringID]), so a ring that arrives both
     * ways is one call.
     */
    const val ID_TEMPLATE = "{{ as_timestamp(trigger.to_state.last_changed) | int }}"

    /** The ring id from the signal's `last_changed`: whole seconds, like [ID_TEMPLATE]. */
    fun ringID(lastChanged: java.time.Instant): String = lastChanged.epochSecond.toString()

    /**
     * The automation for `services` (`mobile_app_…`), in HA's automation config format. `ttl: 0` next to the call:
     * the relay passes it to FCM / APNs, so a ring that can't be delivered right away is dropped, never rung late.
     */
    fun build(c: DoorbellConfig, services: List<String>, message: String = tr("Someone is at the door")): JsonObject {
        val trigger = buildMap<String, JSON> {
            put("trigger", json("state"))
            put("entity_id", json(c.signal))
            when (val k = c.signalKind) {
                is DoorbellConfig.SignalKind.State -> put("to", json(k.ringValue))
                DoorbellConfig.SignalKind.Binary -> put("to", json("on"))
                DoorbellConfig.SignalKind.Event -> {
                    put("not_from", json(listOf("unavailable", "unknown")))
                    put("not_to", json(listOf("unavailable", "unknown")))
                }
            }
        }
        val call = JsonObject(c.payload + ("id" to json(ID_TEMPLATE)))
        val actions = services.sorted().map { s ->
            JsonObject(mapOf(
                "action" to json("notify.$s"),
                "continue_on_error" to json(true),
                "data" to JsonObject(mapOf(
                    "title" to json(c.name),
                    "message" to json(message),
                    "data" to JsonObject(mapOf("homatic_call" to call, "ttl" to json(0))),
                )),
            ))
        }
        return JsonObject(mapOf(
            "id" to json(id(c)),
            "alias" to json("Homatic – ${c.name}"),
            "description" to json("Made by the Homatic app (Profile → Doorbell): rings these devices like a phone call. Change it in the app."),
            "mode" to json("single"),
            "triggers" to JsonArray(listOf(JsonObject(trigger))),
            "conditions" to JsonArray(emptyList()),
            "actions" to JsonArray(actions),
        ))
    }

    /** The `notify.mobile_app_…` services an existing automation rings. */
    fun services(automation: JSON?): List<String> =
        automation["actions"].array.orEmpty().mapNotNull { a -> a["action"].string?.takeIf { it.startsWith("notify.") }?.removePrefix("notify.") }

    /** The current automation (null: none yet). */
    suspend fun load(c: DoorbellConfig): JSON? = try {
        HAQuickClient.send(path(c))
    } catch (e: HAQuickClient.Failure.Http) {
        if (e.code == 404) null else throw e
    }

    /** Adds / removes this device's service; rewrites the rest with this device's setup (the latest one wins). */
    suspend fun set(service: String, ringing: Boolean, c: DoorbellConfig) {
        val services = load(c)?.let(::services).orEmpty().toMutableSet()
        if (ringing) services += service else services -= service
        if (services.isEmpty()) {
            try { HAQuickClient.send(path(c), "DELETE") } catch (e: HAQuickClient.Failure.Http) { if (e.code != 404) throw e }
        } else {
            HAQuickClient.send(path(c), "POST", build(c, services.toList()))
        }
    }
}
