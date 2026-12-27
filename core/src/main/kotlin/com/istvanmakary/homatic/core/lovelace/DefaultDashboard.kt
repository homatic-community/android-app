package com.istvanmakary.homatic.core.lovelace

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.isNull
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.string
import java.text.Normalizer

/**
 * The frontend's `original-states` strategy (`generate-lovelace-config.ts`): the auto-generated default dashboard of a
 * server where nobody took control of it. Pure, so iOS and Android generate the same config (`fixtures/parity/strategy.json`).
 *
 * Input is what the server answers, gathered by `HAStore.defaultDashboardInput()`:
 * - `states`: id → `{s, a}`; `entities`: `config/entity_registry/list_for_display` rows; `devices` / `areas`: the
 *   device / area registry lists (areas in registry order); `titles`: domain → integration title (`component.<d>.title`);
 * - `energy`: `energy/get_prefs` or null; `strings`: `helpers`, `energy`, `device` (unnamed device) in the app's language.
 *
 * Differences from the frontend: entity names in device sections are the friendly name without the device name (the
 * frontend's `{type: "entity"}` name), no `geo_location` map card and no empty-state card.
 */
object DefaultDashboard {
    val hiddenDomains = setOf(
        "ai_task", "automation", "configurator", "device_tracker", "event", "geo_location", "notify", "persistent_notification",
        "script", "sun", "tag", "todo", "zone", "assist_satellite", "conversation", "stt", "tts",
    )
    val hiddenPlatforms = setOf("backup", "mobile_app")
    /** Rows of these domains go after the controllable ones. */
    val sensorDomains = setOf("sensor", "binary_sensor", "calendar", "camera", "device_tracker", "image", "weather")
    /** Merged into one "Helpers" section, in this order. */
    val helperDomains = listOf("input_boolean", "input_button", "input_text", "input_number", "input_datetime", "input_select",
        "counter", "timer", "schedule")

    fun generate(input: JSON): JSON = jsonOf("views" to listOf(Generator(input).view()))

    /**
     * The frontend's `stringCompare` (Intl.Collator, numeric) as both apps can do it the same way: case and accents
     * folded, digit runs compared as numbers.
     */
    fun compare(a: String, b: String): Int {
        val x = fold(a); val y = fold(b)
        var i = 0; var j = 0
        fun digit(c: Char) = c in '0'..'9'
        while (i < x.length && j < y.length) {
            if (digit(x[i]) && digit(y[j])) {
                var ei = i; var ej = j
                while (ei < x.length && digit(x[ei])) ei++
                while (ej < y.length && digit(y[ej])) ej++
                val n = x.substring(i, ei).trimStart('0'); val m = y.substring(j, ej).trimStart('0')
                if (n.length != m.length) return if (n.length < m.length) -1 else 1
                if (n != m) return if (n < m) -1 else 1
                i = ei; j = ej
            } else {
                if (x[i] != y[j]) return if (x[i] < y[j]) -1 else 1
                i++; j++
            }
        }
        val rx = x.length - i; val ry = y.length - j
        return if (rx == ry) 0 else if (rx < ry) -1 else 1
    }

    private val MARKS = Regex("\\p{Mn}+")
    private fun fold(s: String) = MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase()

    /** Stable sort by [compare] of the key. */
    fun <T> sorted(items: List<T>, key: (T) -> String): List<T> = items.sortedWith { a, b -> compare(key(a), key(b)) }

    private class Generator(input: JSON) {
        val states: Map<String, JSON> = input["states"].obj.orEmpty()
        val rows: List<JSON> = input["entities"].array.orEmpty()
        val deviceList: List<JSON> = input["devices"].array.orEmpty()
        val devices: Map<String, JSON> = deviceList.mapNotNull { d -> d["id"].string?.let { it to d } }.reversed().toMap()
        val areas: List<JSON> = input["areas"].array.orEmpty()
        val titles: Map<String, JSON> = input["titles"].obj.orEmpty()
        val strings: JSON? = input["strings"]
        val energy: JSON? = input["energy"]?.takeIf { !it.isNull }

        fun domain(id: String) = id.substringBefore('.')
        fun name(id: String) = states[id]["a"]["friendly_name"].string ?: id

