package com.istvanmakary.homatic.core.lovelace

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.isNull
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.string
import kotlinx.serialization.json.JsonPrimitive

/**
 * The frontend's `areas` and `home` dashboard strategies (`strategies/areas`, `strategies/home`) with their view
 * strategies expanded right away. Pure like [DefaultDashboard], from the same input plus:
 * - `floors`: the floor registry list; `predicted`: `usage_prediction/common_control` entities, null when not loaded;
 * - `config`: the dashboard's `strategy` object (display options, favourites, hidden entities);
 * - `strings`: headings in the app's language ([stringKeys]).
 * Entities go in id order (the frontend: the order the states arrived in). Shared vectors: `fixtures/parity/strategy.json`.
 *
 * Differences from the frontend: no links to its own panels (/light, /climate, /security, /config…) and no admin
 * buttons; the home overview has no summary, alert, repairs, updates or shortcut cards and no sidebar – the weather
 * tile is its only summary, shown on every width; empty states are markdown cards; device names are cut from tile and
 * row names instead of `name: {type: entity}`; the home area view has no spacer section before the device sections.
 */
object AreaStrategies {
    val stringKeys = listOf(
        "areas", "other_areas", "lights", "covers", "climate", "media_players", "security", "actions", "others",
        "devices", "favorites", "summaries", "weather", "welcome", "welcome_title", "welcome_content", "scenes",
        "automations", "unnamed_device", "on", "off", "other_media_players", "no_devices_title", "no_devices_content",
        "all_organized_title", "all_organized_content",
    )

    /** `areas`: an overview of area cards by floor, and a subview per area with its entities in groups. */
    fun areas(input: JSON): JSON {
        val h = Home(input)
        val config = input["config"] ?: jsonOf()
        val shown = h.areas(strings(config["areas_display"]["hidden"]), strings(config["areas_display"]["order"]))
        val views = mutableListOf(view(mapOf("icon" to "mdi:home", "path" to "home"), h.areasOverview(config, shown)))
        for (a in shown) {
            val id = a["area_id"].string ?: ""
            views += view(mapOf("title" to (a["name"] ?: json(id)), "path" to "areas-$id", "subview" to true),
                h.areaView(id, config["areas_options"][id]["groups_options"]))
        }
        return jsonOf("views" to views)
    }

    /** `home`: an overview (favourites, weather, area cards by floor), a subview per area, media players, other devices. */
    fun home(input: JSON): JSON {
        val h = Home(input)
        val config = input["config"] ?: jsonOf()
        val views = mutableListOf(view(mapOf("icon" to "mdi:home", "path" to "overview"), h.homeOverview(config)))
        for (a in h.areaList) {
            val id = a["area_id"].string ?: ""
            views += view(mapOf("title" to (a["name"] ?: json(id)), "path" to "areas-$id", "subview" to true), h.homeArea(id, config))
        }
        views += view(mapOf("title" to h.s("media_players"), "path" to "media-players", "subview" to true, "icon" to "mdi:multimedia"),
            h.homeMediaPlayers())
        views += view(mapOf("title" to h.s("devices"), "path" to "other-devices", "subview" to true, "icon" to "mdi:devices"),
            h.homeOtherDevices())
        return jsonOf("views" to views)
    }

    private fun view(base: Map<String, Any?>, generated: JSON): JSON = json(base + generated.obj.orEmpty())

    fun strings(j: JSON?): List<String>? = j.array?.mapNotNull { it.string }

