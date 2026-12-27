package com.istvanmakary.homatic.plugins.runtime

import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.LogbookEntry
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.cards.CalendarDates
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.boolValue
import com.istvanmakary.homatic.plugins.capabilities.PluginCapabilities
import com.istvanmakary.homatic.plugins.capabilities.IntegrationProfiles
import com.istvanmakary.homatic.plugins.compact
import com.istvanmakary.homatic.plugins.isStringValue
import com.istvanmakary.homatic.plugins.jsonBytes
import com.istvanmakary.homatic.plugins.numberValue
import com.istvanmakary.homatic.plugins.render.PluginConfigPath
import com.istvanmakary.homatic.plugins.render.PluginText
import com.istvanmakary.homatic.plugins.render.maxCalendarDays
import com.istvanmakary.homatic.plugins.render.maxCalendarEvents
import com.istvanmakary.homatic.plugins.render.maxHistoryDays
import com.istvanmakary.homatic.plugins.render.maxHistoryEntities
import com.istvanmakary.homatic.plugins.render.maxHistoryPoints
import com.istvanmakary.homatic.plugins.render.maxLogbookEntries
import com.istvanmakary.homatic.plugins.render.maxStatisticsRows
import com.istvanmakary.homatic.plugins.strictString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/*
 * SDK 0.2 data requests: history, statistics, logbook, forecast, calendar, action, areas (0.2.1: template, user.match
 * in `PluginRootSDK021.kt`). Payloads and errors as in homatic-sdk `bridge.ts` / docs/hooks.md, and the same rules as the
 * `@homatic/testing` mock host: every entity must be readable by this card, windows are capped, results are downsampled
 * / cut on the host. The session's `allowRequest()` rate limit has already been applied to each request.
 */

val STATISTICS_PERIODS: Map<String, Double> = mapOf("5minute" to 300.0, "hour" to 3600.0, "day" to 86400.0, "week" to 604_800.0, "month" to 2_592_000.0)
val STATISTICS_TYPES = listOf("mean", "min", "max", "sum", "state", "change")
val FORECAST_TYPES = setOf("daily", "hourly", "twice_daily")

internal suspend fun PluginRoot.handleData(kind: String, p: JSON, store: HAStore): Result<JSON> = try {
    Result.success(
        when (kind) {
            "history" -> history(p, store)
            "statistics" -> statistics(p, store)
            "logbook" -> logbook(p, store)
            "forecast" -> forecast(p)
            "calendar" -> calendar(p, store)
            "action" -> action(p, store)
            "areas" -> areas(store)
            "template" -> template(p)
            "user.match" -> userMatch(p, store)
            "device" -> device(p, store)
            else -> throw PluginError.Invalid("kind $kind")
        }
    )
} catch (e: CancellationException) {
    throw e
} catch (e: PluginError) {
    Result.failure(e)
} catch (e: Exception) {
    Result.failure(PluginError.Failed(kind))
}

// MARK: - Payload helpers

/** A non-empty list of entity ids, at most `max`, all readable by this card. */
private fun PluginRoot.readableIDs(j: JSON?, max: Int): List<String> {
    val a = j as? JsonArray
    if (a == null || a.isEmpty()) throw PluginError.Invalid("entity_ids")
    val ids = a.mapNotNull { it.strictString }
    if (ids.size != a.size) throw PluginError.Invalid("entity_ids")
    if (ids.size > max) throw PluginError.Limit("over $max entities")
    ids.firstOrNull { !caps.canRead(it) }?.let { throw PluginError.Denied("entity $it not readable") }
    return ids
}

/** `{hours}` (rolling, ends now), `{start, end?}` (epoch ms) or `{days}` (from the start of today), at most `maxDays`. */
private fun window(p: JSON, maxDays: Int): Pair<Instant, Instant> {
    val now = Clock.now()
    val start: Instant
    val end: Instant
    if (p["start"] != null) {
        val s = p["start"].numberValue ?: throw PluginError.Invalid("start")
        if (p["end"] != null && p["end"].numberValue == null) throw PluginError.Invalid("end")
        start = Instant.ofEpochMilli(s.toLong())
        end = p["end"].numberValue?.let { Instant.ofEpochMilli(it.toLong()) } ?: now
    } else if (p["hours"].numberValue.let { it != null && it > 0 }) {
        end = now
        start = now.minusMillis((p["hours"].numberValue!! * 3_600_000).toLong())
    } else if (p["days"].numberValue.let { it != null && it > 0 }) {
        start = now.atZone(ZoneId.systemDefault()).toLocalDate().atStartOfDay(ZoneId.systemDefault()).toInstant()
        end = start.plusMillis((p["days"].numberValue!! * 86_400_000).toLong())
    } else throw PluginError.Invalid("window")
    if (!start.isBefore(end)) throw PluginError.Invalid("window")
    if ((end.toEpochMilli() - start.toEpochMilli()) / 1000.0 > maxDays * 86400.0) throw PluginError.Limit("window over $maxDays days")
    return start to end
}

