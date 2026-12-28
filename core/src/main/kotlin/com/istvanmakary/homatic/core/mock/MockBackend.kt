package com.istvanmakary.homatic.core.mock

import com.istvanmakary.homatic.core.moreinfo.LightColor
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.HAError
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.OfflineBackend
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.displayString
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.isNull
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.swiftDouble
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/**
 * Offline stand-in for the HA WebSocket API: gallery stories, fixture runs and screenshot tests use it instead of a
 * server. `HAConnection` routes `command` / `subscribe` / `unsubscribe` here when `mock` is set; everything above it
 * (store, cards, screens) runs unchanged. Data is deterministic for a given [Clock.now] (pin it with `HA_NOW`).
 * Fixtures are read from a [File] / text the caller supplies (never bundled): the source tree in tests, app-private
 * storage on a device. All access is synchronized, so the store's dispatcher and a test thread can both use it.
 */
class MockBackend(
    states: Map<String, JSON> = emptyMap(),
    dashboards: Map<String, JSON> = emptyMap(),
    dashboardList: List<JSON>? = null,
    sidebar: JSON? = null,
    registry: List<JSON> = emptyList(),
    templates: Map<String, JSON> = emptyMap(),
    history: Map<String, List<JSON>> = emptyMap(),
    areas: List<JSON> = emptyList(),
) : OfflineBackend {
    private val lock = Any()
    private inline fun <T> locked(f: () -> T): T = synchronized(lock, f)

    private val stateMap: MutableMap<String, JSON> = HashMap(normalize(states))
    /** entity_id → compressed state as `subscribe_entities` sends it: {s, a, lc, lu} (lc / lu: epoch seconds). */
    val states: Map<String, JSON> get() = locked { HashMap(stateMap) }
    /** url_path → Lovelace config ("lovelace" = the default dashboard). */
    var dashboards: Map<String, JSON> = dashboards
    var dashboardList: List<JSON> = dashboardList ?: dashboards.keys.sorted().filter { it != "lovelace" }.map {
        jsonOf("url_path" to it, "title" to humanize(it), "mode" to "storage", "show_in_sidebar" to true)
    }
    /** `frontend/get_user_data` sidebar value (panel order / hidden panels). */
    var sidebar: JSON? = sidebar
    /** `config/entity_registry/list_for_display` rows ({ei, dp, …}). */
    var registry: List<JSON> = registry
    /** Template source (or "entity_id|source" for card templates using `entity`) → rendered result. Unlisted templates get a tiny built-in evaluator, else their raw text. */
    var templates: Map<String, JSON> = templates
    /** Recorded history (fixtures), already shifted to now: entity_id → [{s, lu, a?}]. */
    var history: Map<String, List<JSON>> = history
    /** `config/area_registry/list` rows ({area_id, name, picture?}). */
    var areas: List<JSON> = areas
    var floors: List<JSON> = emptyList()
    /** `config/device_registry/list` rows ({id, name, name_by_user?, manufacturer?, model?, area_id?}). */
    var devices: List<JSON> = emptyList()
    /** To-do lists: entity_id → items ({uid, summary, status, due?}). Unlisted lists get a few generated items. */
    val todoItems: MutableMap<String, List<JSON>> = HashMap()

    private val callLog = ArrayList<String>()
    /** Service calls received, oldest first. */
    val calls: List<String> get() = locked { ArrayList(callLog) }

    /** How `call_service` answers: at once, late, never (timeout) or with a HA error. */
    sealed class ServiceBehavior {
        object Instant : ServiceBehavior()
        data class Delay(val ms: Long) : ServiceBehavior()
        object Timeout : ServiceBehavior()
        data class ServerError(val message: String) : ServiceBehavior()
    }
    @Volatile var serviceBehavior: ServiceBehavior = ServiceBehavior.Instant
    /** Music Assistant's own API (catalog music screens); null: MA isn't reachable, the app falls back to HA services. */
    @Volatile var musicAssistant: MusicAssistantMock? = null
    /** Cameras whose live stream "plays" (one fixed frame); others show only their still. */
    @Volatile var liveCameras: Set<String> = emptySet()

    /** A signed plugin registry directory (`fixtures/plugins/registry/<scenario>`) served instead of the network. */
    @Volatile var pluginRegistry: File? = null
    /** Plugins a fixture run installs from [pluginRegistry] before showing its dashboards (`["all"]`: every one). */
    @Volatile var pluginsPreinstall: List<String>? = null
    /** The fake `homatic_hello` integration: waves so far. */
    @Volatile var helloCount = 0; private set
    private var scheduleList: List<JSON> = emptyList()
    /** The fake Scheduler integration (scheduler-component v3), as its `scheduler` command returns it. Set with [loadSchedules]. */
    val schedules: List<JSON> get() = locked { scheduleList }

    private val entityHandlers = LinkedHashMap<Int, (JSON) -> Unit>()
    private val eventHandlers = LinkedHashMap<Int, Pair<String, (JSON) -> Unit>>()
    private class TemplateSub(val template: String, val entity: String?, val handler: (JSON) -> Unit)
    private val templateSubs = LinkedHashMap<Int, TemplateSub>()
    private var nextID = 1
    private val lastBrightness = HashMap<String, JSON>()

    // MARK: - Pictures

    /** A live camera's frame (PNG), or null for cameras that only show their still. */
    fun liveCameraFrame(entityID: String): ByteArray? = if (entityID in liveCameras) MockImages.liveFrame else null

    override fun placeholder(path: String): String = MockImages.forPath(path)

    // MARK: - API surface used by HAConnection

    override suspend fun command(msg: JsonObject): JSON {
        when (msg["type"].string ?: "") {
            "lovelace/config" -> return locked {
                val key = msg["url_path"].string ?: "lovelace"
                dashboards[key] ?: throw HAError.ConfigNotFound()
            }
            "lovelace/dashboards/list" -> return JsonArray(dashboardList)
            "frontend/get_user_data" -> return jsonOf("value" to (sidebar ?: JsonNull))
            "config/entity_registry/list_for_display" -> return jsonOf("entities" to registry)
            // A loaded MA entry when the MA mock is on (the Music screen / onboarding step need it).
            "config_entries/get" -> return if (musicAssistant == null) JsonArray(emptyList())
                else json(listOf(jsonOf("entry_id" to "mock_music_assistant", "domain" to "music_assistant", "state" to "loaded")))
            "history/history_during_period" -> return locked { historyResponse(msg) }
            "recorder/statistics_during_period" -> return locked { statisticsResponse(msg) }
            "logbook/get_events" -> return locked { logbookResponse(msg) }
            // Integration titles (`category: title`) of the common domains, English like a fresh server.
            "frontend/get_translations" -> return jsonOf("resources" to mapOf(
                "light" to "Light", "switch" to "Switch", "sensor" to "Sensor", "binary_sensor" to "Binary sensor",
                "cover" to "Cover", "fan" to "Fan", "lock" to "Lock", "scene" to "Scene", "person" to "Person",
                "climate" to "Climate", "media_player" to "Media player", "weather" to "Weather", "camera" to "Camera",
            ).entries.associate { (d, t) -> "component.$d.title" to t })
            "energy/get_prefs" -> return jsonOf(
                "energy_sources" to listOf(
                    jsonOf("type" to "grid", "stat_energy_from" to GRID_IMPORT, "stat_energy_to" to GRID_EXPORT, "stat_rate" to GRID_POWER),
                    jsonOf("type" to "solar", "stat_energy_from" to SOLAR, "stat_rate" to SOLAR_POWER),
                    jsonOf("type" to "gas", "stat_energy_from" to GAS),
                    jsonOf("type" to "water", "stat_energy_from" to WATER),
                ),
                "device_consumption" to DEVICES.map { jsonOf("stat_consumption" to it.first, "name" to it.second, "stat_rate" to it.first + "_power") },
            )
            "todo/item/list" -> return jsonOf("items" to locked { todoList(msg["entity_id"].string ?: "") })
            "config/area_registry/list" -> return JsonArray(areas)
            // The user behind the first person with a picture (Profile avatar), else a bare "mock".
            "auth/current_user" -> return locked {
                val me = stateMap.keys.sorted().filter { it.startsWith("person.") }.mapNotNull { stateMap[it]["a"] }
                    .firstOrNull { it["entity_picture"] != null }?.get("user_id").string ?: "mock"
                jsonOf("id" to me, "name" to "Demo", "is_admin" to true, "is_owner" to true)
            }
            "config/device_registry/list" -> return JsonArray(devices)
            "config/floor_registry/list" -> return JsonArray(floors)
            "homatic_hello/greeting" -> return locked {
                callLog += "homatic_hello/greeting"
                jsonOf("text" to "Hello from Homatic", "count" to helloCount)
            }
            "frigate/events/get" -> return locked {
                // Two events per Frigate camera named in the request (the profile already checked the cameras).
                callLog += "frigate/events/get"
                // Like the integration: Frigate's JSON as a string (decode_json=False).
                val cams = msg["cameras"].array.orEmpty().mapNotNull { it.string }
                jsonString(JsonArray(cams.flatMap { c ->
                    listOf(
                        jsonOf("id" to "1766400000.1-${c}a", "camera" to c, "label" to "person", "start_time" to 1_766_400_000, "end_time" to 1_766_400_030,
                            "has_clip" to true, "has_snapshot" to true, "retain_indefinitely" to false, "thumbnail" to "AAAA", "data" to jsonOf("top_score" to 0.91)),
                        jsonOf("id" to "1766396400.2-${c}b", "camera" to c, "label" to "car", "start_time" to 1_766_396_400, "end_time" to null,
                            "has_clip" to false, "has_snapshot" to true, "retain_indefinitely" to true),
                        jsonOf("id" to "1766390000.3-other", "camera" to "someone_elses", "label" to "person", "start_time" to 1_766_390_000),
                    )
                }))
            }
            "frigate/event/retain" -> return locked {
                callLog += "frigate/event/retain ${msg["event_id"].string ?: ""} ${msg["retain"].bool ?: false}"
                jsonString(jsonOf("success" to true))
            }
            "frigate/ptz/info" -> return jsonString(jsonOf("name" to (msg["camera"] ?: JsonNull), "features" to listOf("pt", "zoom"), "presets" to listOf("gate", "porch")))
            "scheduler" -> return locked { callLog += "scheduler"; JsonArray(scheduleList) }
            "scheduler/item" -> return locked { scheduleList.firstOrNull { jsonEq(it["schedule_id"], msg["schedule_id"]) } ?: JsonNull }
            "call_service" -> return when (val b = serviceBehavior) {
                ServiceBehavior.Instant -> locked { callService(msg) }
                is ServiceBehavior.Delay -> { delay(b.ms); locked { callService(msg) } }
                ServiceBehavior.Timeout -> {
                    // Logged but never applied: like a request that went out and got no answer.
                    locked { callLog += callLine(msg) + " (timeout)" }
                    delay(6_000)
                    throw HAError.Timeout()
                }
                is ServiceBehavior.ServerError -> {
                    locked { callLog += callLine(msg) + " (error)" }
                    throw HAError.Server(b.message)
                }
            }
            "supervisor/api", "supervisor/ingress/info", "supervisor/ingress/session" -> throw HAError.Server("Nincs supervisor (mock)")
            "config/entity_registry/get_entries" ->
                return JsonObject((musicAssistant?.entityPlayerIDs.orEmpty()).mapValues { jsonOf("unique_id" to it.value) })
            else -> return JsonNull
        }
    }

    override fun subscribe(msg: JsonObject, handler: (JSON) -> Unit): Int = locked {
        val id = nextID++
        when (msg["type"].string) {
            "subscribe_entities" -> {
                entityHandlers[id] = handler
                handler(jsonOf("a" to JsonObject(stateMap)))
            }
            "render_template" -> {
                val t = msg["template"].string ?: ""
                val entity = msg["variables"]["entity"].string
                templateSubs[id] = TemplateSub(t, entity, handler)
                handler(jsonOf("result" to render(t, entity)))
            }
            "subscribe_events" -> eventHandlers[id] = (msg["event_type"].string ?: "*") to handler
            // Like HA: the current forecast right after subscribing.
            "weather/subscribe_forecast" -> {
                val type = msg["forecast_type"].string ?: "daily"
                handler(jsonOf("type" to type, "forecast" to forecast(msg["entity_id"].string ?: "", type)))
            }
            else -> Unit
        }
        id
    }

    override fun unsubscribe(id: Int) = locked {
        entityHandlers.remove(id); templateSubs.remove(id); eventHandlers.remove(id); Unit
    }

    /** A reconnect: the server forgets every subscription of the old socket. */
    override fun dropSubscriptions() = locked { entityHandlers.clear(); eventHandlers.clear(); templateSubs.clear() }

    /** Live `subscribe_events` subscriptions for `type` (tests: released on unmount, re-made after a reconnect). */
    fun eventSubscriptionCount(type: String): Int = locked { eventHandlers.values.count { it.first == type } }

    /** Sends an HA event to its subscribers, shaped like the real one. */
    fun fire(event: String, data: JSON) = locked {
        val ev = jsonOf("event_type" to event, "data" to data, "origin" to "LOCAL", "time_fired" to isoSeconds(Clock.now()))
        for ((type, h) in eventHandlers.values.toList()) if (type == event || type == "*") h(ev)
    }

    /** `HARest` in mock mode: `POST /api/<path>`. */
    fun rest(method: String, path: String, body: JSON): JSON = locked {
        callLog += "$method $path ${body["entity_id"].string ?: ""}"
        when (method to path) {
            "POST" to "homatic_hello/wave" -> {
                helloCount += 1
                fire("homatic_hello_updated", jsonOf("count" to helloCount))
                jsonOf("count" to helloCount)
            }
            "POST" to "scheduler/edit" -> {
                val i = scheduleList.indexOfFirst { jsonEq(it["schedule_id"], body["schedule_id"]) }
                if (i < 0) throw HAError.Server("400: Bad Request")
                val o = scheduleList[i].obj.orEmpty().toMutableMap()
                for ((k, v) in body.obj.orEmpty()) if (k != "schedule_id") o[k] = v
                // like the real schema: dates left out are cleared
                for (k in listOf("start_date", "end_date")) if (body[k] == null) o[k] = JsonNull
                scheduleList = scheduleList.toMutableList().also { it[i] = JsonObject(o) }
                callLog += "scheduler/edit ${body["schedule_id"].string ?: ""} ${slotSummary(o["timeslots"])}"
                fire("scheduler_updated", JsonObject(emptyMap()))
                jsonOf("success" to true)
            }
            else -> throw HAError.Server("404: Not Found")
        }
    }

    /** Replaces the fake schedules (`fixtures/scheduler/schedules.json` by default) and adds or updates their switches. */
    fun loadSchedules(list: List<JSON>? = null) {
        val schedules = list ?: loadFixture("scheduler/schedules").array.orEmpty()
        val add = HashMap<String, JSON>()
        locked {
            scheduleList = schedules
            for (sch in schedules) {
                val id = sch["entity_id"].string ?: continue
                val cur = (stateMap[id].obj ?: mapOf("a" to jsonOf("icon" to "mdi:calendar-clock", "friendly_name" to "Scheduler ${sch["name"].string ?: id}"))).toMutableMap()
                cur["s"] = JsonPrimitive(if (sch["enabled"].bool == false) "off" else "on")
                add[id] = JsonObject(cur)
            }
        }
        replaceStates(states + add)
    }

    /** "00:00-06:00 21.5, …" (test log of an edit). */
    private fun slotSummary(slots: JSON?): String = slots.array.orEmpty().joinToString(", ") { t ->
        val v = t["actions"][0]["service_data"].obj?.values?.firstOrNull().string ?: "-"
        "${t["start"].string?.take(5) ?: ""}-${t["stop"].string?.take(5) ?: ""} $v"
    }

    /** The scheduler's switches: turning one on/off flips its schedule's `enabled`, like the integration does. */
    private fun syncSchedules(domain: String, service: String, ids: List<String>) {
        if (domain != "switch" && domain != "homeassistant") return
        if (service !in listOf("turn_on", "turn_off", "toggle")) return
        var changed = false
        scheduleList = scheduleList.map { sch ->
            val e = sch["entity_id"].string
            val o = sch.obj
            if (e == null || e !in ids || o == null) return@map sch
            val on = if (service == "toggle") !(o["enabled"].bool ?: true) else service == "turn_on"
            changed = true
            JsonObject(o + ("enabled" to JsonPrimitive(on)))
        }
        if (changed) fire("scheduler_updated", JsonObject(emptyMap()))
    }

    /** Swaps the whole state set (catalog variant picker): full adds for the new ones, removals for the rest. */
    fun replaceStates(new: Map<String, JSON>) = locked {
        val n = normalize(new)
        val removed = stateMap.keys - n.keys
        stateMap.clear(); stateMap.putAll(n)
        val ev = LinkedHashMap<String, JSON>().apply {
            put("a", JsonObject(n))
            if (removed.isNotEmpty()) put("r", JsonArray(removed.sorted().map { JsonPrimitive(it) }))
        }
        entityHandlers.values.toList().forEach { it(JsonObject(ev)) }
        rerenderTemplates()
    }

    // MARK: - Services

    private fun callService(msg: JsonObject): JSON {
        var (domain, service, ids, data) = parseCall(msg)
        callLog += callLine(msg)
        try {
            val ctx = jsonOf("id" to "mock")
            if (domain == "calendar" && service == "get_events") {
                return jsonOf("context" to ctx, "response" to ids.associateWith { jsonOf("events" to events(it)) })
            }
            if (domain == "todo" && service == "get_items" && msg["return_response"].bool == true) {
                return jsonOf("context" to ctx, "response" to ids.associateWith { jsonOf("items" to todoList(it)) })
            }
            if (domain == "todo" && ids.isNotEmpty()) {
                val id = ids.first()
                val list = todoList(id).toMutableList()
                if (service == "add_item" && data["item"].string != null) {
                    list += jsonOf("uid" to "mock-${list.size + 1}", "summary" to data["item"].string, "status" to "needs_action")
                } else if (service == "update_item") {
                    val uid = data["item"].string
                    val i = list.indexOfFirst { it["uid"].string == uid }
                    if (uid != null && i >= 0) {
                        val o = list[i].obj.orEmpty().toMutableMap()
                        data["status"]?.let { o["status"] = it }
                        list[i] = JsonObject(o)
                    }
                }
                todoItems[id] = list
                data = mapOf("open" to json(list.count { it["status"].string != "completed" }))
            }
            // Grouping touches every member, not just the target.
            var groups: Map<String, JSON> = emptyMap()
            if (domain == "media_player" && (service == "join" || service == "unjoin")) {
                groups = groupChange(service, ids, data)
                ids = groups.keys.sorted()
            }

            val diffs = LinkedHashMap<String, JSON>()
            for (id in ids) {
                val cur = stateMap[id] ?: continue
                val oldState = cur["s"].string ?: "unknown"
                val oldAttrs = cur["a"].obj ?: emptyMap()
                var (s, a) = apply(service, domain, id, oldState, oldAttrs, data)
                // Like HA: a light turned back on without a brightness comes back at its last one, not full.
                if (id.startsWith("light.")) {
                    oldAttrs["brightness"]?.let { if (!it.isNull) lastBrightness[id] = it }
                    if (oldState != "on" && s == "on" && data["brightness"] == null && data["brightness_pct"] == null) {
                        lastBrightness[id]?.let { a = a + ("brightness" to it) }
                    }
                }
                groups[id]?.let { g -> s = oldState; a = oldAttrs + ("group_members" to g) }
                if (s == oldState && mapEq(a, oldAttrs)) continue
                val now = json(swiftRound(Clock.nowMillis() / 1000.0))
                val plus = LinkedHashMap<String, JSON>().apply { put("lu", now) }
                if (s != oldState) { plus["s"] = JsonPrimitive(s); plus["lc"] = now }
                val changed = a.filter { (k, v) -> !jsonEq(oldAttrs[k], v) }
                if (changed.isNotEmpty()) plus["a"] = JsonObject(changed)
                val diff = LinkedHashMap<String, JSON>().apply { put("+", JsonObject(plus)) }
                val gone = oldAttrs.keys.filter { it !in a }.sorted()
                if (gone.isNotEmpty()) diff["-"] = jsonOf("a" to gone)
                diffs[id] = JsonObject(diff)
                val o = cur.obj.orEmpty().toMutableMap()
                o["s"] = JsonPrimitive(s); o["a"] = JsonObject(a); o["lu"] = now
                if (s != oldState) o["lc"] = now
                stateMap[id] = JsonObject(o)
            }
            if (diffs.isNotEmpty()) {
                entityHandlers.values.toList().forEach { it(jsonOf("c" to JsonObject(diffs))) }
                rerenderTemplates()
            }
            return jsonOf("context" to ctx, "response" to JsonNull)
        } finally {
            syncSchedules(domain, service, ids)
        }
    }

    /** `media_player.join` / `unjoin` → the new `group_members` (leader first) of every player involved. */
    private fun groupChange(service: String, ids: List<String>, data: Map<String, JSON>): Map<String, JSON> {
        fun members(id: String) = stateMap[id]["a"]["group_members"].array.orEmpty().mapNotNull { it.string }
        val out = LinkedHashMap<String, List<String>>()
        fun leave(x: String) {
            val g = out[x] ?: members(x)
            if (g.size <= 1 || x !in g) return
            val rest = g.filter { it != x }
            for (m in rest) out[m] = if (rest.size > 1) rest else emptyList()
            out[x] = emptyList()
        }
        if (service == "unjoin") {
            ids.forEach(::leave)
        } else if (ids.isNotEmpty()) {
            val leader = ids.first()
            val add = data["group_members"].array.orEmpty().mapNotNull { it.string }.filter { it != leader }
            add.forEach(::leave)
            var g = out[leader] ?: members(leader)
            if (g.size < 2) g = listOf(leader)
            g = g + add.filter { it !in g }
            for (m in g) out[m] = g
        }
        return out.mapValues { (_, v) -> JsonArray(v.map { JsonPrimitive(it) }) }
    }

    // MARK: - Music Assistant API

    /** What `MAClient` answers with in the catalog instead of the ingress socket. */
    data class MusicAssistantMock(
        val providers: List<JSON> = emptyList(),
        val players: List<JSON> = emptyList(),
        /** HA entity → MA player id (registry `unique_id`). */
        val entityPlayerIDs: Map<String, String> = emptyMap(),
        /** `music/<plural>/library_items` by plural ("albums"). */
        val library: Map<String, List<JSON>> = emptyMap(),
        val recommendations: List<JSON> = emptyList(),
        /** Album / playlist tracks by item id. */
        val tracks: Map<String, List<JSON>> = emptyMap(),
        /** `providers/icon` data URIs by provider domain. */
        val icons: Map<String, String> = emptyMap(),
        /** `music/browse` by path. */
        val browse: Map<String, List<JSON>> = emptyMap(),
        val search: JSON = JsonObject(emptyMap()),
    )

    fun maCommand(command: String, args: Map<String, JSON>): JSON {
        val ma = musicAssistant ?: throw HAError.Server("Nincs Music Assistant (mock)")
        return when (command) {
            "providers" -> JsonArray(ma.providers)
            "players/all" -> JsonArray(ma.players)
            "music/recommendations" -> JsonArray(ma.recommendations)
            "music/browse" -> JsonArray(ma.browse[args["path"].string ?: ""].orEmpty())
            "music/recommendations/items" ->
                JsonArray(inProviders(ma.browse["recommendations://${args["item_id"].string ?: ""}"].orEmpty(), args["providers"]))
            "music/search" -> ma.search
            "providers/icon" -> ma.icons[args["provider"].string ?: ""]?.let { JsonPrimitive(it) } ?: JsonNull
            "music/albums/album_tracks", "music/playlists/playlist_tracks" -> JsonArray(ma.tracks[args["item_id"].string ?: ""].orEmpty())
            else -> {
                if (!command.startsWith("music/") || !command.endsWith("/library_items")) return JsonArray(emptyList())
                var list = ma.library[command.split("/")[1]].orEmpty()
                if (args["favorite"].bool == true) list = list.filter { it["favorite"].bool == true }
                list = inProviders(list, args["provider"])
                val limit = args["limit"].int ?: 50
                val offset = args["offset"].int ?: 0
                JsonArray(list.drop(offset).take(limit))
            }
        }
    }

    /** MA's source filter: a provider instance id or a list of them; null keeps everything. */
    private fun inProviders(list: List<JSON>, filter: JSON?): List<JSON> {
        if (filter == null) return list
        val ids = (filter.array?.mapNotNull { it.string } ?: filter.string?.let { listOf(it) } ?: emptyList()).toSet()
        return list.filter { it["provider_mappings"].array.orEmpty().any { m -> (m["provider_instance"].string ?: "") in ids } }
    }

    private data class Call(val domain: String, val service: String, val ids: List<String>, val data: Map<String, JSON>)

    private fun parseCall(msg: JSON): Call {
        val data = msg["service_data"].obj.orEmpty().toMutableMap()
        val target = msg["target"]["entity_id"] ?: data.remove("entity_id")
        val ids = target.array?.mapNotNull { it.string } ?: target.string?.let { listOf(it) } ?: emptyList()
        return Call(msg["domain"].string ?: "", msg["service"].string ?: "", ids, data)
    }

    /** "light.toggle light.nappali brightness=80": one row of the catalog's call log. */
    private fun callLine(msg: JSON): String {
        val (domain, service, ids, data) = parseCall(msg)
        val args = if (data.isEmpty()) "" else " " + data.keys.sorted().joinToString(" ") { "$it=${data[it].displayString}" }
        return "$domain.$service ${ids.joinToString(",")}$args"
    }

    // MARK: - Templates

    private fun rerenderTemplates() {
        for (t in templateSubs.values.toList()) t.handler(jsonOf("result" to render(t.template, t.entity)))
    }

    /**
     * Listed result, else `{{ states('x') }}` / `{{ state_attr('x', 'a') }}` / `{{ is_state('x', 'v') }}` substituted,
     * else the raw template text (visibly "not rendered", never blank).
     */
    fun render(template: String, entity: String? = null): JSON = locked {
        if (entity != null) templates["$entity|$template"]?.let { return@locked it }
        templates[template]?.let { return@locked it }
        if (template.contains("{%")) return@locked JsonPrimitive(template)
        val out = StringBuilder(template)
        for (m in EXPR.findAll(template).toList().reversed()) {
            val v = evaluate(m.groupValues[1]) ?: return@locked JsonPrimitive(template)
            out.replace(m.range.first, m.range.last + 1, v)
        }
        JsonPrimitive(out.toString())
    }

    private fun evaluate(e: String): String? {
        val m = CALL.matchEntire(e) ?: return null
        val args = m.groupValues[2].split(",").filter { it.isNotEmpty() }.map { it.trim().trim('\'', '"') }
        val id = args.firstOrNull() ?: return null
        val st = stateMap[id]
        return when (m.groupValues[1]) {
            "states" -> st["s"].string ?: "unknown"
            "state_attr" -> if (args.size > 1) (st["a"][args[1]]?.displayString ?: "None") else null
            else -> if (args.size > 1) (if (st["s"].string == args[1]) "True" else "False") else null
        }
    }

    // MARK: - To-do, calendar

    /** A few to-do items for lists the fixture doesn't define. */
    private fun todoList(id: String): List<JSON> = todoItems[id] ?: listOf(
        jsonOf("uid" to "1", "summary" to "Tej", "status" to "needs_action"),
        jsonOf("uid" to "2", "summary" to "Kenyér", "status" to "needs_action", "due" to dayString(1)),
        jsonOf("uid" to "3", "summary" to "Mosogatószer", "status" to "needs_action"),
        jsonOf("uid" to "4", "summary" to "Tojás", "status" to "completed"),
    )

    // MARK: - History / statistics / logbook (recorded or generated)

    private fun historyResponse(msg: JSON): JSON {
        val end = date(msg["end_time"]) ?: Clock.now()
        val start = date(msg["start_time"]) ?: end.minusSeconds(86_400)
        val withAttrs = msg["no_attributes"].bool == false
        val out = LinkedHashMap<String, JSON>()
        for (id in msg["entity_ids"].array.orEmpty().mapNotNull { it.string }) {
            val rec = history[id]
            if (rec != null && rec.isNotEmpty() && (!withAttrs || rec.first()["a"] != null)) {
                val s = secs(start); val e = secs(end)
                val before = rec.lastOrNull { (it["lu"].double ?: 0.0) <= s }
                val pts = rec.filter { val t = it["lu"].double ?: 0.0; t > s && t <= e }.toMutableList()
                before?.obj?.let { b -> pts.add(0, JsonObject(b + ("lu" to json(s)))) }
                out[id] = JsonArray(pts)
            } else {
                generatedHistory(id, start, end, withAttrs)?.let { out[id] = JsonArray(it) }
            }
        }
        return JsonObject(out)
    }

    /** Grid-aligned (absolute time) so the same window always yields the same points. */
    private fun generatedHistory(id: String, start: Instant, end: Instant, attributes: Boolean): List<JSON>? {
        val cur = stateMap[id] ?: return null
        val state = cur["s"].string ?: "unknown"
        val s = secs(start); val e = secs(end)
        val span = e - s
        if (id.startsWith("climate.") || id.startsWith("water_heater.")) {
            val step = max(600.0, floor(span / 144 / 600) * 600)
            val baseT = cur["a"]["current_temperature"].double ?: 21.0
            var t = floor(s / step) * step
            val pts = ArrayList<JSON>()
            while (t <= e) {
                val measured = wave(id, baseT, t)
                val hour = Instant.ofEpochMilli(floor(t * 1000).toLong()).atZone(zone).hour
                val target = if (hour in 6 until 22) 21.5 else 19.0
                val action = if (measured < target - 0.2) "heating" else "idle"
                val p = linkedMapOf<String, JSON>("s" to JsonPrimitive("heat"), "lu" to json(max(t, s)))
                if (attributes) p["a"] = jsonOf("current_temperature" to measured, "temperature" to target, "hvac_action" to action)
                pts += JsonObject(p)
                t += step
            }
            return pts
        }
        if (id.startsWith("humidifier.") && state != "unavailable") {
            val step = max(600.0, floor(span / 144 / 600) * 600)
            val baseH = cur["a"]["current_humidity"].double ?: 45.0
            val target = cur["a"]["humidity"].double ?: 50.0
            var t = floor(s / step) * step
            val pts = ArrayList<JSON>()
            while (t <= e) {
                val measured = wave(id, baseH, t)
                val p = linkedMapOf<String, JSON>("s" to JsonPrimitive(state), "lu" to json(max(t, s)))
                if (attributes) {
                    p["a"] = jsonOf("current_humidity" to measured, "humidity" to target,
                        "action" to if (state == "on" && measured < target - 1) "humidifying" else "idle")
                }
                pts += JsonObject(p)
                t += step
            }
            return pts
        }
        swiftDouble(state)?.let { base ->
            val step = max(300.0, floor(span / 200 / 300) * 300)
            var t = floor(s / step) * step
            val pts = ArrayList<JSON>()
            while (t <= e) {
                pts += jsonOf("s" to numberString(wave(id, base, t)), "lu" to max(t, s))
                t += step
            }
            return pts
        }
        // Discrete: flips between the state and its opposite on an entity-specific rhythm.
        val other = opposite(state) ?: state
        val period = 3600 * (2 + 5 * seed(id))
        var t = floor(s / period) * period
        val pts = ArrayList<JSON>()
        while (t <= e) {
            val k = swiftRound(t / period).toInt()
            val v = if (k % 3 == 0) other else state
            if (pts.lastOrNull()["s"].string != v) pts += jsonOf("s" to v, "lu" to max(t, s))
            t += period
        }
        if (pts.lastOrNull()["s"].string != state) pts += jsonOf("s" to state, "lu" to e - 1800)
        return pts
    }

    private fun statisticsResponse(msg: JSON): JSON {
        val end = date(msg["end_time"]) ?: Clock.now()
        val start = date(msg["start_time"]) ?: return JsonObject(emptyMap())
        val period = msg["period"].string ?: "hour"
        val unit = when (period) { "5minute", "hour" -> ChronoUnit.HOURS; "day" -> ChronoUnit.DAYS; "week" -> ChronoUnit.WEEKS; else -> ChronoUnit.MONTHS }
        val out = LinkedHashMap<String, JSON>()
        for (id in msg["statistic_ids"].array.orEmpty().mapNotNull { it.string }) {
            val st = stateMap[id]
            val a = st["a"]
            val counter = (a["state_class"].string ?: "") in listOf("total", "total_increasing")
                || (a["unit_of_measurement"].string ?: "") in listOf("kWh", "Wh", "m³", "L")
                || id == GRID_IMPORT || id == GRID_EXPORT || energyRate(id, 0.0, zone) != null
            val base = st["s"].double ?: 20.0
            var t = periodStart(start, unit)
            val rows = ArrayList<JSON>()
            var sum = 0.0
            while (t < end) {
                val next = if (period == "5minute") t.plusSeconds(300) else t.atZone(zone).plus(1, unit).toInstant()
                val ts = secs(t)
                val row = linkedMapOf<String, JSON>("start" to json(ts * 1000), "end" to json(secs(next) * 1000))
                if (energyRate(id, ts, zone) != null) {
                    // Sum of the hourly rates across the bar (day / month bars add up their hours).
                    var change = 0.0
                    var h = ts
                    while (h < secs(next)) { change += energyRate(id, h, zone) ?: 0.0; h += 3600 }
                    change = swiftRound(change * 100) / 100
                    sum += change
                    row["change"] = json(change); row["sum"] = json(sum); row["state"] = json(sum)
                } else if (counter) {
                    val hours = (secs(next) - secs(t)) / 3600
                    val rate = if (id == GRID_EXPORT) 0.25 else 0.4 + 0.3 * seed(id)
                    val change = swiftRound(rate * hours * (1 + 0.5 * sin(ts / 30000 + seed(id) * 6)) * 100) / 100
                    sum += change
                    row["change"] = json(change); row["sum"] = json(sum); row["state"] = json(sum)
                } else {
                    val mean = wave(id, base, ts)
                    val spread = max(abs(base) * 0.05, 0.3)
                    row["mean"] = json(mean)
                    row["min"] = json(swiftRound((mean - spread) * 10) / 10)
                    row["max"] = json(swiftRound((mean + spread) * 10) / 10)
                }
                rows += JsonObject(row)
                t = next
            }
            out[id] = JsonArray(rows)
        }
        return JsonObject(out)
    }

    private fun periodStart(t: Instant, unit: ChronoUnit): Instant {
        val z = t.atZone(zone)
        return when (unit) {
            ChronoUnit.HOURS -> z.truncatedTo(ChronoUnit.HOURS)
            ChronoUnit.DAYS -> z.toLocalDate().atStartOfDay(zone)
            ChronoUnit.WEEKS -> z.toLocalDate().with(TemporalAdjusters.previousOrSame(WeekFields.of(Locale.getDefault()).firstDayOfWeek)).atStartOfDay(zone)
            else -> z.toLocalDate().withDayOfMonth(1).atStartOfDay(zone)
        }.toInstant()
    }

    /** The generated history's changes, newest last; some caused by a person, some by an automation. */
    private fun logbookResponse(msg: JSON): JSON {
        val end = date(msg["end_time"]) ?: Clock.now()
        val start = date(msg["start_time"]) ?: end.minusSeconds(48 * 3600)
        val person = stateMap.keys.sorted().firstOrNull { it.startsWith("person.") }?.let { stateMap[it]["a"]["user_id"].string }
        val out = ArrayList<JSON>()
        for (id in msg["entity_ids"].array.orEmpty().mapNotNull { it.string }) {
            val pts = generatedHistory(id, start, end, false).orEmpty()
            for ((i, p) in pts.withIndex()) {
                if (i == 0) continue
                val row = linkedMapOf("when" to (p["lu"] ?: JsonNull), "state" to (p["s"] ?: JsonNull), "entity_id" to JsonPrimitive(id))
                if (i % 2 == 0) {
                    row["context_event_type"] = JsonPrimitive("automation_triggered")
                    row["context_domain"] = JsonPrimitive("automation")
                    row["context_entity_id"] = JsonPrimitive("automation.esti_vilagitas")
                    row["context_entity_id_name"] = JsonPrimitive("Esti világítás")
                } else if (person != null) {
                    row["context_user_id"] = JsonPrimitive(person)
                }
                out += JsonObject(row)
            }
        }
        return JsonArray(out)
    }

    // MARK: - Fixtures and static helpers

    companion object {
        const val GRID_IMPORT = "sensor.mock_grid_import"
        const val GRID_EXPORT = "sensor.mock_grid_export"
        const val SOLAR = "sensor.mock_solar"
        /** Power sensors (`stat_rate`) of the grid / solar sources; devices' are their energy id + `_power`. */
        const val GRID_POWER = "sensor.mock_grid_power"
        const val SOLAR_POWER = "sensor.mock_solar_power"
        const val GAS = "sensor.mock_gas"
        const val WATER = "sensor.mock_water"
        val DEVICES = listOf("sensor.mock_device_washer" to "Mosógép", "sensor.mock_device_fridge" to "Hűtő", "sensor.mock_device_tv" to "TV")

        private val EXPR = Regex("""\{\{\s*(.*?)\s*\}\}""")
        private val CALL = Regex("""^(states|state_attr|is_state)\((.*)\)$""")
        private val ON_STATES = setOf("on", "open", "opening", "unlocked", "playing", "home", "heat", "cool", "auto")

        private val zone: ZoneId get() = ZoneId.systemDefault()

        /**
         * Where `loadFixture` reads from. Fixtures hold real home state and never ship: tests point this at the iOS source
         * tree's `fixtures/` (`homatic.fixtures` system property), the debug app at a folder in its private storage
         * (`adb push`ed there).
         */
        @Volatile var fixturesDirectory: File? = System.getProperty("homatic.fixtures")?.let(::File)

        fun fixtureNames(): List<String> =
            fixturesDirectory?.listFiles().orEmpty().map { it.name }.filter { it.endsWith(".json") }.map { it.dropLast(5) }.sorted()

        fun loadFixture(name: String): JSON =
            parseJson((File(fixturesDirectory ?: error("MockBackend.fixturesDirectory not set"), "$name.json")).readText())

        /** Missing lc / lu → an hour ago, so "last changed" texts are stable. */
        private fun normalize(states: Map<String, JSON>): Map<String, JSON> {
            val hourAgo = json(swiftRound(Clock.nowMillis() / 1000.0 - 3600))
            return states.mapValues { (_, s) ->
                val o = s.obj.orEmpty().toMutableMap()
                if (o["s"] == null) o["s"] = JsonPrimitive("unknown")
                if (o["a"] == null) o["a"] = JsonObject(emptyMap())
                if (o["lc"] == null) o["lc"] = hourAgo
                if (o["lu"] == null) o["lu"] = o["lc"]!!
                JsonObject(o)
            }
        }

        fun fromFile(file: File, fixturesDir: File? = fixturesDirectory): MockBackend = fromText(file.readText(), fixturesDir)
        fun fromText(text: String, fixturesDir: File? = fixturesDirectory): MockBackend = fromFixture(parseJson(text), fixturesDir)

        /**
         * Timestamps move by (now - captured_at), so the snapshot looks as fresh as when it was taken. A fixture on its
         * own clock (plugin gallery: the stories' `now`) pins [Clock], like `HA_NOW`.
         */
        fun fromFixture(fixture: JSON, fixturesDir: File? = fixturesDirectory): MockBackend {
            fixture["now"].string?.let { s -> parseInstant(s)?.let { Clock.pinned = it } }
            val nowSecs = Clock.nowMillis() / 1000.0
            val shift = nowSecs - (fixture["captured_at"].double ?: nowSecs)
            fun moved(j: JSON?): JSON? = j.double?.let { json(swiftRound(it + shift)) }
            val states = LinkedHashMap<String, JSON>()
            for ((id, s) in fixture["states"].obj.orEmpty()) {
                val o = s.obj.orEmpty().toMutableMap()
                moved(o["lc"])?.let { o["lc"] = it } ?: o.remove("lc")
                moved(o["lu"])?.let { o["lu"] = it } ?: o.remove("lu")
                // Server-relative pictures (camera proxy, person photos) can't load offline.
                val a = o["a"].obj
                if (a != null && a["entity_picture"].string?.startsWith("/") == true) {
                    o["a"] = JsonObject(a + ("entity_picture" to JsonPrimitive(MockImages.placeholder)))
                }
                states[id] = JsonObject(o)
            }
            val history = LinkedHashMap<String, List<JSON>>()
            for ((id, pts) in fixture["history"].obj.orEmpty()) {
                history[id] = pts.array.orEmpty().map { p ->
                    val o = p.obj.orEmpty().toMutableMap()
                    moved(o["lu"])?.let { o["lu"] = it } ?: o.remove("lu")
                    JsonObject(o)
                }
            }
            val mock = MockBackend(
                states, fixture["dashboards"].obj.orEmpty(), fixture["dashboard_list"].array, fixture["sidebar"],
                fixture["registry"].array.orEmpty(), fixture["templates"].obj.orEmpty(), history, fixture["areas"].array.orEmpty(),
            )
            mock.floors = fixture["floors"].array.orEmpty()
            // Plugin gallery (homatic-plugins registry/app-gallery.mjs): a registry next to the fixture, preinstalled.
            fixture["plugin_registry"].string?.let { dir -> mock.pluginRegistry = File(fixturesDir, dir) }
            mock.pluginsPreinstall = fixture["plugins_preinstall"].string?.let { listOf(it) } ?: fixture["plugins_preinstall"].array?.mapNotNull { it.string }
            return mock
        }

        /** `fixtures/plugins/registry/<scenario>` (the signed test vectors from homatic-plugins). */
        fun pluginRegistry(scenario: String): File = File(fixturesDirectory, "plugins/registry/$scenario")

        /** Offline stand-in for a server picture ([MockImages.forPath]). */
        fun placeholderFor(path: String): String = MockImages.forPath(path)

        fun jsonString(j: JSON): JSON = JsonPrimitive(j.toString())

        /** Roughly what HA would do to the state: enough for controls to visibly react. */
        fun apply(service: String, domain: String, id: String, state: String, attrs: Map<String, JSON>, data: Map<String, JSON>): Pair<String, Map<String, JSON>> {
            val dom = id.substringBefore('.')
            var s = state
            val a = attrs.toMutableMap()
            fun turnOn() {
                when (dom) {
                    "cover" -> { s = "open"; a["current_position"] = json(100) }
                    "lock" -> s = "unlocked"
                    "media_player" -> s = "playing"
                    "climate" -> s = "heat"
                    else -> s = "on"
                }
                if (dom == "light") {
                    val pct = data["brightness_pct"].double
                    val b = data["brightness"]
                    if (pct != null) a["brightness"] = json(swiftRound(pct * 2.55))
                    else if (b != null) a["brightness"] = b
                    else if (a["brightness"] == null || a["brightness"].isNull) a["brightness"] = json(255)
                    data["color_temp_kelvin"]?.let { k ->
                        val (r, g, b) = LightColor.kelvinRgb(k.double ?: 4000.0)
                        a["color_mode"] = json("color_temp"); a["color_temp_kelvin"] = k; a["rgb_color"] = json(listOf(r, g, b))
                    }
                    val hs = data["hs_color"].array?.mapNotNull { it.double }
                    if (hs != null && hs.size == 2) {
                        val (r, g, b) = LightColor.hsRgb(hs[0], hs[1])
                        a["color_mode"] = json("hs"); a["hs_color"] = data["hs_color"]!!; a.remove("color_temp_kelvin"); a["rgb_color"] = json(listOf(r, g, b))
                    }
                }
            }
            fun turnOff() {
                when (dom) {
                    "cover" -> { s = "closed"; a["current_position"] = json(0) }
                    "lock" -> s = "locked"
                    "media_player" -> s = "paused"
                    else -> s = "off"
                }
                if (dom == "light") a.remove("brightness")
            }
            when (service) {
                "turn_on", "open_cover", "unlock", "open", "media_play" -> turnOn()
                "turn_off", "close_cover", "lock", "media_pause" -> turnOff()
                "toggle", "media_play_pause" -> if (state in ON_STATES) turnOff() else turnOn()
                "set_cover_position" -> {
                    val p = data["position"].double ?: 0.0
                    a["current_position"] = json(p); s = if (p > 0) "open" else "closed"
                }
                "volume_set" -> a["volume_level"] = data["volume_level"] ?: json(0)
                "volume_mute" -> a["is_volume_muted"] = data["is_volume_muted"] ?: JsonPrimitive(false)
                "set_temperature" -> data["temperature"]?.let { a["temperature"] = it }
                "set_hvac_mode" -> data["hvac_mode"].string?.let { s = it }
                "set_preset_mode" -> data["preset_mode"]?.let { a["preset_mode"] = it }
                "select_option" -> data["option"].string?.let { s = it }
                "set_value" -> data["value"].string?.let { s = it }
                "press" -> s = isoSeconds(Clock.now())
                "alarm_arm_home", "alarm_arm_away", "alarm_arm_night", "alarm_arm_vacation", "alarm_arm_custom_bypass" ->
                    s = "armed_" + service.removePrefix("alarm_arm_")
                "alarm_disarm" -> s = "disarmed"
                "set_humidity" -> data["humidity"]?.let { a["humidity"] = it }
                "add_item", "update_item" -> data["open"].double?.let { s = it.toInt().toString() }
                else -> Unit
            }
            return s to a
        }

        // MARK: Generators (also checked against homatic-sdk `test/fixtures/mock-parity.json`)

        /** Stable per-entity number in 0…1 (phase, amplitude, rhythm). */
        fun seed(id: String): Double {
            var h = 1469598103934665603UL
            for (b in id.toByteArray(Charsets.UTF_8)) h = (h xor b.toUByte().toULong()) * 1099511628211UL
            return (h % 10_000UL).toDouble() / 10_000
        }

        /** Smooth daily wave around the current value. */
        fun wave(id: String, base: Double, t: Double): Double {
            val k = seed(id)
            val amp = max(abs(base) * 0.12, 0.8)
            val v = base + amp * sin(2 * PI * (t / 86400 + k)) + amp * 0.35 * sin(2 * PI * (t / 9000 + k * 3))
            return swiftRound(v * 10) / 10
        }

        /**
         * The energy mocks' hourly rate at `ts` (solar follows the sun, the rest a gentle daily rhythm); null for other ids.
         * The parity test against the SDK uses UTC there.
         */
        fun energyRate(id: String, ts: Double, zone: ZoneId = ZoneId.systemDefault()): Double? {
            val hour = Instant.ofEpochMilli(floor(ts * 1000).toLong()).atZone(zone).hour.toDouble()
            val sun = max(0.0, sin(PI * (hour - 6.5) / 11))
            return when (id) {
                SOLAR -> sun * 1.6
                // Export only while the sun shines: part of the solar production.
                GRID_EXPORT -> sun * 0.6
                GAS -> 0.08 + (if (hour < 7 || hour > 20) 0.12 else 0.04)
                WATER -> if (hour in 7.0..9.0 || hour in 18.0..21.0) 22.0 else 3.0
                DEVICES[0].first -> if (hour in 10.0..12.0) 0.7 else 0.0
                DEVICES[1].first -> 0.06
                DEVICES[2].first -> if (hour in 19.0..23.0) 0.12 else 0.005
                else -> null
            }
        }

        /** A deterministic forecast: daily (7), hourly (24) or twice-daily (14) entries from now, around the entity's temperature. */
        fun forecast(id: String, type: String): List<JSON> {
            val now = Clock.now()
            val step = if (type == "hourly") 3600.0 else if (type == "twice_daily") 43200.0 else 86400.0
            val count = if (type == "hourly") 24 else if (type == "twice_daily") 14 else 7
            val start = if (type == "hourly") floor(secs(now) / 3600) * 3600
                else secs(now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant())
            val conditions = listOf("sunny", "partlycloudy", "cloudy", "rainy", "partlycloudy", "sunny", "snowy")
            return (0 until count).map { i ->
                val t = start + i * step
                val k = seed(id + i.toString())
                val o = linkedMapOf<String, JSON>(
                    "datetime" to JsonPrimitive(isoSeconds(Instant.ofEpochSecond(t.toLong()))),
                    "condition" to JsonPrimitive(conditions[(k * 7).toInt() % 7]),
                    "temperature" to json(wave(id, 8.0, t)),
                    "precipitation_probability" to json(swiftRound(k * 80)),
                    "precipitation" to json(swiftRound(k * 40) / 10),
                    "wind_speed" to json(swiftRound(5 + k * 20)), "humidity" to json(swiftRound(50 + k * 40)),
                )
                if (type != "hourly") o["templow"] = json(wave(id, 2.0, t + 3600 * 5))
                if (type == "twice_daily") o["is_daytime"] = JsonPrimitive(i % 2 == 0)
                JsonObject(o)
            }
        }

        private fun opposite(s: String): String? {
            val pairs = listOf("on" to "off", "open" to "closed", "locked" to "unlocked", "playing" to "paused", "home" to "not_home", "heat" to "off", "detected" to "clear")
            for ((a, b) in pairs) { if (s == a) return b; if (s == b) return a }
            return null
        }

        private fun events(@Suppress("UNUSED_PARAMETER") calendar: String): List<JSON> {
            val day = secs(Clock.now().atZone(zone).toLocalDate().atStartOfDay(zone).toInstant())
            fun at(d: Int, h: Double): JSON = JsonPrimitive(isoSeconds(Instant.ofEpochMilli(((day + d * 86400.0 + h * 3600) * 1000).toLong())))
            return listOf(
                jsonOf("summary" to "Edzés", "start" to at(0, 18.0), "end" to at(0, 19.5), "location" to "Sportcsarnok"),
                jsonOf("summary" to "Szemétszállítás", "start" to at(1, 7.0), "end" to at(1, 7.5)),
                jsonOf("summary" to "Anna születésnapja", "start" to dayString(2), "end" to dayString(3)),
                jsonOf("summary" to "Fogorvos", "start" to at(4, 10.0), "end" to at(4, 11.0)),
            )
        }

        private fun dayString(offset: Int): String = Clock.now().atZone(zone).toLocalDate().plusDays(offset.toLong()).toString()

        private fun humanize(s: String): String {
            if (s.isEmpty()) return s
            val spaced = s.replace("_", " ")
            return spaced.substring(0, 1).uppercase() + spaced.substring(1)
        }

        private fun secs(i: Instant) = i.toEpochMilli() / 1000.0
        private fun isoSeconds(i: Instant) = i.truncatedTo(ChronoUnit.SECONDS).toString()
        private fun numberString(d: Double) = com.istvanmakary.homatic.core.numberText(d)

        private fun parseInstant(s: String): Instant? =
            runCatching { Instant.parse(s) }.getOrNull() ?: runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull()

        private fun date(j: JSON?): Instant? = j.string?.let(::parseInstant)

        /** Swift's `rounded()`: half away from zero. */
        internal fun swiftRound(x: Double): Double {
            if (x.isNaN() || x.isInfinite()) return x
            val a = abs(x)
            val f = floor(a)
            val r = if (a - f >= 0.5) f + 1 else f
            return if (x < 0) -r else r
        }

        /** JSON equality where 1 == 1.0 (Swift's `.number`). */
        internal fun jsonEq(a: JSON?, b: JSON?): Boolean {
            if (a == null || b == null) return a == null && b == null
            if (a is JsonPrimitive && b is JsonPrimitive && !a.isString && !b.isString && a !is JsonNull && b !is JsonNull) {
                val x = a.double; val y = b.double
                if (x != null && y != null) return x == y
            }
            if (a is JsonArray && b is JsonArray) return a.size == b.size && a.indices.all { jsonEq(a[it], b[it]) }
            if (a is JsonObject && b is JsonObject) return mapEq(a, b)
            return a == b
        }

        internal fun mapEq(a: Map<String, JSON>, b: Map<String, JSON>): Boolean =
            a.keys == b.keys && a.all { (k, v) -> jsonEq(v, b[k]) }
    }
}
