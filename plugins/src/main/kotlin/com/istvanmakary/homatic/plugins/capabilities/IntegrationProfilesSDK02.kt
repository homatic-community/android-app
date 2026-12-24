package com.istvanmakary.homatic.plugins.capabilities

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
import com.istvanmakary.homatic.plugins.capabilities.IntegrationProfiles.shortString
import com.istvanmakary.homatic.plugins.numberValue
import com.istvanmakary.homatic.plugins.render.PluginText
import com.istvanmakary.homatic.plugins.runtime.PluginError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * SDK 0.2 profiles: Alarmo, the Zigbee2MQTT network map and vacuum maps (Xiaomi Cloud Map Extractor,
 * Dreame). Documented in homatic-sdk `schemas/profiles.json`. Virtual WS types (`z2m_networkmap/get`,
 * `xiaomi_map/calibration`, `dreame_map/calibration`) don't exist in HA: the app answers them with
 * its own fixed calls.
 */
object IntegrationProfilesSDK02 {
    // MARK: - Shared shapes

    /** One readable entity of `domain`, as a string or a one-element list (targets merge into lists). */
    fun entityOf(domain: String): PayloadShape = PayloadShape.Custom(PayloadShape.Entities(1)) { j, _ ->
        val ids = PluginCapabilities.entityList(j).orEmpty()
        if (ids.size == 1 && PluginCapabilities.domain(ids[0]) == domain) null else PluginError.Invalid("not a $domain")
    }

    val coordinate = PayloadShape.IntIn(-1_000_000, 1_000_000)
    val repeats = PayloadShape.IntIn(1, 3)
    val segments = PayloadShape.Arr(PayloadShape.IntIn(0, 100_000), 32)
    val zones = PayloadShape.Arr(PayloadShape.Arr(coordinate, 4), 5)

    fun numberOnly(j: JSON?): JSON? = j.numberValue?.let { JsonPrimitive(it) }

    // MARK: - Alarmo (nielsfaber/alarmo)

    val alarmModes = setOf("armed_away", "armed_home", "armed_night", "armed_custom_bypass", "armed_vacation")

    private val boolPick: (JSON) -> JSON? = { j -> j.bool?.let { JsonPrimitive(it) } }

    val alarmo = IntegrationProfile(
        name = "alarmo",
        version = 1,
        debugOnly = false,
        consentKey = "Read the alarm's arm modes and code settings, and arm or disarm it with the code you type.",
        ws = mapOf(
            "alarmo/config" to IntegrationProfile.WSRule(PayloadShape.Obj(emptyMap()), { j, _ ->
                pick(j, mapOf("code_arm_required" to boolPick, "code_disarm_required" to boolPick, "code_mode_change_required" to boolPick,
                    "code_format" to shortString(16)))
            }),
            // alarmo/areas has no entity ids; alarmo/entities maps them. Only areas of readable panels are returned.
            "alarmo/areas" to IntegrationProfile.WSRule(PayloadShape.Obj(emptyMap()), { j, _ -> j }, virtual = { _, ctx ->
                val areas = ctx.store.connection.command(jsonOf("type" to "alarmo/areas"), 10_000)
                val ents = ctx.store.connection.command(jsonOf("type" to "alarmo/entities"), 10_000)
                val out = ArrayList<JSON>()
                for (e in ents.array.orEmpty()) {
                    val id = e["entity_id"].string
                    val areaID = e["area_id"].string
                    val a = areaID?.let { areas[it] }
                    if (id == null || id !in ctx.allowed || areaID == null || a == null) continue
                    val modes = LinkedHashMap<String, JSON>()
                    for ((m, v) in a["modes"].obj.orEmpty()) if (m in alarmModes) {
                        modes[m] = pick(v, mapOf("enabled" to boolPick, "exit_time" to IntegrationProfiles.intField, "entry_time" to IntegrationProfiles.intField))
                    }
                    out += jsonOf("area_id" to PluginText.sanitize(areaID, 64, keepNewlines = false), "entity_id" to id,
                        "name" to PluginText.sanitize(a["name"].string ?: areaID, 100, keepNewlines = false), "modes" to JsonObject(modes))
                }
                JsonArray(out)
            }),
            "alarmo/countdown" to IntegrationProfile.WSRule(PayloadShape.Obj(mapOf("entity_id" to entityOf("alarm_control_panel")), setOf("entity_id")),
                { j, _ -> pick(j, mapOf("delay" to IntegrationProfiles.intField, "remaining" to ::numberOnly)) }),
            "alarmo/ready_to_arm_modes" to IntegrationProfile.WSRule(PayloadShape.Obj(mapOf("entity_id" to entityOf("alarm_control_panel")), setOf("entity_id")),
                { j, _ ->
                    jsonOf("modes" to (j["modes"].array?.let { a -> JsonArray(a.mapNotNull { it.string }.filter { it in alarmModes }.map { JsonPrimitive(it) }) } ?: JsonNull))
                }),
        ),
        events = emptyMap(),
        rest = emptyList(),
        services = mapOf(
            "alarmo.arm" to PayloadShape.Obj(mapOf("entity_id" to entityOf("alarm_control_panel"),
                "mode" to PayloadShape.Enumeration(setOf("away", "home", "night", "custom", "vacation")),
                "code" to PayloadShape.Str(32), "skip_delay" to PayloadShape.Flag, "force" to PayloadShape.Flag), setOf("entity_id")),
            "alarmo.disarm" to PayloadShape.Obj(mapOf("entity_id" to entityOf("alarm_control_panel"), "code" to PayloadShape.Str(32)), setOf("entity_id")),
        ),
    )