/** At most `max` points, first and last kept, evenly picked (same as `downsample` in @homatic/testing). */
fun <T> downsample(points: List<T>, max: Int): List<T> {
    if (points.size <= max || max < 2) return points
    return (0 until max).map { i -> points[IntegrationProfiles.roundAway(i * (points.size - 1).toDouble() / (max - 1)).toInt()] }
}

private fun ms(t: Instant): JSON = JsonPrimitive(t.toEpochMilli())

private fun numeric(j: JSON?): Double? = when {
    j.numberValue != null -> j.numberValue
    j.isStringValue -> j.strictString!!.trim(' ', '\t').takeIf { it.isNotEmpty() }?.let { com.istvanmakary.homatic.core.swiftDouble(it) }?.takeIf { it.isFinite() }
    else -> null
}

private fun sanitize255(s: String) = PluginText.sanitize(s, 255, keepNewlines = false)

// MARK: - History / statistics / logbook

private suspend fun PluginRoot.history(p: JSON, store: HAStore): JSON {
    if (!caps.history) throw PluginError.Denied("permissions.history")
    val ids = readableIDs(p["entity_ids"], limits.maxHistoryEntities)
    val (start, end) = window(p, limits.maxHistoryDays)
    var attribute: String? = null
    p["attribute"]?.let { a ->
        val s = a.strictString
        if (s == null || PluginText.count(s) > 64) throw PluginError.Invalid("attribute")
        attribute = s
    }
    var maxPoints = 200
    if (p["maxPoints"] != null) {
        val m = p["maxPoints"].numberValue
        if (m == null || m < 2) throw PluginError.Invalid("maxPoints")
        maxPoints = minOf(m, limits.maxHistoryPoints.toDouble()).toInt()
    }
    maxPoints = minOf(maxPoints, limits.maxHistoryPoints)
    val out = LinkedHashMap<String, JSON>()
    val attr = attribute
    if (attr != null) {
        for (id in ids) {
            val rows = store.historyWithAttributes(id, start, end)
            val pts = rows.map { (t, s, attrs) ->
                val raw = attrs[attr]
                val o = LinkedHashMap<String, JSON>()
                o["t"] = ms(t)
                o["s"] = JsonPrimitive(sanitize255(s))
                numeric(raw)?.let { o["v"] = JsonPrimitive(it) }
                o["a"] = capped(raw ?: JsonNull)
                JsonObject(o) as JSON
            }
            out[id] = JsonArray(downsample(pts, maxPoints))
        }
    } else {
        val r = store.history(ids, start, end)
        for (id in ids) {
            val pts = r[id].orEmpty().map { (t, s) ->
                val o = LinkedHashMap<String, JSON>()
                o["t"] = ms(t)
                o["s"] = JsonPrimitive(sanitize255(s))
                numeric(JsonPrimitive(s))?.let { o["v"] = JsonPrimitive(it) }
                JsonObject(o) as JSON
            }
            out[id] = JsonArray(downsample(pts, maxPoints))
        }
    }
    return JsonObject(out)
}

/** An attribute value for JS: scalars as they are, structures only while small (no unbounded payloads). */
private fun capped(j: JSON): JSON = when {
    j.isStringValue -> JsonPrimitive(sanitize255(j.strictString!!))
    j is JsonArray || j is JsonObject -> if (jsonBytes(j) <= 2048) j else JsonNull
    else -> j
}

