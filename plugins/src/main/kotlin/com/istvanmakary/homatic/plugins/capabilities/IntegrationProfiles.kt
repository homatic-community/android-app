package com.istvanmakary.homatic.plugins.capabilities

import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.isNull
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.plugins.numberValue
import com.istvanmakary.homatic.plugins.render.PluginText
import com.istvanmakary.homatic.plugins.runtime.PluginError
import com.istvanmakary.homatic.plugins.strictString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Typed access to one Home Assistant integration beyond entities and services: WS requests, event subscriptions
 * and REST calls. Profiles are defined here, in the app, never by a plugin – a download can't widen them, and a
 * change to one is reviewed like any other app code. Widening a profile means bumping its `version`, which asks
 * every plugin using it for consent again.
 *
 * Validators are allow-list schemas ([PayloadShape]): unknown keys are rejected, entity ids may only appear in `.entity`
 * fields and must be readable by the card, and strings can't carry templates. Responses and events go through
 * `filter` so data about other entities never reaches JS.
 */
class IntegrationProfile(
    val name: String,
    val version: Int,
    val debugOnly: Boolean,
    /** Localization key (English text) of the plain-language consent line, including indirect effects. */
    private val consentKey: String,
    val ws: Map<String, WSRule>,
    /** event type → filter of the event's `data`. */
    val events: Map<String, (JSON, Set<String>) -> JSON>,
    val rest: List<RESTRule>,
    /** Service calls this profile constrains (still subject to `permissions.services`): `data` (with `entity_id`) must fit. */
    val services: Map<String, PayloadShape> = emptyMap(),
) {
    val consent: String get() = tr(consentKey)

    class WSRule(
        /** The message without `type`. */
        val request: PayloadShape,
        val filter: (JSON, Set<String>) -> JSON,
        /** Access the *filtered* response gives the card (see [Grants]). */
        val grants: ((JSON) -> Grants)? = null,
        /** A host-side command (no such WS type exists in HA): the app runs it with its own, fixed calls. */
        val virtual: (suspend (JSON, VirtualContext) -> JSON)? = null,
    )

    /** What a virtual command may use: the store, the card's config and the card's readable entities. */
    class VirtualContext(val store: HAStore, val config: JSON, val allowed: Set<String>)

    /**
     * Derived access: entities the card may now read and target (e.g. a schedule's own switch), and opaque ids
     * later requests may name ([PayloadShape.GrantedID]). Kept per card root until its config changes.
     */
    data class Grants(val entities: Set<String> = emptySet(), val ids: Set<String> = emptySet())

    class RESTRule(val method: String, val path: String, val body: PayloadShape, val filter: (JSON, Set<String>) -> JSON)

    fun restRule(method: String, path: String): RESTRule? = rest.firstOrNull { it.method == method && it.path == path }
}

/** Allow-list JSON shape. */
sealed interface PayloadShape {
    data class Obj(val fields: Map<String, PayloadShape>, val required: Set<String> = emptySet()) : PayloadShape
    data class Arr(val item: PayloadShape, val max: Int) : PayloadShape
    data class Str(val max: Int) : PayloadShape
    /** A string matching the whole regular expression. */
    data class Pattern(val re: String, val max: Int) : PayloadShape
    data class Enumeration(val values: Set<String>) : PayloadShape
    data class IntIn(val lo: Long, val hi: Long) : PayloadShape
    data object Flag : PayloadShape
    /** A string, a finite number or a bool. */
    data class Scalar(val max: Int) : PayloadShape
    /** An object of scalars (service data). */
    data class ScalarMap(val maxKeys: Int) : PayloadShape
    /** `null` or the wrapped shape. */
    data class Nullable(val inner: PayloadShape) : PayloadShape
    /** An entity id the card may read. */
    data object Entity : PayloadShape
    /** One entity id or a list of them, all readable. */
    data class Entities(val max: Int) : PayloadShape
    /** An id an earlier response granted to this card ([IntegrationProfile.Grants.ids]). */
    data object GrantedID : PayloadShape
    /** The wrapped shape, then an extra check across its fields. */
    class Custom(val inner: PayloadShape, val check: (JSON, Set<String>) -> PluginError?) : PayloadShape