        fun view(): JSON {
            // Registry rows of hidden (or diagnostic / config, or backup / mobile app) entities: not shown.
            val hidden = HashSet<String>()
            for (r in rows) {
                val id = r["ei"].string ?: continue
                if (set(r["ec"]) || set(r["hb"]) || r["pl"].string in hiddenPlatforms) hidden += id
            }
            val visible = states.keys.sorted().filter { domain(it) !in hiddenDomains && it !in hidden }
            val visibleSet = visible.toSet()

            // Into its area (its own, else its device's), else its device; a device of one entity stays in the rest.
            val areaIDs = areas.mapNotNull { it["area_id"].string }.toSet()
            val byArea = LinkedHashMap<String, MutableList<String>>()
            val byDevice = LinkedHashMap<String, MutableList<String>>()
            val placed = HashSet<String>()
            for (r in rows) {
                val id = r["ei"].string ?: continue
                if (id !in visibleSet || id in placed) continue
                val device = r["di"].string?.takeIf { devices.containsKey(it) }
                val area = r["ai"].string ?: device?.let { devices[it]["area_id"].string }
                if (area != null && area in areaIDs) {
                    byArea.getOrPut(area) { mutableListOf() } += id; placed += id
                } else if (device != null) {
                    byDevice.getOrPut(device) { mutableListOf() } += id; placed += id
                }
            }
            for ((d, ids) in byDevice.entries.toList()) if (ids.size == 1) { byDevice.remove(d); placed -= ids[0] }
            val others = visible.filter { it !in placed }

            // Old-style groups get their own card; their members leave the rest.
            val groups = others.filter { domain(it) == "group" }
            fun membersOf(g: String) = states[g]["a"]["entity_id"].array.orEmpty().mapNotNull { it.string }
            val members = groups.flatMap(::membersOf).toSet()
            val ungrouped = others.filter { domain(it) != "group" && it !in members }
            val groupCards = groups.sortedBy { states[it]["a"]["order"].double ?: Double.POSITIVE_INFINITY }.flatMap { g ->
                cards(membersOf(g).filter { states.containsKey(it) },
                    mapOf("title" to name(g), "show_header_toggle" to (states[g]["a"]["control"].string != "hidden")))
            }

            val areaCards = areas.flatMap { a ->
                val id = a["area_id"].string ?: return@flatMap emptyList()
                val ids = byArea[id]
                if (ids.isNullOrEmpty()) emptyList() else cards(ids, mapOf("title" to (a["name"].string ?: id)))
            }

            val deviceOrder = deviceList.mapNotNull { it["id"].string }.filter { byDevice.containsKey(it) }
            val deviceCards = sorted(deviceOrder, ::deviceName).flatMap { d ->
                val title = deviceName(d)
                cards(byDevice[d].orEmpty(), mapOf("title" to title.ifEmpty { strings["device"].string ?: "" }), strip = title)
            }

            val energyCards = if (energy != null && energy["energy_sources"].array.orEmpty().any(::isGrid))
                listOf(jsonOf("title" to (strings["energy"].string ?: ""), "type" to "energy-distribution", "link_dashboard" to true))
            else emptyList()

            val all = areaCards + groupCards + energyCards + domainCards(ungrouped) + deviceCards
            return jsonOf("path" to "default_view", "title" to "Home", "cards" to all)
        }

        fun set(j: JSON?): Boolean = j != null && !j.isNull && j.bool != false

        fun deviceName(id: String): String = devices[id]["name_by_user"].string ?: devices[id]["name"].string ?: ""

        fun isGrid(s: JSON): Boolean =
            s["type"].string == "grid" && (s["stat_energy_from"].string != null || s["flow_from"].array.orEmpty().isNotEmpty())