private suspend fun PluginRoot.statistics(p: JSON, store: HAStore): JSON {
    if (!caps.history) throw PluginError.Denied("permissions.history")
    val ids = readableIDs(p["statistic_ids"], limits.maxHistoryEntities)
    val period: String = p["period"]?.let { v -> v.strictString ?: throw PluginError.Invalid("period") } ?: "hour"
    val step = STATISTICS_PERIODS[period] ?: throw PluginError.Invalid("period")
    var types: List<String>? = null
    p["types"]?.let { t ->
        val a = t.array
        if (a == null || !a.all { it.isStringValue && it.strictString in STATISTICS_TYPES }) throw PluginError.Invalid("types")
        types = a.mapNotNull { it.strictString }
    }
    val (start, end) = window(p, limits.maxHistoryDays)
    if ((end.toEpochMilli() - start.toEpochMilli()) / 1000.0 / step > limits.maxStatisticsRows) throw PluginError.Limit("too many buckets")
    val r = store.statistics(ids, start, end, period, types ?: STATISTICS_TYPES)
    val out = LinkedHashMap<String, JSON>()
    for (id in ids) {
        val rows = r[id].orEmpty().filter { it.end.isAfter(start) && it.start.isBefore(end) }.take(limits.maxStatisticsRows).map { row ->
            val o = LinkedHashMap<String, JSON>()
            o["start"] = ms(row.start)
            o["end"] = ms(row.end)
            for ((k, v) in row.values) if (types?.contains(k) ?: true) o[k] = JsonPrimitive(v)
            JsonObject(o) as JSON
        }
        out[id] = JsonArray(rows)
    }
    return JsonObject(out)
}

private suspend fun PluginRoot.logbook(p: JSON, store: HAStore): JSON {
    if (!caps.history) throw PluginError.Denied("permissions.history")
    val ids = readableIDs(p["entity_ids"], limits.maxHistoryEntities)
    val (start, end) = window(p, limits.maxHistoryDays)
    val entries = store.logbook(ids, start, end)
    val allowed = ids.toSet()
    val rows = entries.mapNotNull { e ->
        val id = e.entityID
        val state = e.state
        if (id == null || id !in allowed || state == null || e.`when` < start || e.`when` > end) return@mapNotNull null
        val o = LinkedHashMap<String, JSON>()
        o["when"] = ms(e.`when`)
        o["entity_id"] = JsonPrimitive(id)
        o["state"] = JsonPrimitive(sanitize255(state))
        cause(e)?.let { o["cause"] = it }
        e.`when` to (JsonObject(o) as JSON)
    }
    return JsonArray(rows.sortedBy { it.first }.takeLast(limits.maxLogbookEntries).map { it.second })
}

/** Who or what caused a change. People are never named; automations and scripts are. */
private fun cause(e: LogbookEntry): JSON? {
    val name = e.contextName?.let { JsonPrimitive(PluginText.sanitize(it, 100, keepNewlines = false)) }
    when (e.contextEventType) {
        "automation_triggered" -> return JsonObject(buildMap { put("kind", JsonPrimitive("automation")); name?.let { put("name", it) } })
        "script_started" -> return JsonObject(buildMap { put("kind", JsonPrimitive("script")); name?.let { put("name", it) } })
    }
    if (e.contextUserID != null) return jsonOf("kind" to "user")
    if (e.contextDomain != null || e.contextService != null) return jsonOf("kind" to "service")
    return null
}

// MARK: - Forecast

private fun PluginRoot.forecast(p: JSON): JSON {
    val id = p["entity_id"].strictString
    val type = p["type"].strictString
    if (id == null || !id.startsWith("weather.") || type == null || type !in FORECAST_TYPES) throw PluginError.Invalid("forecast")
    if (!caps.canRead(id)) throw PluginError.Denied("entity $id not readable")
    if (subscriptions.size >= limits.maxSubscriptions) throw PluginError.Limit("subscriptions")
    val sid = nextSub++
    subscriptions[sid] = PluginRoot.Subscription("forecast", "$id|$type", forecast = id to type)
    // After the response reaches JS: HA sends the current forecast right after subscribing, and JS only listens
    // for the subscription id once it has it.
    scope?.launch { kotlinx.coroutines.yield(); connect(sid) }
    return jsonOf("subscription" to sid)
}