    fun validate(j: JSON, allowed: Set<String>, ids: Set<String> = emptySet()): PluginError? {
        val wrong = PluginError.Invalid("wrong type")
        return when (this) {
            is Custom -> inner.validate(j, allowed, ids) ?: check(j, allowed)
            is Entities -> {
                val l = PluginCapabilities.entityList(j)
                if (l == null || l.size > max) PluginError.Invalid("entities")
                else l.firstOrNull { it !in allowed }?.let { PluginError.Denied("entity $it not allowed") }
            }
            is Nullable -> if (j is JsonNull) null else inner.validate(j, allowed, ids)
            is Obj -> {
                val o = j as? JsonObject ?: return wrong
                required.firstOrNull { o[it] == null }?.let { return PluginError.Invalid("missing $it") }
                for ((k, v) in o) {
                    val f = fields[k] ?: return PluginError.Denied("unknown field $k")
                    f.validate(v, allowed, ids)?.let { return it }
                }
                null
            }
            is Arr -> {
                val a = j as? JsonArray ?: return wrong
                if (a.size > max) PluginError.Limit("array over $max") else a.firstNotNullOfOrNull { item.validate(it, allowed, ids) }
            }
            is Str -> {
                val s = j.strictString ?: return wrong
                if (PluginText.count(s) > max) PluginError.Limit("string over $max")
                else if (PluginCapabilities.containsTemplate(j)) PluginError.Denied("template") else null
            }
            is Pattern -> {
                val s = j.strictString ?: return wrong
                if (PluginText.count(s) <= max && Regex("(?:$re)").matches(s)) null else PluginError.Invalid("format")
            }
            is Enumeration -> {
                val s = j.strictString ?: return wrong
                if (s in values) null else PluginError.Invalid("value $s")
            }
            is Scalar -> when {
                j.strictString != null -> Str(max).validate(j, allowed)
                j.numberValue != null -> null
                j is JsonPrimitive && j !is JsonNull && !j.isString && j.content.toBooleanStrictOrNull() != null -> null
                else -> wrong
            }
            is ScalarMap -> {
                val o = j as? JsonObject ?: return wrong
                if (o.size > maxKeys) return PluginError.Limit("over $maxKeys keys")
                for ((k, v) in o) {
                    if (!KEY.matches(k)) return PluginError.Invalid("key $k")
                    Scalar(255).validate(v, allowed)?.let { return it }
                }
                null
            }
            GrantedID -> {
                val s = j.strictString ?: return wrong
                if (s in ids) null else PluginError.Denied("id $s not granted")
            }
            is IntIn -> {
                val n = j.numberValue ?: return wrong
                if (Math.rint(n) == n && n >= lo && n <= hi) null else PluginError.Invalid("int out of range")
            }
            Flag -> if (j is JsonPrimitive && j !is JsonNull && !j.isString && j.content.toBooleanStrictOrNull() != null) null else wrong
            Entity -> {
                val s = j.strictString ?: return wrong
                if (s in allowed) null else PluginError.Denied("entity $s not allowed")
            }
        }
    }

    private companion object {
        val KEY = Regex("^[a-z_][a-z0-9_]{0,63}$")
    }
}

object IntegrationProfiles {
    /** Profiles this build offers. DEBUG-only ones never exist in a Release build (none right now). */
    val all: Map<String, IntegrationProfile> by lazy {
        listOf(hello, scheduler, IntegrationProfilesSDK02.alarmo, IntegrationProfilesSDK02.z2mNetworkmap, IntegrationProfilesSDK02.xiaomiMap,
            IntegrationProfilesSDK02.dreameMap, IntegrationProfilesFrigate.frigate).associateBy { it.name }
    }

    /** A service call against every profile that constrains it (whether or not the plugin uses that profile): null when it fits (or nothing constrains it). */
    fun checkService(name: String, data: Map<String, JSON>, allowed: Set<String>): PluginError? {
        val shapes = all.values.mapNotNull { it.services[name] }
        if (shapes.isEmpty()) return null
        val d = JsonObject(data)
        for (s in shapes) if (s.validate(d, allowed) == null) return null
        return shapes[0].validate(d, allowed)
    }

