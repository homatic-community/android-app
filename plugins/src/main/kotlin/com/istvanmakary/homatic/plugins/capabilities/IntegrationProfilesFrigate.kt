package com.istvanmakary.homatic.plugins.capabilities

import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.capabilities.IntegrationProfiles.pick
import com.istvanmakary.homatic.plugins.isStringValue
import com.istvanmakary.homatic.plugins.render.PluginText
import com.istvanmakary.homatic.plugins.runtime.PluginError
import com.istvanmakary.homatic.plugins.strictString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * SDK 0.2.2: Frigate NVR events (blakeblackshear/frigate-hass-integration). Documented in homatic-sdk
 * `schemas/profiles.json`. A card reaches only the Frigate cameras behind its readable `camera.*` entities (their
 * `client_id` / `camera_name` attributes); event ids it was given become `Image frigateEvent` sources and favourites.
 * The integration's commands strictly validate their fields and answer with Frigate's JSON as a string.
 */
object IntegrationProfilesFrigate {
    val instance = PayloadShape.Pattern("[A-Za-z0-9_-]{1,64}", 64)
    val name = PayloadShape.Pattern("[A-Za-z0-9_-]{1,64}", 64)
    const val eventIDPattern = "[A-Za-z0-9._-]{1,80}"
    private val EVENT_ID = Regex("^$eventIDPattern$")

    /** "instance/camera" of every readable Frigate camera entity. */
    fun cameras(store: HAStore, readable: Set<String>): Set<String> {
        val out = LinkedHashSet<String>()
        for (id in readable) {
            if (PluginCapabilities.domain(id) != "camera") continue
            val a = store.entity(id).value.attributes
            val n = a["camera_name"].string
            if (n.isNullOrEmpty()) continue
            out += "${a["client_id"].string ?: "frigate"}/$n"
        }
        return out
    }

    /** Instances of the readable Frigate cameras. */
    fun instances(store: HAStore, readable: Set<String>): Set<String> = cameras(store, readable).map { it.substringBefore('/') }.toSet()

    /** One event as the card sees it: no thumbnail (images are loaded by the app), no other camera's events. */
    fun event(j: JSON, cameras: Set<String>): JSON? {
        val id = j["id"].string
        val camera = j["camera"].string
        val start = j["start_time"].double
        if (id == null || !EVENT_ID.matches(id) || camera == null || camera !in cameras || start == null) return null
        val o = LinkedHashMap<String, JSON>()
        o["id"] = JsonPrimitive(id)
        o["camera"] = JsonPrimitive(camera)
        o["start_time"] = JsonPrimitive(start)
        o["label"] = JsonPrimitive(PluginText.sanitize(j["label"].string ?: "", 64, keepNewlines = false))
        val sub = j["sub_label"]
        o["sub_label"] = when {
            sub.isStringValue -> JsonPrimitive(PluginText.sanitize(sub.strictString!!, 64, keepNewlines = false))
            sub is JsonArray -> sub.firstOrNull()?.string?.let { s ->
                JsonArray(listOf(JsonPrimitive(PluginText.sanitize(s, 64, keepNewlines = false)), IntegrationProfilesSDK02.numberOnly(sub.getOrNull(1)) ?: JsonNull))
            } ?: JsonNull
            else -> JsonNull
        }
        o["zones"] = JsonArray(j["zones"].array.orEmpty().mapNotNull { it.string }.take(16).map { JsonPrimitive(PluginText.sanitize(it, 64, keepNewlines = false)) })
        o["end_time"] = IntegrationProfilesSDK02.numberOnly(j["end_time"]) ?: JsonNull
        for (k in listOf("has_clip", "has_snapshot", "retain_indefinitely")) o[k] = JsonPrimitive(j[k].bool ?: false)
        o["top_score"] = IntegrationProfilesSDK02.numberOnly(j["top_score"]) ?: JsonNull
        val d = j["data"]
        if (d != null && d.obj != null) o["data"] = pick(d, mapOf("top_score" to IntegrationProfilesSDK02::numberOnly, "score" to IntegrationProfilesSDK02::numberOnly))
        return JsonObject(o)
    }