internal suspend fun PluginRoot.connectForecast(sid: Int) {
    val s = subscriptions[sid] ?: return
    val f = s.forecast ?: return
    val store = store ?: return
    val msg = jsonOf("type" to "weather/subscribe_forecast", "entity_id" to f.first, "forecast_type" to f.second)
    val cid = try {
        store.connection.subscribe(msg) { ev ->
            if (subscriptions[sid] == null || !isMounted || !caps.canRead(f.first)) return@subscribe
            val items = ev["forecast"].array.orEmpty().take(100).map(::forecastItem)
            session.call("event", listOf(id, sid, JsonArray(items).compact()), root = id)
        }
    } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    if (subscriptions[sid] == null) { cid?.let { store.connection.unsubscribe(it) }; return }
    subscriptions[sid]?.connectionID = cid
}

val FORECAST_NUMBERS = setOf("temperature", "templow", "precipitation", "precipitation_probability", "humidity", "wind_speed", "wind_bearing",
    "cloud_coverage", "uv_index", "apparent_temperature", "dew_point", "pressure", "wind_gust_speed", "ozone")

private val EXTRA_KEY = Regex("^[a-z_][a-z0-9_]{0,39}$")

/**
 * One forecast entry: the known keys typed (numbers as numbers), and up to 16 other scalar fields the weather
 * integration adds passed through (SDK 0.2.1), strings sanitized and short.
 */
fun forecastItem(j: JSON): JSON {
    val o = LinkedHashMap<String, JSON>()
    j["datetime"].string?.let { o["datetime"] = JsonPrimitive(PluginText.sanitize(it, 40, keepNewlines = false)) }
    j["condition"].string?.let { o["condition"] = JsonPrimitive(PluginText.sanitize(it, 40, keepNewlines = false)) }
    for (k in FORECAST_NUMBERS) numeric(j[k])?.let { o[k] = JsonPrimitive(it) }
    j["is_daytime"].boolValue?.let { o["is_daytime"] = JsonPrimitive(it) }
    var extra = 0
    for ((k, v) in j.obj.orEmpty().entries.sortedBy { it.key }) {
        if (extra >= 16) break
        if (o.containsKey(k) || k in FORECAST_NUMBERS || k in setOf("datetime", "condition", "is_daytime") || !EXTRA_KEY.matches(k)) continue
        val n = v.numberValue
        when {
            n != null -> o[k] = v
            v.boolValue != null -> o[k] = v
            v.isStringValue -> o[k] = JsonPrimitive(PluginText.sanitize(v.strictString!!, 100, keepNewlines = false))
            else -> continue
        }
        extra++
    }
    return JsonObject(o)
}

// MARK: - Calendar

private val isoInstant = DateTimeFormatter.ISO_INSTANT

private suspend fun PluginRoot.calendar(p: JSON, store: HAStore): JSON {
    if ("calendar" !in caps.allowedSensitiveDomains) throw PluginError.Denied("calendar is a sensitive domain")
    val ids = readableIDs(p["entity_ids"], limits.maxHistoryEntities)
    if (!ids.all { it.startsWith("calendar.") }) throw PluginError.Invalid("not a calendar")
    val (start, end) = window(p, limits.maxCalendarDays)
    val events = ArrayList<Pair<Instant, JSON>>()
    for (id in ids) {
        val r = store.connection.callServiceResponse("calendar", "get_events", id, mapOf(
            "start_date_time" to JsonPrimitive(isoInstant.format(start.truncatedTo(ChronoUnit.SECONDS))),
            "end_date_time" to JsonPrimitive(isoInstant.format(end.truncatedTo(ChronoUnit.SECONDS))),
        ))
        for (ev in r[id]["events"].array.orEmpty()) {
            val s = ev["start"].string
            val e = ev["end"].string
            if (s == null || e == null) continue
            val (sd, allDay) = CalendarDates.parse(s) ?: continue
            val (ed, _) = CalendarDates.parse(e) ?: continue
            if (!ed.isAfter(start) || !sd.isBefore(end)) continue
            val o = LinkedHashMap<String, JSON>()
            o["calendar"] = JsonPrimitive(id)
            o["start"] = JsonPrimitive(s)
            o["end"] = JsonPrimitive(e)
            o["allDay"] = JsonPrimitive(allDay)
            o["summary"] = JsonPrimitive(PluginText.sanitize(ev["summary"].string ?: "", 200, keepNewlines = false))
            ev["location"].string?.let { o["location"] = JsonPrimitive(PluginText.sanitize(it, 200, keepNewlines = false)) }
            ev["description"].string?.let { o["description"] = JsonPrimitive(PluginText.sanitize(it, 1000)) }
            events += sd to JsonObject(o)
        }
    }
    return JsonArray(events.sortedBy { it.first }.take(limits.maxCalendarEvents).map { it.second })
}