    fun profile(name: String): IntegrationProfile? = all[name]

    /** Keeps only `keys` of an object, each through its own filter. */
    fun pick(j: JSON, keys: Map<String, (JSON) -> JSON?>): JSON {
        val o = LinkedHashMap<String, JSON>()
        for ((k, f) in keys) { val v = j[k] ?: continue; f(v)?.let { o[k] = it } }
        return JsonObject(o)
    }

    fun shortString(max: Int): (JSON) -> JSON? = { j -> j.string?.let { JsonPrimitive(PluginText.sanitize(it, max)) } }

    /** Swift's `rounded()`: halves away from zero. */
    fun roundAway(d: Double): Double = if (d < 0) -Math.floor(-d + 0.5) else Math.floor(d + 0.5)

    val intField: (JSON) -> JSON? = { j -> j.double?.let { d -> roundAway(d).let { r -> if (r.isFinite() && Math.abs(r) < 1e15) JsonPrimitive(r.toLong()) else JsonPrimitive(r) } } }

    /** "instance/camera" of every readable Frigate camera entity (SDK 0.2.2). */
    fun frigateCameras(store: HAStore, readable: Set<String>): Set<String> = IntegrationProfilesFrigate.cameras(store, readable)

    /** Instances of the readable Frigate cameras. */
    fun frigateInstances(store: HAStore, readable: Set<String>): Set<String> = IntegrationProfilesFrigate.instances(store, readable)

    /** One Frigate event as the card sees it: no thumbnail, no other camera's events. */
    fun frigateEvent(j: JSON, cameras: Set<String>): JSON? = IntegrationProfilesFrigate.event(j, cameras)

    internal val emptyObject: JSON = JsonObject(emptyMap())

    /**
     * Test integration of the hello-world plugin (`MockBackend`, demo server): same shape as scheduler – a custom WS
     * command, an event, and a REST POST whose body names entities. In Release builds too (SDK 0.1.1), so the sample
     * plugin works from the prod registry; on a real Home Assistant its calls simply fail.
     */
    val hello = IntegrationProfile(
        name = "homatic_hello",
        version = 1,
        debugOnly = false,
        consentKey = "Read a greeting from the Homatic Hello test integration and send it waves for this card's entities.",
        ws = mapOf("homatic_hello/greeting" to IntegrationProfile.WSRule(PayloadShape.Obj(emptyMap()), { j, _ ->
            pick(j, mapOf("text" to shortString(200), "count" to intField))
        })),
        events = mapOf("homatic_hello_updated" to { j, _ -> pick(j, mapOf("count" to intField)) }),
        rest = listOf(IntegrationProfile.RESTRule("POST", "homatic_hello/wave",
            PayloadShape.Obj(mapOf("entity_id" to PayloadShape.Entity), setOf("entity_id"))) { j, _ -> pick(j, mapOf("count" to intField)) }),
    )

    // MARK: - Scheduler (nielsfaber/scheduler-component v3)

    /**
     * The Scheduler integration's list/item commands, its bus event and the edit endpoint. A card sees a schedule
     * only when every action and condition entity is readable for it; it can then read and toggle the schedule's
     * switch and edit it. No add/remove in version 1.
     */
    val scheduler = IntegrationProfile(
        name = "scheduler",
        version = 1,
        debugOnly = false,
        consentKey = "Read and edit schedules whose actions only target this card's entities, and turn them on or off. Schedules then run these actions later on their own.",
        ws = mapOf(
            "scheduler" to IntegrationProfile.WSRule(PayloadShape.Obj(emptyMap()), { j, allowed ->
                JsonArray(j.array.orEmpty().mapNotNull { Scheduler.schedule(it, allowed) })
            }, grants = Scheduler::grants),
            "scheduler/item" to IntegrationProfile.WSRule(PayloadShape.Obj(mapOf("schedule_id" to PayloadShape.GrantedID), setOf("schedule_id")), { j, allowed ->
                Scheduler.schedule(j, allowed) ?: JsonNull
            }, grants = Scheduler::grants),
        ),
        events = mapOf("scheduler_updated" to { _, _ -> emptyObject }),
        rest = listOf(IntegrationProfile.RESTRule("POST", "scheduler/edit", Scheduler.edit) { _, _ -> emptyObject }),
    )