    /** The frontend's `orderCompare`: listed ids first in list order, the rest after, in their own order. */
    fun ordered(ids: List<String>, order: List<String>): List<String> =
        ids.sortedBy { order.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } }

    fun floorIcon(floor: JSON?): String {
        floor["icon"].string?.let { return it }
        return when (floor["level"].int) {
            0 -> "mdi:home-floor-0"
            1 -> "mdi:home-floor-1"
            2 -> "mdi:home-floor-2"
            3 -> "mdi:home-floor-3"
            -1 -> "mdi:home-floor-negative-1"
            else -> "mdi:home"
        }
    }

    /** `generateEntityFilter`'s options; `matchNoArea` with a null [area] matches entities without an area. */
    class Filter(
        vararg domains: String,
        deviceClasses: List<String>? = null,
        val area: String? = null,
        val matchArea: Boolean = false,
        category: String? = "none",
        val hiddenPlatforms: Set<String>? = null,
        val hiddenDomains: Set<String>? = null,
    ) {
        val domains: Set<String>? = if (domains.isEmpty()) null else domains.toSet()
        val deviceClasses: Set<String>? = deviceClasses?.toSet()
        val categories: Set<String>? = category?.let { setOf(it) }
    }

    val lightFilters = listOf(Filter("light"))
    val climateFilters = listOf(
        Filter("climate"), Filter("humidifier"), Filter("fan"), Filter("water_heater"),
        Filter("cover", deviceClasses = listOf("awning", "blind", "curtain", "shade", "shutter", "window", "none")),
        Filter("binary_sensor", deviceClasses = listOf("window")),
    )
    val securityFilters = listOf(
        Filter("camera"), Filter("alarm_control_panel"), Filter("lock"),
        Filter("cover", deviceClasses = listOf("door", "garage", "gate", "window")),
        Filter("binary_sensor", deviceClasses = listOf("lock", "door", "window", "garage_door", "opening", "carbon_monoxide", "gas",
            "glass_break", "moisture", "safety", "smoke", "tamper")),
        Filter("binary_sensor", deviceClasses = listOf("tamper"), category = "diagnostic"),
    )
    val mediaPlayerFilters = listOf(Filter("media_player"))
    val otherDevicesFilter = Filter(
        matchArea = true, category = null,
        hiddenPlatforms = setOf("automation", "script", "hassio", "backup", "mobile_app", "zone", "person"),
        hiddenDomains = setOf("ai_task", "automation", "configurator", "device_tracker", "event", "geo_location", "notify",
            "persistent_notification", "script", "sun", "tag", "todo", "zone", "assist_satellite", "conversation", "stt", "tts"),
    )

    /** The area-controls buttons of the areas overview (no switches: nobody knows what they switch). */
    val areaControls: List<Pair<String, Filter>> = listOf("light" to Filter("light"), "fan" to Filter("fan")) +
        listOf("shutter", "blind", "curtain", "shade", "awning", "garage", "gate", "door", "window", "damper")
            .map { "cover-$it" to Filter("cover", deviceClasses = listOf(it)) }

    /** The registries and states the strategies read, with the frontend's entity context. */
    class Home(input: JSON) {
        val states: Map<String, JSON> = input["states"].obj.orEmpty()
        val ids: List<String> = states.keys.sorted()
        val rows: Map<String, JSON> = LinkedHashMap<String, JSON>().also { m ->
            for (r in input["entities"].array.orEmpty()) r["ei"].string?.let { m.putIfAbsent(it, r) }
        }
        val devices: Map<String, JSON> = LinkedHashMap<String, JSON>().also { m ->
            for (d in input["devices"].array.orEmpty()) d["id"].string?.let { m.putIfAbsent(it, d) }
        }
        val areaList: List<JSON> = input["areas"].array.orEmpty()
        val areaByID: Map<String, JSON> = LinkedHashMap<String, JSON>().also { m ->
            for (a in areaList) a["area_id"].string?.let { m.putIfAbsent(it, a) }
        }
        val floorList: List<JSON> = input["floors"].array.orEmpty()
        val predicted: List<String>? = input["predicted"]?.takeIf { !it.isNull }?.let { strings(it).orEmpty() }
        private val stringTable: JSON? = input["strings"]

        fun s(key: String): String = stringTable[key].string ?: key
        fun domain(id: String) = id.substringBefore('.')
        fun attr(id: String, key: String): JSON? = states[id]["a"][key]

        fun deviceID(id: String): String? = rows[id]["di"].string?.takeIf { devices.containsKey(it) }

        /** The entity's own area, else its device's – when that area exists. */
        fun areaID(id: String): String? {
            val a = rows[id]["ai"].string ?: deviceID(id)?.let { devices[it]["area_id"].string }
            return a?.takeIf { areaByID.containsKey(it) }
        }

        /** `list_for_display` sends the category as an index: 0 config, 1 diagnostic. */
        fun category(id: String): String {
            val ec = rows[id]["ec"] as? JsonPrimitive ?: return "none"
            if (ec.isString) return ec.content
            return when (ec.double) { 0.0 -> "config"; 1.0 -> "diagnostic"; else -> "none" }
        }

        fun isHidden(id: String): Boolean {
            val h = rows[id]["hb"] ?: return false
            return !h.isNull && h.bool != false
        }

        fun matches(id: String, f: Filter): Boolean {
            if (!states.containsKey(id)) return false
            val d = domain(id)
            if (f.domains != null && d !in f.domains) return false
            if (f.hiddenDomains != null && d in f.hiddenDomains) return false
            if (f.deviceClasses != null && (attr(id, "device_class").string ?: "none") !in f.deviceClasses) return false
            if (isHidden(id)) return false
            if (f.matchArea && areaID(id) != f.area) return false
            if (f.categories != null && category(id) !in f.categories) return false
            if (f.hiddenPlatforms != null) {
                val r = rows[id] ?: return false
                val pl = r["pl"].string
                if (pl != null && pl in f.hiddenPlatforms) return false
            }
            return true
        }

        /** `findEntities`: filter by filter, each match once. */
        fun find(filters: List<Filter>, list: List<String>? = null, excluding: List<String>? = null): List<String> {
            val seen = HashSet<String>()
            val out = mutableListOf<String>()
            val excluded = excluding.orEmpty().toSet()
            for (f in filters) for (id in list ?: ids) {
                if (id !in seen && id !in excluded && matches(id, f)) { seen += id; out += id }
            }
            return out
        }

        fun areas(hidden: List<String>?, order: List<String>?): List<JSON> {
            val shown = areaList.filter { (it["area_id"].string ?: "") !in hidden.orEmpty() }
            if (order == null) return shown
            val byID = LinkedHashMap<String, JSON>().also { m -> for (a in shown) a["area_id"].string?.let { m.putIfAbsent(it, a) } }
            return ordered(shown.mapNotNull { it["area_id"].string }, order).mapNotNull { byID[it] }
        }

        /** The device's name, else "Unnamed device". */
        fun deviceName(id: String): String =
            (devices[id]["name_by_user"].string ?: devices[id]["name"].string ?: "").ifEmpty { s("unnamed_device") }

        /** Friendly name without its device's name in front, null when nothing is left to cut. */
        fun shortName(id: String): String? {
            val d = deviceID(id) ?: return null
            val full = attr(id, "friendly_name").string ?: return null
            val dev = devices[d]["name_by_user"].string ?: devices[d]["name"].string ?: ""
            if (dev.isEmpty() || full.length <= dev.length || !full.startsWith(dev)) return null
            return full.substring(dev.length).trim().ifEmpty { null }
        }

        fun heading(text: String, icon: String? = null, style: String? = null): MutableMap<String, Any?> {
            val h = linkedMapOf<String, Any?>("type" to "heading", "heading" to text)
            if (icon != null) h["icon"] = icon
            if (style != null) h["heading_style"] = style
            return h
        }

        /** `computeAreaTileCardConfig(hass, true)`: cameras as pictures, the rest as tiles with their main control. */
        fun tile(id: String): MutableMap<String, Any?> {
            if (domain(id) == "camera") {
                return linkedMapOf("type" to "picture-entity", "entity" to id, "show_state" to false, "show_name" to false,
                    "grid_options" to mapOf("columns" to 6, "rows" to 2))
            }
            val c = linkedMapOf<String, Any?>("type" to "tile", "entity" to id)
            feature(id)?.let { c["features"] = listOf(mapOf("type" to it)) }
            return c
        }

        fun feature(id: String): String? {
            val sf = (attr(id, "supported_features").double ?: 0.0).toInt()
            return when (domain(id)) {
                "light" -> {
                    val modes = strings(attr(id, "supported_color_modes")).orEmpty().toSet()
                    if (modes.intersect(setOf("hs", "xy", "rgb", "rgbw", "rgbww", "color_temp", "brightness", "white")).isEmpty()) null
                    else "light-brightness"
                }
                "cover" -> if (sf and 3 != 0) "cover-open-close" else null
                "climate" -> if (sf and 3 != 0) "target-temperature" else null
                "water_heater" -> if (sf and 1 != 0) "target-temperature" else null
                "fan" -> if (sf and 1 != 0) "fan-speed" else null
                "alarm_control_panel" -> "alarm-modes"
                "lock" -> "lock-commands"
                else -> null
            }
        }

        fun sensorBadges(area: JSON): List<Any> {
            val badges = mutableListOf<Any>()
            area["temperature_entity_id"].string?.let { badges += mapOf("entity" to it, "type" to "entity", "color" to "red") }
            area["humidity_entity_id"].string?.let { badges += mapOf("entity" to it, "type" to "entity", "color" to "indigo") }
            return badges
        }

        /** 2–3 columns by the number of sections; a single section spans two. */
        fun sectionsView(sections: List<MutableMap<String, Any?>>, badges: List<Any>? = null): JSON {
            if (sections.size == 1) sections[0]["column_span"] = 2
            val v = linkedMapOf<String, Any?>("type" to "sections", "header" to mapOf("badges_position" to "bottom"),
                "max_columns" to sections.size.coerceIn(2, 3), "sections" to sections)
            if (badges != null) v["badges"] = badges
            return json(v)
        }

        fun emptyState(title: String, content: String): JSON =
            jsonOf("type" to "panel", "cards" to listOf(mapOf("type" to "markdown", "content" to "## $title\n\n$content")))

        // areas

        fun areasOverview(config: JSON, shown: List<JSON>): JSON {
            val floors = strings(config["floors_display"]["order"])?.let { order ->
                val byID = LinkedHashMap<String, JSON>().also { m -> for (f in floorList) f["floor_id"].string?.let { m.putIfAbsent(it, f) } }
                ordered(floorList.mapNotNull { it["floor_id"].string }, order).mapNotNull { byID[it] }
            } ?: floorList
            val unassigned = "__unassigned__"
            val groups = (floors + jsonOf("floor_id" to unassigned, "name" to s("other_areas"))).mapNotNull { f ->
                val id = f["floor_id"].string
                val inFloor = shown.filter { a ->
                    val fid = a["floor_id"].string ?: ""
                    if (fid.isEmpty()) id == unassigned else fid == id
                }
                if (inFloor.isEmpty()) null else f to inFloor
            }
            val sections = groups.map { (floor, areas) ->
                val isRest = floor["floor_id"].string == unassigned
                val title = if (groups.size == 1 && isRest) s("areas") else floor["name"].string ?: ""
                val cards = areas.map { areaCard(it, config["areas_options"][it["area_id"].string ?: ""]) }
                mapOf("max_columns" to 3, "type" to "grid",
                    "cards" to listOf(heading(title, floorIcon(if (isRest) null else floor), "title")) + cards)
            }
            return jsonOf("type" to "sections", "max_columns" to 3, "sections" to sections)
        }

        fun areaCard(area: JSON, options: JSON?): JSON {
            val id = area["area_id"].string ?: ""
            val groupsOptions = options["groups_options"]
            val hidden = groupsOptions.obj.orEmpty().keys.sorted().flatMap { strings(groupsOptions[it]["hidden"]).orEmpty() }
            val inArea = ids.filter { rows.containsKey(it) && areaID(it) == id && it !in hidden }
            val controls = areaControls.filter { (_, f) -> inArea.any { matches(it, f) } }.map { it.first }
            val sensors = mutableListOf<String>()
            if (area["temperature_entity_id"].string != null) sensors += "temperature"
            if (area["humidity_entity_id"].string != null) sensors += "humidity"
            val large = options["card_size"].string == "large"
            return jsonOf("type" to "area", "area" to id, "display_type" to if (large) "camera" else "compact",
                "sensor_classes" to sensors, "exclude_entities" to hidden,
                "features" to if (controls.isEmpty()) emptyList() else listOf(mapOf("type" to "area-controls", "controls" to controls)),
                "grid_options" to mapOf("rows" to if (large) 4 else 1, "columns" to 12), "features_position" to "inline",
                "navigation_path" to "areas-$id")
        }

        fun areaView(id: String, groups: JSON?): JSON {
            val area = areaByID[id] ?: return jsonOf("type" to "sections", "sections" to emptyList<Any>())
            fun f(vararg d: String, deviceClasses: List<String>? = null) = Filter(*d, deviceClasses = deviceClasses, area = id, matchArea = true)
            val all = listOf(
                Triple("lights", "mdi:lamps", listOf(f("light"))),
                Triple("covers", "mdi:blinds-horizontal", listOf(f("cover"), f("binary_sensor", deviceClasses = listOf("door", "garage_door", "window")))),
                Triple("climate", "mdi:home-thermometer", listOf(f("climate"), f("humidifier"), f("water_heater"), f("fan"))),
                Triple("media_players", "mdi:multimedia", listOf(f("media_player"))),
                Triple("security", "mdi:security", listOf(f("alarm_control_panel"), f("lock"), f("camera"))),
                Triple("actions", "mdi:robot", listOf(f("script", "scene"), f("automation"))),
                Triple("others", "mdi:shape", listOf(f("vacuum"), f("lawn_mower"), f("valve"), f("switch", "button", "input_boolean", "input_button"),
                    f("select", "number", "input_select", "input_number", "counter", "timer", "timer_list"))),
            )
            val sections = all.mapNotNull { (key, icon, filters) ->
                var list = find(filters).filter { it !in strings(groups[key]["hidden"]).orEmpty() }
                strings(groups[key]["order"])?.let { list = ordered(list, it) }
                if (list.isEmpty()) null
                else linkedMapOf<String, Any?>("type" to "grid", "cards" to listOf(heading(s(key), icon)) + list.map(::tile))
            }
            return sectionsView(sections, sensorBadges(area))
        }

        // home

        /** Floors in registry order with their areas, then the areas without a floor. */
        fun hierarchy(): Pair<List<Pair<JSON, List<String>>>, List<String>> {
            val floors = floorList.map { f ->
                val fid = f["floor_id"].string
                f to areaList.filter { fid != null && it["floor_id"].string == fid }.mapNotNull { it["area_id"].string }
            }
            val rest = areaList.filter { (it["floor_id"].string ?: "").isEmpty() }.mapNotNull { it["area_id"].string }
            return floors to rest
        }

        fun homeAreaCard(id: String): JSON = jsonOf("type" to "area", "area" to id, "display_type" to "compact",
            "sensor_classes" to if (areaByID[id]["temperature_entity_id"].string != null) listOf("temperature") else emptyList(),
            "tap_action" to mapOf("action" to "navigate", "navigation_path" to "areas-$id"), "vertical" to true,
            "grid_options" to mapOf("rows" to 2, "columns" to 4))

        fun homeOverview(config: JSON): JSON {
            val (floors, rest) = hierarchy()
            val floorCount = floors.size + if (rest.isEmpty()) 0 else 1
            val hasOtherDevices = ids.any { matches(it, otherDevicesFilter) && category(it) == "none" && deviceID(it) != null }

            val floorSections = mutableListOf<Any>()
            for ((floor, areas) in floors) {
                if (areas.isEmpty()) continue
                val title = if (floorCount > 1) floor["name"].string ?: "" else s("areas")
                floorSections += mapOf("type" to "grid", "column_span" to 3,
                    "cards" to listOf(heading(title, floorIcon(floor), "title")) + areas.map(::homeAreaCard))
            }
            if (rest.isNotEmpty() || hasOtherDevices) {
                val cards = rest.map(::homeAreaCard).toMutableList<Any>()
                if (hasOtherDevices) {
                    cards += mapOf("type" to "tile", "entity" to "zone.home", "vertical" to true, "name" to s("devices"),
                        "icon" to "mdi:devices", "hide_state" to true,
                        "tap_action" to mapOf("action" to "navigate", "navigation_path" to "other-devices"),
                        "grid_options" to mapOf("rows" to 2, "columns" to 4))
                }
                val title = when {
                    floors.isEmpty() && rest.isEmpty() -> null
                    floors.isEmpty() -> s("areas")
                    rest.isEmpty() -> s("devices")
                    else -> s("other_areas")
                }
                floorSections += mapOf("type" to "grid", "column_span" to 3,
                    "cards" to listOfNotNull(title?.let { heading(it, style = "title") }) + cards)
            }

            val favourites = strings(config["favorite_entities"]).orEmpty().filter { states.containsKey(it) }
            val favouritesSection = favouritesSection(favourites, config)

            val weather = ids.firstOrNull { matches(it, Filter("weather")) }
            val summary = weather?.let { w ->
                mapOf("type" to "grid", "column_span" to 3, "cards" to listOf(heading(s("summaries"), style = "title"),
                    mapOf("type" to "tile", "entity" to w, "name" to s("weather"), "state_content" to listOf("temperature", "state"),
                        "grid_options" to mapOf("columns" to 6))))
            }

            if (floorSections.isEmpty() && favouritesSection == null && summary == null) {
                return emptyState(s("welcome_title"), s("welcome_content"))
            }
            val view = linkedMapOf<String, Any?>("type" to "sections", "max_columns" to 3,
                "sections" to listOfNotNull(favouritesSection, summary) + floorSections)
            if (config["hide_welcome_message"].bool != true) {
                view["header"] = mapOf("layout" to "responsive",
                    "card" to mapOf("type" to "markdown", "text_only" to true, "content" to "## ${s("welcome")}"))
            }
            return json(view)
        }

        /**
         * The `common-controls` section: pinned favourites, the usage predictions in the free slots (a camera takes
         * two); none when there is nothing to show.
         */
        fun favouritesSection(pinned: List<String>, config: JSON): Map<String, Any?>? {
            fun size(id: String) = if (domain(id) == "camera") 2 else 1
            val list: List<String> = if (config["hide_suggested_entities"].bool == true) pinned else {
                val pinnedSize = pinned.sumOf(::size)
                val free = maxOf(8, pinnedSize) - pinnedSize
                val p = predicted
                if (p != null && free > 0) {
                    val excluded = strings(config["exclude_entities"]).orEmpty().toSet()
                    val extra = mutableListOf<String>()
                    var used = 0
                    for (id in p) {
                        if (!states.containsKey(id) || isHidden(id) || id in excluded || id in pinned) continue
                        if (used + size(id) > free) continue
                        extra += id; used += size(id)
                    }
                    pinned + extra
                } else pinned
            }
            if (list.isEmpty()) return null
            val head = heading(s("favorites"), style = "title")
            head["visibility"] = listOf(mapOf("condition" to "view_columns", "min" to 2))
            head["grid_options"] = mapOf("rows" to "auto")
            return mapOf("type" to "grid", "column_span" to 3, "cards" to listOf(head) + list.map(::favouriteCard))
        }

        fun favouriteCard(id: String): Map<String, Any?> =
            if (domain(id) == "camera") mapOf("type" to "picture-entity", "entity" to id, "show_name" to false, "show_state" to false,
                "grid_options" to mapOf("columns" to 6, "rows" to 2))
            else mapOf("type" to "tile", "entity" to id, "state_content" to listOf("state", "area_name"), "show_entity_picture" to true)

        fun homeArea(id: String, config: JSON): JSON {
            val area = areaByID[id] ?: return jsonOf("type" to "sections", "sections" to emptyList<Any>())
            val inArea = ids.filter { matches(it, Filter(area = id, matchArea = true, category = null)) }
            val lights = find(lightFilters, inArea, strings(config["light_hidden_entities"]))
            val climate = find(climateFilters, inArea, strings(config["climate_hidden_entities"]))
            val security = find(securityFilters, inArea, strings(config["security_hidden_entities"]))
            val media = find(mediaPlayerFilters, inArea)
            val persons = find(listOf(Filter("person", category = null)), inArea)

            fun grid(head: Map<String, Any?>, cards: List<Any>) = linkedMapOf<String, Any?>("type" to "grid", "cards" to listOf(head) + cards)
            val sections = mutableListOf<MutableMap<String, Any?>>()
            if (lights.isNotEmpty()) {
                val anyOn = mapOf("condition" to "or", "conditions" to lights.map { mapOf("condition" to "state", "entity" to it, "state" to "on") })
                val target = mapOf("entity_id" to lights)
                val head = heading(s("lights"), "mdi:lamps")
                head["badges"] = listOf(
                    mapOf("type" to "button", "icon" to "mdi:power", "text" to s("off"),
                        "tap_action" to mapOf("action" to "perform-action", "perform_action" to "light.turn_on", "target" to target),
                        "visibility" to listOf(mapOf("condition" to "not", "conditions" to listOf(anyOn)))),
                    mapOf("type" to "button", "icon" to "mdi:power", "color" to "orange", "text" to s("on"),
                        "tap_action" to mapOf("action" to "perform-action", "perform_action" to "light.turn_off", "target" to target),
                        "visibility" to listOf(anyOn)),
                )
                sections += grid(head, lights.map(::tile))
            }
            if (climate.isNotEmpty()) sections += grid(heading(s("climate"), "mdi:home-thermometer"), climate.map(::tile))
            if (security.isNotEmpty()) sections += grid(heading(s("security"), "mdi:security"), security.map(::tile))
            if (media.isNotEmpty()) {
                val head = heading(s("media_players"), "mdi:multimedia")
                head["tap_action"] = mapOf("action" to "navigate", "navigation_path" to "media-players")
                sections += grid(head, media.map(::tile))
            }
            val scenes = inArea.filter { matches(it, Filter("scene")) }
            if (scenes.isNotEmpty()) sections += grid(heading(s("scenes"), "mdi:palette"), scenes.map(::tile))
            val automations = inArea.filter { matches(it, Filter("automation")) }

            val taken = (lights + climate + security + media + persons + scenes + automations).toSet()
            val byDevice = LinkedHashMap<String, MutableList<String>>()
            val unassigned = mutableListOf<String>()
            for (e in inArea) {
                if (e in taken) continue
                val d = deviceID(e)
                if (d == null) unassigned += e else byDevice.getOrPut(d) { mutableListOf() } += e
            }
            val groups = byDevice.entries.map { it.key to it.value } + if (unassigned.isEmpty()) emptyList() else listOf("" to unassigned)
            for ((d, list) in groups) {
                val batteries = list.filter { matches(it, Filter("sensor", deviceClasses = listOf("battery"), category = null)) }
                val shown = list.filter { it !in batteries && category(it) == "none" }
                if (shown.isEmpty()) continue
                val head = heading(if (d.isEmpty()) s("others") else deviceName(d))
                head["badges"] = batteries.take(1).map { mapOf("entity" to it, "type" to "entity", "tap_action" to mapOf("action" to "more-info")) }
                sections += grid(head, shown.map { e ->
                    val t = tile(e)
                    if (t["type"] == "tile") shortName(e)?.let { t["name"] = it }
                    t
                })
            }
            if (automations.isNotEmpty()) sections += grid(heading(s("automations"), "mdi:robot"), automations.map(::tile))
            if (sections.isEmpty()) return emptyState(s("no_devices_title"), s("no_devices_content"))
            return sectionsView(sections, sensorBadges(area))
        }

        fun homeMediaPlayers(): JSON {
            val (floors, rest) = hierarchy()
            val players = find(mediaPlayerFilters)
            val floorCount = floors.size + if (rest.isEmpty()) 0 else 1
            fun areaCards(areas: List<String>): List<Any> = areas.flatMap { a ->
                val area = areaByID[a] ?: return@flatMap emptyList()
                val here = players.filter { areaID(it) == a }
                if (here.isEmpty()) return@flatMap emptyList()
                val head = heading(area["name"].string ?: a, style = "subtitle")
                head["tap_action"] = mapOf("action" to "navigate", "navigation_path" to "areas-$a")
                listOf<Any>(head) + here.map { mapOf("type" to "media-control", "entity" to it) }
            }
            val sections = mutableListOf<Any>()
            for ((floor, areas) in floors) {
                val cards = areaCards(areas)
                if (cards.isEmpty()) continue
                val title = if (floorCount > 1) floor["name"].string ?: "" else s("areas")
                sections += mapOf("type" to "grid", "column_span" to 2, "cards" to listOf(heading(title, floorIcon(floor))) + cards)
            }
            val restCards = areaCards(rest)
            if (restCards.isNotEmpty()) {
                sections += mapOf("type" to "grid", "column_span" to 2,
                    "cards" to listOf(heading(if (floorCount > 1) s("other_areas") else s("areas"))) + restCards)
            }
            val unassigned = players.filter { areaID(it) == null }
            if (unassigned.isNotEmpty()) {
                val title = if (sections.isEmpty()) s("media_players") else s("other_media_players")
                sections += mapOf("type" to "grid", "column_span" to 2,
                    "cards" to listOf(heading(title)) + unassigned.map { mapOf("type" to "media-control", "entity" to it) })
            }
            return jsonOf("type" to "sections", "max_columns" to 2, "sections" to sections)
        }

        fun homeOtherDevices(): JSON {
            val byDevice = LinkedHashMap<String, MutableList<String>>()
            for (e in ids) {
                if (!matches(e, otherDevicesFilter)) continue
                val d = deviceID(e) ?: continue
                byDevice.getOrPut(d) { mutableListOf() } += e
            }
            val sections = byDevice.mapNotNull { (d, list) ->
                val shown = list.filter { category(it) == "none" }
                if (shown.isEmpty()) return@mapNotNull null
                val head = heading(deviceName(d))
                head["tap_action"] = mapOf("action" to "none")
                head["badges"] = emptyList<Any>()
                val rows = shown.map { e -> shortName(e)?.let { mapOf("entity" to e, "name" to it) } ?: mapOf("entity" to e) }
                linkedMapOf<String, Any?>("type" to "grid", "cards" to listOf(head, mapOf("type" to "entities", "entities" to rows)))
            }
            if (sections.isEmpty()) return emptyState(s("all_organized_title"), s("all_organized_content"))
            return sectionsView(sections)
        }
    }
}