// MARK: - Action

/**
 * A Lovelace action config, checked like `useService` and the app's own tap actions, then run by the dashboard's
 * [PluginDashboard] (spinner, toast, confirmation, more-info sheet, navigation).
 */
private fun PluginRoot.action(p: JSON, store: HAStore): JSON {
    val a = p["action"].obj
    val kind = a?.get("action").strictString
    if (a == null || kind == null) throw PluginError.Invalid("action")
    val entity = if (a["entity"].isStringValue) a["entity"].strictString else if (p["entity_id"].isStringValue) p["entity_id"].strictString else null
    val safe = LinkedHashMap<String, JSON>()
    safe["action"] = JsonPrimitive(kind)
    a["confirmation"]?.let { c ->
        if (c.boolValue != null) safe["confirmation"] = JsonPrimitive(c.boolValue!!)
        else if (c["text"].string != null) safe["confirmation"] = jsonOf("text" to PluginText.sanitize(c["text"].string!!, 200))
        else if (c.obj != null) safe["confirmation"] = JsonPrimitive(true)
    }
    when (kind) {
        "none" -> return JsonNull
        "url" -> throw PluginError.Denied("url actions")
        "toggle", "more-info" -> {
            if (entity == null) throw PluginError.Invalid("entity")
            if (!caps.canRead(entity)) throw PluginError.Denied("entity $entity not readable")
            if (kind == "toggle" && !caps.canToggle(entity)) throw PluginError.Denied("toggle not granted")
            val ctx = dashboard ?: throw PluginError.Unavailable("no dashboard")
            safe["entity"] = JsonPrimitive(entity)
            ctx.perform(JsonObject(safe), kind, entity, "plugin:$pluginID:$entity")
            return JsonNull
        }
        "navigate" -> {
            val path = a["navigation_path"].strictString
            if (path == null || !(path.startsWith("/") || path.startsWith("#")) || path.length > 256 || "://" in path) throw PluginError.Invalid("navigation_path")
            val ctx = dashboard ?: throw PluginError.Unavailable("no dashboard")
            safe["navigation_path"] = JsonPrimitive(PluginText.sanitize(path, 256, keepNewlines = false))
            ctx.perform(JsonObject(safe), kind, null, null)
            return JsonNull
        }
        "perform-action", "call-service" -> {
            val nameJSON = if (kind == "perform-action") a["perform_action"] else (a["service"] ?: a["perform_action"])
            val name = nameJSON.strictString ?: throw PluginError.Invalid("service")
            val parts = name.split('.', limit = 2)
            if (parts.size != 2) throw PluginError.Invalid("service")
            val req = LinkedHashMap<String, JSON>()
            req["domain"] = JsonPrimitive(parts[0])
            req["service"] = JsonPrimitive(parts[1])
            req["data"] = a["data"] ?: a["service_data"] ?: JsonObject(emptyMap())
            a["target"]?.let { req["target"] = it }
            val call = caps.checkService(JsonObject(req)).getOrElse { throw it }
            IntegrationProfiles.checkService("${call.domain}.${call.service}", call.data, caps.readable)?.let { throw it }
            val ctx = dashboard ?: throw PluginError.Unavailable("no dashboard")
            safe["action"] = JsonPrimitive("perform-action")
            safe["perform_action"] = JsonPrimitive("${call.domain}.${call.service}")
            safe["data"] = JsonObject(call.data)
            val target = PluginCapabilities.entityList(call.data["entity_id"])?.firstOrNull()
            ctx.perform(JsonObject(safe), "perform-action", null, "plugin:$pluginID:${target ?: name}")
            return JsonNull
        }
        else -> throw PluginError.Invalid("action $kind")
    }
}

// MARK: - Areas

/** Areas (and their floors) holding at least one readable entity; each lists only its readable entities. */
// MARK: - Device (SDK 0.2.4)

/**
 * `{configPath}` → the device whose id the config holds there, with its readable entities. Only devices granted by
 * `entities.devices` (the id must be at one of its keys); names come from the user's own registry, sanitized.
 */