    // MARK: - Zigbee2MQTT network map

    const val z2mBase = "[A-Za-z0-9_-]{1,64}"

    val z2mNetworkmap = IntegrationProfile(
        name = "z2m_networkmap",
        version = 1,
        debugOnly = false,
        consentKey = "Ask Zigbee2MQTT for the Zigbee network map (devices, links and signal quality).",
        ws = mapOf("z2m_networkmap/get" to IntegrationProfile.WSRule(
            PayloadShape.Obj(mapOf("base_topic" to PayloadShape.Pattern(z2mBase, 64), "routes" to PayloadShape.Flag)),
            { j, _ -> networkmap(j) },
            virtual = { body, ctx ->
                val fromConfig = ctx.config["base_topic"].string
                val base = body["base_topic"].string ?: fromConfig ?: "zigbee2mqtt"
                if (!Regex("^$z2mBase$").matches(base)) throw PluginError.Invalid("base_topic")
                z2mRequest(ctx.store, base, body["routes"].bool ?: false)
            })),
        events = emptyMap(),
        rest = emptyList(),
    )

    /** Publishes the networkmap request and waits (≤ 60 s) for the response topic. */
    suspend fun z2mRequest(store: com.istvanmakary.homatic.core.HAStore, base: String, routes: Boolean): JSON {
        val conn = store.connection
        val box = CompletableDeferred<JSON>()
        val sub = conn.subscribe(jsonOf("type" to "mqtt/subscribe", "topic" to "$base/bridge/response/networkmap")) { ev ->
            val p = ev["payload"].string ?: return@subscribe
            val j = runCatching { parseJson(p) }.getOrNull() ?: return@subscribe
            box.complete(j)
        }
        try {
            conn.performService("mqtt", "publish", data = mapOf("topic" to JsonPrimitive("$base/bridge/request/networkmap"),
                "payload" to JsonPrimitive("{\"type\":\"raw\",\"routes\":$routes}")))
            val r = withTimeoutOrNull(60_000) { box.await() } ?: throw PluginError.Failed("timeout")
            if (r["status"].string != "ok") throw PluginError.Failed("networkmap")
            return r["data"]["value"] ?: JsonNull
        } finally {
            conn.unsubscribe(sub)
        }
    }

