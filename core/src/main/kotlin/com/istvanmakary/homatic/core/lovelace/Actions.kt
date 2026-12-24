package com.istvanmakary.homatic.core.lovelace

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.round

/**
 * tap_action / hold_action / double_tap_action handling, minus the side effects: [resolve] decides what an action
 * does ([Plan]) and whether the user has to confirm first; the UI layer runs the plan (store calls, haptics,
 * navigation, the more-info sheet).
 */
object Actions {
    /** What an action does once confirmed. */
    sealed interface Plan {
        data object None : Plan
        /** `HAStore.toggle` on this entity. */
        data class Toggle(val entityID: String) : Plan
        /** The more-info sheet; `icon` is the card's, only for the card's own entity. */
        data class MoreInfo(val entityID: String, val icon: String?) : Plan
        /** A pop-up `#hash` (Bubble Card). */
        data class Popup(val hash: String) : Plan
        data class Navigate(val path: String) : Plan
        /** A service call; `data` already holds the action's `target`. `label`: the entity's name or the service. */
        data class CallService(val domain: String, val service: String, val data: Map<String, JSON>, val label: String) : Plan
        data class OpenUrl(val url: String) : Plan
    }

    /**
     * `source`: the card's pending key ([sourceKey]) – its spinner, also when the call runs after a confirmation.
     * `confirmation`: the text to ask first, null to run `plan` at once.
     */
    data class Resolved(val plan: Plan, val source: String, val confirmation: String?)

    /** `existing`: the entity if it exists (for a service call's label). */
    fun resolve(
        action: JSON?, defaultAction: String, entityID: String?, icon: String? = null, source: String? = null,
        existing: (String) -> Entity? = { null },
    ): Resolved {
        val kind = action["action"].string ?: defaultAction
        val src = source ?: entityID ?: targetEntity(action) ?: action?.let(::stableHash) ?: kind
        val plan = plan(kind, action, entityID, icon, existing)
        val conf = action["confirmation"]
        val confirmation = if (conf != null && conf.bool != false && kind != "none" && kind != "more-info") {
            conf["text"].string ?: tr("Are you sure?")
        } else null
        return Resolved(plan, src, confirmation)
    }

    private fun plan(kind: String, action: JSON?, entityID: String?, icon: String?, existing: (String) -> Entity?): Plan {
        val target = action["entity"].string ?: entityID
        when (kind) {
            "toggle" -> return target?.let { Plan.Toggle(it) } ?: Plan.None
            "more-info" -> return target?.let { Plan.MoreInfo(it, if (target == entityID) icon else null) } ?: Plan.None
            "navigate" -> {
                val path = action["navigation_path"].string ?: return Plan.None
                return if (path.startsWith("#")) Plan.Popup(path) else Plan.Navigate(path)
            }
            "call-service", "perform-action" -> {
                val svc = (action["perform_action"] ?: action["service"]).string ?: return Plan.None
                // Swift's `split(separator: ".", maxSplits: 1)` drops empty parts.
                val dot = svc.indexOf('.')
                val parts = (if (dot < 0) listOf(svc) else listOf(svc.substring(0, dot), svc.substring(dot + 1))).filter { it.isNotEmpty() }
                if (parts.size != 2) return Plan.None
                val data = ((action["data"] ?: action["service_data"]).obj ?: emptyMap()) + (action["target"].obj ?: emptyMap())
                val label = (targetEntity(action) ?: entityID)?.let { existing(it)?.name } ?: svc
                return Plan.CallService(parts[0], parts[1], data, label)
            }
            "url" -> return action["url_path"].string?.let { Plan.OpenUrl(it) } ?: Plan.None
            else -> return Plan.None
        }
    }

    /** Which card a call belongs to (its spinner): the card's entity, else the action's target entity, else a hash of the card. */
    fun sourceKey(config: JSON, entityID: String?): String =
        entityID ?: targetEntity(config["tap_action"]) ?: targetEntity(config["hold_action"]) ?: stableHash(config)

    /** The first entity an action targets (`target` / `data` / `service_data` `entity_id`). */
    fun targetEntity(action: JSON?): String? {
        if (action == null) return null
        for (e in listOf(action["target"]["entity_id"], action["data"]["entity_id"], action["service_data"]["entity_id"])) {
            (e.string ?: e.array?.firstOrNull().string)?.let { return it }
        }
        return null
    }

    /** FNV-1a of the key-sorted JSON: the same config gives the same key across renders and launches. */
    fun stableHash(j: JSON): String {
        var h = 0xcbf29ce484222325uL
        for (b in encodeSorted(j).toByteArray(Charsets.UTF_8)) h = (h xor b.toUByte().toULong()) * 0x100000001b3uL
        return "card:" + h.toString(16)
    }

    /**
     * Swift `JSONEncoder` with `.sortedKeys`: whole numbers below 1e15 as integers, `/` escaped, no spaces. (Non-whole
     * numbers use Kotlin's shortest text, which differs from Swift only for exponent forms.)
     */
    private fun encodeSorted(j: JSON): String = StringBuilder().also { encode(j, it) }.toString()

    private fun encode(j: JSON, sb: StringBuilder) {
        when (j) {
            is JsonNull -> sb.append("null")
            is JsonObject -> {
                sb.append('{')
                j.keys.sorted().forEachIndexed { i, k ->
                    if (i > 0) sb.append(',')
                    quote(k, sb); sb.append(':'); encode(j.getValue(k), sb)
                }
                sb.append('}')
            }
            is JsonArray -> {
                sb.append('[')
                j.forEachIndexed { i, v -> if (i > 0) sb.append(','); encode(v, sb) }
                sb.append(']')
            }
            is JsonPrimitive -> when {
                j.isString -> quote(j.content, sb)
                j.content == "true" || j.content == "false" -> sb.append(j.content)
                else -> {
                    val d = j.doubleOrNull
                    if (d != null && round(d) == d && abs(d) < 1e15) sb.append(d.toLong()) else sb.append(d ?: j.content)
                }
            }
        }
    }

    private fun quote(s: String, sb: StringBuilder) {
        sb.append('"')
        for (c in s) when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c == '/' -> sb.append("\\/")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c == '\b' -> sb.append("\\b")
            c == '\u000c' -> sb.append("\\f")
            c < ' ' -> sb.append("\\u%04x".format(c.code))
            else -> sb.append(c)
        }
        sb.append('"')
    }

    private val TOGGLEABLE = setOf("light", "switch", "input_boolean", "fan", "lock", "cover", "automation", "siren", "humidifier", "media_player")

    fun isToggleable(domain: String): Boolean = domain in TOGGLEABLE

    /** Collects standalone Bubble Card pop-ups (`hash` → config) anywhere in the dashboard config. */
    fun indexPopups(config: JSON): Map<String, JSON> {
        val found = LinkedHashMap<String, JSON>()
        fun walk(j: JSON) {
            when (j) {
                is JsonObject -> {
                    val hash = j["hash"].string
                    if (j["type"].string == "custom:bubble-card" && j["card_type"].string == "pop-up" && hash != null) found[hash] = j
                    j.values.forEach(::walk)
                }
                is JsonArray -> j.forEach(::walk)
                else -> {}
            }
        }
        walk(config)
        return found
    }
}