private suspend fun PluginRoot.device(p: JSON, store: HAStore): JSON {
    val path = p["configPath"].strictString ?: throw PluginError.Invalid("configPath")
    val id = PluginConfigPath.resolve(config, path).strictString
    if (id == null || id !in caps.grantedDevices) throw PluginError.Denied("device")
    val devices = store.connection.command(jsonOf("type" to "config/device_registry/list")).array.orEmpty()
    val d = devices.firstOrNull { it["id"].string == id } ?: throw PluginError.Failed("device")
    fun text(j: JSON?): JSON = j.string?.let { JsonPrimitive(PluginText.sanitize(it, 100, keepNewlines = false)) } ?: JsonNull
    val registry = store.registry
    val ents = registry.filter { it.value.deviceID == id && caps.canRead(it.key) }.keys.sorted().map { eid ->
        val r = registry[eid]
        jsonOf("entity_id" to eid,
            "translation_key" to (r?.translationKey?.let { JsonPrimitive(PluginText.sanitize(it, 64, keepNewlines = false)) } ?: JsonNull),
            "platform" to PluginText.sanitize(r?.platform ?: "unknown", 64, keepNewlines = false))
    }
    val name = d["name_by_user"].string ?: d["name"].string ?: ""
    return jsonOf("id" to id, "name" to PluginText.sanitize(name, 100, keepNewlines = false),
        "manufacturer" to text(d["manufacturer"]), "model" to text(d["model"]), "entities" to JsonArray(ents))
}

private suspend fun PluginRoot.areas(store: HAStore): JSON {
    val readable = caps.readable
    if (readable.isEmpty()) return jsonOf("areas" to JsonArray(emptyList()), "floors" to JsonArray(emptyList()))
    val c = store.connection
    val areas = c.command(jsonOf("type" to "config/area_registry/list")).array.orEmpty()
    val reg = runCatching { c.command(jsonOf("type" to "config/entity_registry/list_for_display")) }.getOrNull()?.get("entities").array.orEmpty()
    val devices = runCatching { c.command(jsonOf("type" to "config/device_registry/list")) }.getOrNull().array.orEmpty()
    val floors = runCatching { c.command(jsonOf("type" to "config/floor_registry/list")) }.getOrNull().array.orEmpty()
    val deviceArea = HashMap<String, String>()
    for (d in devices) { val id = d["id"].string; val a = d["area_id"].string; if (id != null && a != null) deviceArea[id] = a }
    val members = HashMap<String, MutableList<String>>()
    for (r in reg) {
        val id = r["ei"].string
        if (id == null || id !in readable) continue
        val a = r["ai"].string ?: r["di"].string?.let { deviceArea[it] }
        if (a != null) members.getOrPut(a) { ArrayList() } += id
    }
    val outAreas = ArrayList<JSON>()
    val usedFloors = HashSet<String>()
    for (a in areas) {
        val id = a["area_id"].string
        val ents = id?.let { members[it] }
        if (id == null || ents.isNullOrEmpty()) continue
        val floor = a["floor_id"].string
        if (floor != null) usedFloors += floor
        outAreas += jsonOf("area_id" to id, "name" to PluginText.sanitize(a["name"].string ?: id, 100, keepNewlines = false),
            "floor_id" to (floor?.let { JsonPrimitive(it) } ?: JsonNull),
            "icon" to (a["icon"].string?.let { JsonPrimitive(PluginText.sanitize(it, 64, keepNewlines = false)) } ?: JsonNull),
            "entities" to JsonArray(ents.sorted().map { JsonPrimitive(it) }))
    }
    val outFloors = floors.mapNotNull { f ->
        val id = f["floor_id"].string
        if (id == null || id !in usedFloors) return@mapNotNull null
        jsonOf("floor_id" to id, "name" to PluginText.sanitize(f["name"].string ?: id, 100, keepNewlines = false),
            "level" to (f["level"].double?.let { JsonPrimitive(IntegrationProfiles.roundAway(it).toLong()) } ?: JsonNull),
            "icon" to (f["icon"].string?.let { JsonPrimitive(PluginText.sanitize(it, 64, keepNewlines = false)) } ?: JsonNull))
    }
    return jsonOf("areas" to JsonArray(outAreas), "floors" to JsonArray(outFloors))
}