    /** The raw networkmap, reduced to known fields and capped. */
    fun networkmap(j: JSON): JSON {
        val s = shortString(100)
        val addr: (JSON) -> JSON? = { a -> pick(a, mapOf("ieeeAddr" to s, "networkAddress" to IntegrationProfiles.intField)) }
        val nodes = j["nodes"].array.orEmpty().take(500).map { n ->
            pick(n, mapOf("ieeeAddr" to s, "friendlyName" to s, "type" to s, "networkAddress" to IntegrationProfiles.intField,
                "manufacturerName" to s, "modelID" to s,
                "failed" to { f -> f.array?.let { a -> JsonArray(a.mapNotNull { it.string }.map { x -> JsonPrimitive(PluginText.sanitize(x, 64, keepNewlines = false)) }.take(20)) } },
                "lastSeen" to ::numberOnly))
        }
        val links = j["links"].array.orEmpty().take(2000).map { l ->
            pick(l, mapOf("source" to addr, "target" to addr, "linkquality" to IntegrationProfiles.intField, "lqi" to IntegrationProfiles.intField,
                "depth" to IntegrationProfiles.intField, "relationship" to IntegrationProfiles.intField,
                "sourceIeeeAddr" to s, "targetIeeeAddr" to s,
                "routes" to { r ->
                    r.array?.let { a ->
                        JsonArray(a.take(16).map { x -> pick(x, mapOf("destinationAddress" to IntegrationProfiles.intField, "status" to s, "nextHop" to IntegrationProfiles.intField)) })
                    }
                }))
        }
        return jsonOf("nodes" to JsonArray(nodes), "links" to JsonArray(links))
    }

    // MARK: - Vacuum maps

    /**
     * A camera the card's config names (any string value): its map calibration, rooms and image size – not the camera
     * itself (the map image needs the camera granted).
     */
    fun calibration(body: JSON, ctx: IntegrationProfile.VirtualContext, roomsFrom: String?): JSON {
        val id = body["entity_id"].string
        if (id == null || PluginCapabilities.domain(id) != "camera" || !configNames(ctx.config, id)) throw PluginError.Denied("camera not in the card config")
        val a = ctx.store.entity(id).value.attributes
        val out = LinkedHashMap<String, JSON>()
        val pt: (JSON) -> JSON? = { p -> pick(p, mapOf("x" to ::numberOnly, "y" to ::numberOnly)) }
        out["calibration_points"] = JsonArray(a["calibration_points"].array.orEmpty().take(8).map { c -> pick(c, mapOf("vacuum" to pt, "map" to pt)) })
        var rooms = a["rooms"]
        if (rooms == null && roomsFrom != null) {
            val v = ctx.config[roomsFrom].string
            if (v != null && v in ctx.allowed) rooms = ctx.store.entity(v).value.attributes["rooms"]
        }
        if (rooms != null) out["rooms"] = roomList(rooms)
        for (candidate in listOf(a["image"]["dimensions"], a["image"]["size"], a["image"])) {
            val w = candidate["width"].double
            val h = candidate["height"].double
            if (w != null && h != null) {
                out["image"] = jsonOf("width" to w, "height" to h)
                break
            }
        }
        return JsonObject(out)
    }

    /** Rooms as `[{id, name?, x0?, y0?, x1?, y1?, x?, y?}]` from an object keyed by id or a list. */
    fun roomList(j: JSON): JSON {
        var entries: List<Pair<String, JSON>> = emptyList()
        val o = j.obj
        val arr = j.array
        if (o != null) entries = o.entries.sortedBy { it.key }.map { it.key to it.value }
        else if (arr != null) entries = arr.map { (it["id"].string ?: it["room_id"].string ?: "") to it }
        val out = ArrayList<JSON>()
        for ((key, r) in entries.take(64)) {
            if (r.obj == null && r.array != null) { // Dreame: map name → rooms
                (roomList(JsonArray(r.array!!)) as? JsonArray)?.let { out.addAll(it) }
                continue
            }
            val id = r["id"].string ?: r["room_id"].string ?: key
            val ro = LinkedHashMap<String, JSON>()
            ro["id"] = JsonPrimitive(PluginText.sanitize(id, 32, keepNewlines = false))
            (r["name"].string ?: r.string)?.let { ro["name"] = JsonPrimitive(PluginText.sanitize(it, 64, keepNewlines = false)) }
            for (k in listOf("x0", "y0", "x1", "y1", "x", "y")) numberOnly(r[k])?.let { ro[k] = it }
            out += JsonObject(ro)
        }
        return JsonArray(out.take(64))
    }

