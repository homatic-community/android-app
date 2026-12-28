package com.istvanmakary.homatic.core.cards

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What a card nothing can draw (no native view, no plugin) is shown as instead of a hole (iOS `CardFallback`): its one
 * main entity as the native card that fits its domain, several entities as an entities card, none as a small tile.
 */
object CardFallback {
    sealed interface Plan {
        data class Card(val config: JSON) : Plan
        data class Entities(val config: JSON) : Plan
        data object None : Plan
    }

    private val ENTITY_ID = Regex("[a-z0-9_]+\\.[a-z0-9_]+")
    private val SKIPPED = setOf("action", "service", "perform_action", "target", "data")

    /**
     * Entity ids anywhere in the config (nested cards too), in order, with the name configured next to them. Actions are
     * skipped: an entity there is a target, not something the card shows. Only entities the server has (`exists`).
     */
    fun entities(config: JSON, exists: (String) -> Boolean): List<Pair<String, String?>> {
        val out = mutableListOf<Pair<String, String?>>()
        val seen = HashSet<String>()
        fun add(s: String, name: String?) {
            if (!ENTITY_ID.matches(s) || s in seen || !exists(s)) return
            seen += s; out += s to name
        }
        fun walk(j: JSON?, depth: Int) {
            if (depth >= 8) return
            when (j) {
                is JsonPrimitive -> if (j.isString) add(j.content, null)
                is JsonArray -> j.forEach { walk(it, depth + 1) }
                is JsonObject -> {
                    j["entity"].string?.let { add(it, j["name"].string) }
                    for ((k, v) in j.entries.sortedBy { it.key }) {
                        if (k == "entity" || k.endsWith("_action") || k in SKIPPED) continue
                        walk(v, depth + 1)
                    }
                }
                else -> {}
            }
        }
        // The card's own `entity` first: it's the main one, whatever else the config mentions.
        config["entity"].string?.let { add(it, null) }
        walk(config, 0)
        return out
    }

    fun plan(config: JSON, entity: (String) -> Entity?): Plan {
        val found = entities(config) { entity(it)?.exists == true }
        val name = config["name"].string ?: config["title"].string
        val main = found.firstOrNull()
        if (main != null && (config["entity"].string == main.first || found.size == 1)) {
            return Plan.Card(nativeCard(main.first, name ?: main.second, config, entity(main.first) ?: Entity(main.first)))
        }
        if (found.isEmpty()) return Plan.None
        val rows = found.take(12).map { (id, n) -> if (n != null) jsonOf("entity" to id, "name" to n) else jsonOf("entity" to id) }
        return Plan.Entities(if (name != null) jsonOf("type" to "entities", "title" to name, "entities" to rows) else jsonOf("type" to "entities", "entities" to rows))
    }

    /** The native card that shows one entity best, by its domain. */
    fun nativeCard(id: String, name: String?, config: JSON, e: Entity): JSON {
        val c = linkedMapOf<String, Any?>("entity" to id)
        name?.let { c["name"] = it }
        when {
            e.domain == "climate" -> c["type"] = "thermostat"
            e.domain == "humidifier" -> c["type"] = "humidifier"
            e.domain == "weather" -> { c["type"] = "weather-forecast"; c["show_forecast"] = true }
            e.domain == "media_player" -> c["type"] = "media-control"
            e.domain == "camera" -> { c["type"] = "picture-entity"; c["show_state"] = false }
            e.domain in setOf("sensor", "number", "input_number") && e.numericState != null ->
                // Bars / dials / percentages read best as a gauge; other numbers as a big value with its graph.
                if (e.unit == "%" || config["max"].double != null) {
                    c["type"] = "gauge"; c["min"] = config["min"].double ?: 0.0; c["max"] = config["max"].double ?: 100.0
                } else { c["type"] = "sensor"; c["graph"] = "line" }
            e.domain == "light" -> { c["type"] = "tile"; c["features"] = listOf(jsonOf("type" to "light-brightness")) }
            e.domain == "cover" && e.attr("current_position") != null -> { c["type"] = "tile"; c["features"] = listOf(jsonOf("type" to "cover-position")) }
            else -> c["type"] = "tile"
        }
        return jsonOf(*c.entries.map { it.key to it.value }.toTypedArray())
    }

    /** `custom:simple-thermostat` → "Simple Thermostat". */
    fun title(type: String): String = type.removePrefix("custom:").removeSuffix("-card")
        .split('-', '_').filter { it.isNotEmpty() }.joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }
}