    object Scheduler {
        val weekdays = setOf("mon", "tue", "wed", "thu", "fri", "sat", "sun", "daily", "workday", "weekend")
        /** "07:30", "07:30:00", "sunrise+00:30", "sunset-01:00:00". */
        val time = PayloadShape.Pattern("(?:[01][0-9]|2[0-3]):[0-5][0-9](?::[0-5][0-9])?|(?:sunrise|sunset)[+-][0-9]{1,2}:[0-5][0-9](?::[0-5][0-9])?", 20)
        val date = PayloadShape.Pattern("[0-9]{4}-[0-9]{2}-[0-9]{2}", 10)

        val action = PayloadShape.Custom(
            PayloadShape.Obj(mapOf("service" to PayloadShape.Pattern("[a-z_][a-z0-9_]{0,63}\\.[a-z_][a-z0-9_]{0,63}", 129),
                "entity_id" to PayloadShape.Entity, "service_data" to PayloadShape.ScalarMap(10)), setOf("service", "entity_id")),
        ) { j, _ ->
            val service = j["service"].string
            val entity = j["entity_id"].string
            if (service == null || entity == null) PluginError.Invalid("action")
            else if (actionAllowed(service, entity)) null else PluginError.Denied("service $service on $entity")
        }

        val condition = PayloadShape.Obj(
            mapOf("entity_id" to PayloadShape.Entity, "attribute" to PayloadShape.Str(64), "value" to PayloadShape.Scalar(100),
                "match_type" to PayloadShape.Enumeration(setOf("is", "not", "below", "above"))),
            setOf("entity_id", "value", "match_type"))

        val timeslot = PayloadShape.Obj(
            mapOf("start" to time, "stop" to PayloadShape.Nullable(time), "actions" to PayloadShape.Arr(action, 10),
                "conditions" to PayloadShape.Arr(condition, 10), "condition_type" to PayloadShape.Nullable(PayloadShape.Enumeration(setOf("and", "or"))),
                "track_conditions" to PayloadShape.Flag),
            setOf("start", "actions"))

        val edit = PayloadShape.Obj(
            mapOf("schedule_id" to PayloadShape.GrantedID, "name" to PayloadShape.Nullable(PayloadShape.Str(100)),
                "weekdays" to PayloadShape.Arr(PayloadShape.Enumeration(weekdays), 10), "timeslots" to PayloadShape.Arr(timeslot, 24),
                "repeat_type" to PayloadShape.Enumeration(setOf("repeat", "single", "pause")),
                "start_date" to PayloadShape.Nullable(date), "end_date" to PayloadShape.Nullable(date),
                "tags" to PayloadShape.Arr(PayloadShape.Str(50), 20)),
            setOf("schedule_id"))

        /** An action may only call a service of its own entity's domain, never one of the never-granted ones. */
        fun actionAllowed(service: String, entity: String): Boolean =
            PluginCapabilities.isServiceName(service) && PluginCapabilities.domain(service) == PluginCapabilities.domain(entity)
                && PluginCapabilities.neverGranted.none { service.startsWith(it) }

        private val ID = Regex("^[a-z0-9_]{1,64}$")