    private fun jsonString(r: JSON): JSON = r.strictString?.let { runCatching { parseJson(it) }.getOrNull() } ?: r

    val frigate = IntegrationProfile(
        name = "frigate",
        version = 1,
        debugOnly = false,
        consentKey = "Read Frigate events (detections, snapshots and clips) of the cameras on this card, and mark them as favourites.",
        ws = mapOf(
            "frigate/events/get" to IntegrationProfile.WSRule(
                request = PayloadShape.Obj(mapOf("instance_id" to instance, "cameras" to PayloadShape.Arr(name, 16),
                    "labels" to PayloadShape.Arr(PayloadShape.Str(64), 32), "zones" to PayloadShape.Arr(PayloadShape.Str(64), 32),
                    "after" to PayloadShape.IntIn(0, 4_102_444_800L), "before" to PayloadShape.IntIn(0, 4_102_444_800L),
                    "limit" to PayloadShape.IntIn(1, 100), "has_clip" to PayloadShape.Flag, "has_snapshot" to PayloadShape.Flag,
                    "favorites" to PayloadShape.Flag), setOf("instance_id", "cameras")),
                filter = { j, _ -> j },
                grants = { out -> IntegrationProfile.Grants(ids = out.array.orEmpty().mapNotNull { it["id"].string }.toSet()) },
                virtual = { body, ctx ->
                    val inst = body["instance_id"].string ?: ""
                    val names = body["cameras"].array.orEmpty().mapNotNull { it.string }
                    val mine = cameras(ctx.store, ctx.allowed)
                    if (names.isEmpty() || !names.all { "$inst/$it" in mine }) throw PluginError.Denied("frigate camera")
                    val msg = LinkedHashMap(body.obj.orEmpty())
                    msg["type"] = JsonPrimitive("frigate/events/get")
                    val r = ctx.store.connection.command(JsonObject(msg), 15_000)
                    val raw = jsonString(r)
                    val cams = names.toSet()
                    JsonArray(raw.array.orEmpty().take(100).mapNotNull { event(it, cams) })
                }),
            "frigate/event/retain" to IntegrationProfile.WSRule(
                request = PayloadShape.Obj(mapOf("instance_id" to instance, "event_id" to PayloadShape.GrantedID, "retain" to PayloadShape.Flag),
                    setOf("instance_id", "event_id", "retain")),
                filter = { _, _ -> JsonNull },
                virtual = { body, ctx ->
                    val inst = body["instance_id"].string
                    if (inst == null || inst !in instances(ctx.store, ctx.allowed)) throw PluginError.Denied("frigate instance")
                    val msg = LinkedHashMap(body.obj.orEmpty())
                    msg["type"] = JsonPrimitive("frigate/event/retain")
                    ctx.store.connection.command(JsonObject(msg), 10_000)
                }),
            "frigate/ptz/info" to IntegrationProfile.WSRule(
                request = PayloadShape.Obj(mapOf("instance_id" to instance, "camera" to name), setOf("instance_id", "camera")),
                filter = { j, _ ->
                    val raw = jsonString(j)
                    val list = { k: String -> JsonArray(raw[k].array.orEmpty().mapNotNull { it.string }.take(32).map { JsonPrimitive(PluginText.sanitize(it, 64, keepNewlines = false)) }) }
                    jsonOf("features" to list("features"), "presets" to list("presets"))
                },
                virtual = { body, ctx ->
                    val inst = body["instance_id"].string
                    val camera = body["camera"].string
                    if (inst == null || camera == null || "$inst/$camera" !in cameras(ctx.store, ctx.allowed)) throw PluginError.Denied("frigate camera")
                    ctx.store.connection.command(jsonOf("type" to "frigate/ptz/info", "instance_id" to inst, "camera" to camera), 10_000)
                }),
        ),
        events = emptyMap(),
        rest = emptyList(),
    )
}
