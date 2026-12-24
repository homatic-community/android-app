package com.istvanmakary.homatic.core.cards

import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.LogbookEntry
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.displayString
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.charts.entityList
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Locale date / time texts of the list cards (what iOS gets from `Date.FormatStyle`). */
object ListDateText {
    private fun hu(l: Locale) = l.language == "hu"

    /** "dec. 2." / "Dec 2". */
    fun monthDay(d: LocalDate, locale: Locale = Locale.getDefault()): String =
        d.format(DateTimeFormatter.ofPattern(if (hu(locale)) "MMM d." else "MMM d", locale))

    /** "december 3., csütörtök" / "Thursday, December 3". */
    fun weekdayMonthDay(d: LocalDate, locale: Locale = Locale.getDefault()): String =
        d.format(DateTimeFormatter.ofPattern(if (hu(locale)) "MMMM d., EEEE" else "EEEE, MMMM d", locale))

    /** "7:00" / "7:00 AM". */
    fun time(t: Instant, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String =
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(t.atZone(zone))

    /** A to-do item's due text (iOS `TodoListCard.dueText`). */
    fun due(s: String, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String = when (val d = TodoDue.parse(s, zone)) {
        is TodoDue.Raw -> d.text
        is TodoDue.Day -> monthDay(d.start.atZone(zone).toLocalDate(), locale)
        is TodoDue.DateTime -> monthDay(d.at.atZone(zone).toLocalDate(), locale) + ", " + time(d.at, zone, locale)
    }
}

/** todo-list: open items first, the completed ones apart. */
object TodoLogic {
    /** `todo.shopping_list` for the old shopping-list card (no entity: it is the built-in list). */
    fun entityID(config: JSON): String = config["entity"].string ?: "todo.shopping_list"

    fun isDone(item: JSON): Boolean = item["status"].string == "completed"
    fun split(items: List<JSON>): Pair<List<JSON>, List<JSON>> = items.filterNot(::isDone) to items.filter(::isDone)

    fun addData(text: String): Map<String, JSON>? = text.trim().takeIf { it.isNotEmpty() }?.let { mapOf("item" to JsonPrimitive(it)) }
    fun toggleData(uid: String, done: Boolean): Map<String, JSON> =
        mapOf("item" to JsonPrimitive(uid), "status" to JsonPrimitive(if (done) "needs_action" else "completed"))
}

/** calendar card: the coming week's events grouped by day. */
object CalendarLogic {
    data class Event(val calendar: String, val summary: String, val start: Instant, val end: Instant, val allDay: Boolean, val location: String?)

    fun entityIDs(config: JSON): List<String> = entityList(config["entities"]).map { it.id }

    /** (start, end) of the window: from the start of today, `days_to_show` (7) days. */
    fun window(config: JSON, now: Instant = Clock.now(), zone: ZoneId = ZoneId.systemDefault()): Pair<Instant, Instant> {
        val start = now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()
        val days = config["days_to_show"].double ?: 7.0
        return start to start.plusMillis((days * 86_400_000).toLong())
    }

    /** The events of one `calendar.get_events` response (`{id: {events: [...]}}`). */
    fun events(calendar: String, response: JSON?, zone: ZoneId = ZoneId.systemDefault()): List<Event> =
        response[calendar]["events"].array.orEmpty().mapNotNull { ev ->
            val s = ev["start"].string ?: return@mapNotNull null
            val e = ev["end"].string ?: return@mapNotNull null
            val (start, allDay) = CalendarDates.parse(s, zone) ?: return@mapNotNull null
            Event(calendar, ev["summary"].string ?: "", start, CalendarDates.parse(e, zone)?.first ?: start, allDay, ev["location"].string)
        }

    /** Days in order, each with its events (already sorted by start). */
    fun byDay(events: List<Event>, zone: ZoneId = ZoneId.systemDefault()): List<Pair<LocalDate, List<Event>>> =
        events.sortedBy { it.start }.groupBy { it.start.atZone(zone).toLocalDate() }.toSortedMap().map { it.key to it.value }

    fun dayTitle(day: LocalDate, now: Instant = Clock.now(), zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        val today = now.atZone(zone).toLocalDate()
        return when (day) {
            today -> tr("Today")
            today.plusDays(1) -> tr("Tomorrow")
            else -> ListDateText.weekdayMonthDay(day, locale)
        }
    }

    fun timeText(ev: Event, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        if (ev.allDay) return tr("All day")
        val t = "${ListDateText.time(ev.start, zone, locale)} – ${ListDateText.time(ev.end, zone, locale)}"
        return ev.location?.let { "$t · $it" } ?: t
    }

    /** The calendar's colour index in the card's list (unknown: the first). */
    fun colorIndex(calendar: String, ids: List<String>): Int = maxOf(0, ids.indexOf(calendar))
}

/** logbook card. */
object LogbookLogic {
    const val MAX_ROWS = 8

    fun entityIDs(config: JSON): List<String> {
        val j = config["entities"] ?: config["target"]["entity_id"]
        return entityList(j).map { it.id }
    }

    fun hours(config: JSON): Double = config["hours_to_show"].double ?: 24.0

    fun merge(all: List<LogbookEntry>): List<LogbookEntry> = all.sortedByDescending { it.`when` }

    /** "Door open · Closed" (the entity's name and what happened). */
    fun title(e: Entity, en: LogbookEntry): String = "${e.name} · ${en.message ?: Format.stateText(e, en.state)}"

    /** "1 hour ago · István". */
    fun caption(en: LogbookEntry, personName: (String) -> String?): String {
        val whenText = Format.relative(en.`when`)
        en.contextUserID?.let { u -> personName(u)?.let { return "$whenText · $it" } }
        en.contextName?.let { return "$whenText · $it" }
        return whenText
    }
}

/** area card: members, alerts, toggles and the climate summary. */
object AreaLogic {
    val toggleDomains = setOf("light", "switch", "fan")
    val alertClasses = setOf("moisture", "motion", "door", "window", "smoke", "gas", "occupancy")

    /** Entities in the area directly or through their device (registry rows `list_for_display`, devices `device_registry/list`). */
    fun memberIDs(areaID: String, registry: List<JSON>, devices: List<JSON>): List<String> {
        val devicesHere = devices.filter { it["area_id"].string == areaID }.mapNotNull { it["id"].string }.toSet()
        return registry.mapNotNull { r ->
            val id = r["ei"].string ?: return@mapNotNull null
            if (r["hb"].bool == true) return@mapNotNull null
            val a = r["ai"].string
            if (a != null) return@mapNotNull if (a == areaID) id else null
            if (r["di"].string?.let(devicesHere::contains) == true) id else null
        }.sorted()
    }

    fun toggles(es: List<Entity>) = es.filter { it.domain in toggleDomains }
    fun alerts(es: List<Entity>) = es.filter { it.domain == "binary_sensor" && it.state == "on" && it.deviceClass in alertClasses }
    fun average(es: List<Entity>): Double? = es.mapNotNull { it.numericState }.let { v -> if (v.isEmpty()) null else v.sum() / v.size }
    fun temperature(es: List<Entity>) = average(es.filter { it.domain == "sensor" && it.deviceClass == "temperature" })
    fun humidity(es: List<Entity>) = average(es.filter { it.domain == "sensor" && it.deviceClass == "humidity" })

    /** "21,5 °C · 48 %" or null. */
    fun summary(temp: Double?, hum: Double?): String? =
        listOfNotNull(temp?.let { "${Format.numberText(it, "", 1)} °C" }, hum?.let { "${Format.numberText(it, "", 0)} %" })
            .takeIf { it.isNotEmpty() }?.joinToString(" · ")

    /** The `lovelaceActions` config: `navigation_path` becomes a navigate tap action. */
    fun actionConfig(config: JSON): JSON =
        config["navigation_path"].string?.let { json(mapOf("tap_action" to mapOf("action" to "navigate", "navigation_path" to it))) } ?: config
}

/** Template cards: when a string needs HA to render it, and auto-entities' result handling. */
object TemplateLogic {
    /** Plain text without `{{` / `{%` is its own result (no subscription). */
    fun isTemplate(s: String): Boolean = s.contains("{{") || s.contains("{%")

    /** `variables` of a card template: the card's entity as `entity` and `config.entity`. */
    fun variables(entityID: String?): Map<String, JSON> =
        if (entityID == null) emptyMap() else mapOf("entity" to JsonPrimitive(entityID), "config" to json(mapOf("entity" to entityID)))

    /** The wrapped `entities` / `glance` card gets the result as its entities. */
    fun wrapperConfig(config: JSON, items: List<JSON>): JSON? {
        val wrapper = config["card"] ?: return null
        val t = wrapper["type"].string
        if (t != "entities" && t != "glance") return null
        return JsonObject((wrapper.obj ?: emptyMap()) + ("entities" to JsonArray(items)))
    }

    /** The template result (a list, a JSON text or comma separated ids) as card configs. */
    fun autoEntitiesItems(config: JSON, value: JSON?): List<JSON> {
        var raw: List<JSON> = emptyList()
        val s = value.string
        if (value.array != null) raw = value.array!!
        else if (s != null) {
            val parsed = runCatching { parseJson(s) }.getOrNull()?.array
            raw = parsed ?: s.split(",").map { JsonPrimitive(it.trim()) }
        }
        val wrapperType = config["card"]["type"].string
        return raw.mapNotNull { item ->
            if (wrapperType == "entities" || wrapperType == "glance") return@mapNotNull item
            if (item["type"] != null) return@mapNotNull item
            item["entity"].string?.let { id -> return@mapNotNull JsonObject((item.obj ?: emptyMap()) + mapOf("type" to JsonPrimitive("tile"), "entity" to JsonPrimitive(id))) }
            item.string?.takeIf { it.contains(".") }?.let { return@mapNotNull json(mapOf("type" to "tile", "entity" to it)) }
            null
        }
    }

    /** Result text of a template (empty while nothing arrived). */
    fun text(value: JSON?): String = value?.displayString ?: ""
}