    /** Whether `id` appears as a string anywhere in the card config. */
    fun configNames(j: JSON, id: String): Boolean = when (j) {
        is JsonArray -> j.any { configNames(it, id) }
        is JsonObject -> j.values.any { configNames(it, id) }
        is JsonPrimitive -> j.string == id && j !is JsonNull && j.isString
        else -> false
    }

    val cameraRequest = PayloadShape.Obj(mapOf("entity_id" to PayloadShape.Pattern("camera\\.[a-z0-9_]{1,128}", 140)), setOf("entity_id"))

    val xiaomiMap = IntegrationProfile(
        name = "xiaomi_map",
        version = 1,
        debugOnly = false,
        consentKey = "Read the vacuum map's calibration and rooms, and start room, zone or spot cleaning.",
        ws = mapOf("xiaomi_map/calibration" to IntegrationProfile.WSRule(cameraRequest, { j, _ -> j }, virtual = { body, ctx -> calibration(body, ctx, null) })),
        events = emptyMap(),
        rest = emptyList(),
        services = mapOf(
            "xiaomi_miio.vacuum_clean_segment" to PayloadShape.Obj(mapOf("entity_id" to entityOf("vacuum"), "segments" to segments), setOf("entity_id", "segments")),
            "xiaomi_miio.vacuum_clean_zone" to PayloadShape.Obj(mapOf("entity_id" to entityOf("vacuum"), "zone" to zones, "repeats" to repeats), setOf("entity_id", "zone", "repeats")),
            "xiaomi_miio.vacuum_goto" to PayloadShape.Obj(mapOf("entity_id" to entityOf("vacuum"), "x_coord" to coordinate, "y_coord" to coordinate), setOf("entity_id", "x_coord", "y_coord")),
            "roborock.vacuum_clean_segment" to PayloadShape.Obj(mapOf("entity_id" to entityOf("vacuum"), "segments" to segments, "repeats" to repeats), setOf("entity_id", "segments")),
        ),
    )

    val dreameMap = IntegrationProfile(
        name = "dreame_map",
        version = 1,
        debugOnly = false,
        consentKey = "Read the vacuum map's calibration and rooms, and start room, zone or spot cleaning.",
        ws = mapOf("dreame_map/calibration" to IntegrationProfile.WSRule(cameraRequest, { j, _ -> j }, virtual = { body, ctx -> calibration(body, ctx, "entity") })),
        events = emptyMap(),
        rest = emptyList(),
        services = mapOf(
            "dreame_vacuum.vacuum_clean_segment" to PayloadShape.Obj(mapOf("entity_id" to entityOf("vacuum"), "segments" to segments, "repeats" to repeats,
                "suction_level" to PayloadShape.IntIn(0, 3), "water_volume" to PayloadShape.IntIn(1, 3)), setOf("entity_id", "segments")),
            "dreame_vacuum.vacuum_clean_zone" to PayloadShape.Obj(mapOf("entity_id" to entityOf("vacuum"), "zone" to zones, "repeats" to repeats), setOf("entity_id", "zone")),
            "dreame_vacuum.vacuum_goto" to PayloadShape.Obj(mapOf("entity_id" to entityOf("vacuum"), "x" to coordinate, "y" to coordinate), setOf("entity_id", "x", "y")),
        ),
    )
}