        /** One schedule as the card may see it, or null when it touches anything outside `allowed` (or has a shape the edit endpoint couldn't take back). */
        fun schedule(j: JSON, allowed: Set<String>): JSON? {
            val id = j["schedule_id"].string
            if (id == null || !ID.matches(id)) return null
            val switchID = j["entity_id"].string ?: return null
            val slots = j["timeslots"].array
            if (PluginCapabilities.domain(switchID) != "switch" || !PluginCapabilities.isEntityID(switchID) || slots.isNullOrEmpty() || slots.size > 24) return null
            val outSlots = ArrayList<JSON>()
            for (slot in slots) outSlots += timeslotOut(slot, allowed) ?: return null
            val o = LinkedHashMap<String, JSON>()
            o["schedule_id"] = JsonPrimitive(id)
            o["entity_id"] = JsonPrimitive(switchID)
            o["timeslots"] = JsonArray(outSlots)
            o["name"] = j["name"].string?.let { JsonPrimitive(PluginText.sanitize(it, 100, keepNewlines = false)) } ?: JsonNull
            o["enabled"] = JsonPrimitive(j["enabled"].bool ?: true)
            o["weekdays"] = JsonArray(j["weekdays"].array.orEmpty().mapNotNull { it.string }.filter { it in weekdays }.map { JsonPrimitive(it) })
            j["repeat_type"].string?.takeIf { it in setOf("repeat", "single", "pause") }?.let { o["repeat_type"] = JsonPrimitive(it) }
            for (k in listOf("start_date", "end_date")) {
                val v = j[k].string
                o[k] = if (v != null && date.validate(JsonPrimitive(v), emptySet()) == null) JsonPrimitive(v) else JsonNull
            }
            o["tags"] = JsonArray(j["tags"].array.orEmpty().mapNotNull { it.string }.take(20).map { JsonPrimitive(PluginText.sanitize(it, 50, keepNewlines = false)) })
            o["next_entries"] = JsonArray(j["next_entries"].array.orEmpty().mapNotNull { it.int }.take(24).map { JsonPrimitive(it) })
            o["timestamps"] = JsonArray(j["timestamps"].array.orEmpty().mapNotNull { it.string }.take(24).map { JsonPrimitive(PluginText.sanitize(it, 40, keepNewlines = false)) })
            return JsonObject(o)
        }

        private fun timeslotOut(j: JSON, allowed: Set<String>): JSON? {
            val start = j["start"].string
            val actions = j["actions"].array
            if (start == null || time.validate(JsonPrimitive(start), emptySet()) != null || actions.isNullOrEmpty() || actions.size > 10) return null
            val o = LinkedHashMap<String, JSON>()
            o["start"] = JsonPrimitive(start)
            val stop = j["stop"].string
            if (stop != null) {
                if (time.validate(JsonPrimitive(stop), emptySet()) != null) return null
                o["stop"] = JsonPrimitive(stop)
            } else o["stop"] = JsonNull
            val outActions = ArrayList<JSON>()
            for (a in actions) {
                val service = a["service"].string
                val entity = a["entity_id"].string
                if (service == null || entity == null || entity !in allowed || !actionAllowed(service, entity)) return null
                val ao = LinkedHashMap<String, JSON>()
                ao["service"] = JsonPrimitive(service)
                ao["entity_id"] = JsonPrimitive(entity)
                val d = a["service_data"]
                if (d != null && !d.isNull) {
                    if (PayloadShape.ScalarMap(10).validate(d, emptySet()) != null) return null
                    ao["service_data"] = d
                } else ao["service_data"] = JsonObject(emptyMap())
                outActions += JsonObject(ao)
            }
            o["actions"] = JsonArray(outActions)
            val keep: Map<String, (JSON) -> JSON?> = mapOf("entity_id" to { it }, "attribute" to { it }, "value" to { it }, "match_type" to { it })
            val outConditions = ArrayList<JSON>()
            for (c in j["conditions"].array.orEmpty()) {
                val picked = pick(c, keep)
                if (condition.validate(picked, allowed) != null) return null
                outConditions += picked
            }
            if (outConditions.size > 10) return null
            o["conditions"] = JsonArray(outConditions)
            o["condition_type"] = j["condition_type"].string?.takeIf { it == "and" || it == "or" }?.let { JsonPrimitive(it) } ?: JsonNull
            o["track_conditions"] = JsonPrimitive(j["track_conditions"].bool ?: false)
            return JsonObject(o)
        }

        /** Filtered schedules → their switches and ids. */
        fun grants(filtered: JSON): IntegrationProfile.Grants {
            val items = filtered.array ?: if (filtered.isNull) emptyList() else listOf(filtered)
            val entities = LinkedHashSet<String>()
            val ids = LinkedHashSet<String>()
            for (s in items) {
                s["entity_id"].string?.let { if (PluginCapabilities.domain(it) == "switch") entities += it }
                s["schedule_id"].string?.let { ids += it }
            }
            return IntegrationProfile.Grants(entities, ids)
        }
    }
}