        /** The rest by domain: people first, then the domains (helpers merged) by title. */
        fun domainCards(ids: List<String>): List<JSON> {
            val byDomain = HashMap<String, MutableList<String>>()
            for (id in ids) byDomain.getOrPut(if (domain(id) in helperDomains) "_helpers" else domain(id)) { mutableListOf() } += id
            val out = mutableListOf<JSON>()
            byDomain.remove("person")?.let { people ->
                val sortedPeople = sorted(people, ::name)
                out += if (sortedPeople.size == 1) jsonOf("type" to "entities", "entities" to listOf(sortedPeople[0]))
                else jsonOf("type" to "grid", "square" to true, "columns" to 3, "cards" to sortedPeople.map { p ->
                    val c = mutableMapOf<String, Any?>("type" to "picture-entity", "entity" to p, "aspect_ratio" to "1", "show_name" to false)
                    states[p]["a"]["entity_picture"].string?.let { c["image"] = it }
                    c
                })
            }
            fun title(d: String) = if (d == "_helpers") strings["helpers"].string ?: "Helpers" else titles[d].string ?: d
            for (d in sorted(byDomain.keys.sorted(), ::title)) {
                val list = byDomain[d].orEmpty()
                val members = if (d == "_helpers") helperDomains.flatMap { h -> sorted(list.filter { domain(it) == h }, ::name) }
                else sorted(list, ::name)
                out += cards(members, mapOf("title" to title(d)))
            }
            return out
        }

        private class Row(val id: String, val row: Any, val name: String)

        /**
         * `computeCards`: special domains get their own card, the rest are rows of one entities card (scenes in its
         * footer); more than one card is wrapped in a one-column grid. `strip` (a device's name) is cut from row names.
         */
        fun cards(ids: List<String>, options: Map<String, Any?>, strip: String? = null, footers: Boolean = true): List<JSON> {
            val cards = mutableListOf<JSON>()
            val rows = mutableListOf<Row>()
            val footer = mutableListOf<JSON>()
            for (id in ids) {
                when (domain(id)) {
                    "alarm_control_panel" -> cards += jsonOf("type" to "alarm-panel", "entity" to id)
                    "camera" -> cards += jsonOf("type" to "picture-entity", "entity" to id)
                    "image" -> cards += jsonOf("type" to "picture", "image_entity" to id)
                    "climate" -> {
                        val modes = states[id]["a"]["hvac_modes"].array
                        cards += if (modes != null && modes.size > 1)
                            jsonOf("type" to "thermostat", "entity" to id,
                                "features" to listOf(mapOf("type" to "climate-hvac-modes", "hvac_modes" to modes)))
                        else jsonOf("type" to "thermostat", "entity" to id)
                    }
                    "humidifier" -> cards += jsonOf("type" to "humidifier", "entity" to id, "features" to listOf(mapOf("type" to "humidifier-toggle")))
                    "media_player" -> cards += jsonOf("type" to "media-control", "entity" to id)
                    "plant" -> cards += jsonOf("type" to "plant-status", "entity" to id)
                    "weather" -> cards += jsonOf("type" to "weather-forecast", "entity" to id, "show_forecast" to false)
                    else -> if (footers && domain(id) in setOf("scene", "script")) {
                        footer += jsonOf("entity" to id, "show_icon" to true, "show_name" to true)
                    } else {
                        val full = name(id)
                        if (!strip.isNullOrEmpty() && full.length > strip.length && full.startsWith(strip)) {
                            val short = full.substring(strip.length).trim()
                            rows += if (short.isEmpty()) Row(id, id, full) else Row(id, mapOf("entity" to id, "name" to short), short)
                        } else rows += Row(id, id, full)
                    }
                }
            }
            if (rows.isEmpty() && footer.isNotEmpty()) return cards(ids, options, strip, footers = false)
            val ordered = rows.sortedWith { a, b ->
                val sa = domain(a.id) in sensorDomains; val sb = domain(b.id) in sensorDomains
                if (sa != sb) (if (sa) 1 else -1) else compare(a.name, b.name)
            }.map { it.row }
            if (ordered.isNotEmpty() || footer.isNotEmpty()) {
                val card = linkedMapOf<String, Any?>("type" to "entities", "entities" to ordered)
                card.putAll(options)
                if (footer.isNotEmpty()) card["footer"] = mapOf("type" to "buttons", "entities" to footer)
                cards.add(0, com.istvanmakary.homatic.core.json(card))
            }
            return if (cards.size < 2) cards else listOf(jsonOf("type" to "grid", "square" to false, "columns" to 1, "cards" to cards))
        }
    }
}
