package com.istvanmakary.homatic.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant

/**
 * One entity's state at a point in time: immutable, so formatting / cards read a consistent snapshot.
 * Counterpart of the iOS `EntityModel`'s stored properties.
 */
data class Entity(
    val id: String,
    val state: String = "unavailable",
    val attributes: Map<String, JSON> = emptyMap(),
    val lastChanged: Instant = Instant.EPOCH,
    val lastUpdated: Instant = Instant.EPOCH,
    val exists: Boolean = false,
    /** From the entity registry (`dp`), like the web UI's rounding. */
    val displayPrecision: Int? = null,
) {
    val domain: String get() = id.substringBefore('.', id)
    val name: String get() = attributes["friendly_name"].string ?: id
    val unit: String? get() = attributes["unit_of_measurement"].string
    val deviceClass: String? get() = attributes["device_class"].string
    val icon: String? get() = attributes["icon"].string
    val numericState: Double? get() = swiftDouble(state)
    val isUnavailable: Boolean get() = state == "unavailable" || state == "unknown"

    fun attr(key: String): JSON? = attributes[key]

    /**
     * A detached copy with a past state (e.g. from history): keeps what formatting needs (device class, unit,
     * precision) but no live attributes, so icons / colours / "active" reflect that state alone.
     */
    fun snapshot(state: String): Entity = Entity(
        id = id, state = state,
        attributes = listOf("device_class", "unit_of_measurement", "state_class").mapNotNull { k -> attributes[k]?.let { k to it } }.toMap(),
        displayPrecision = displayPrecision,
    )
}

/**
 * One entity's live state. Views collect [flow] individually, so a state change only recomposes its own cards
 * (the iOS `@Observable EntityModel`). Mutated only by [HAStore] on its confined dispatcher.
 */
class EntityModel(val id: String) {
    private val _flow = MutableStateFlow(Entity(id))
    val flow: StateFlow<Entity> = _flow.asStateFlow()
    val value: Entity get() = _flow.value

    internal fun update(f: (Entity) -> Entity) { _flow.value = f(_flow.value) }
}

/** Domain → service for the one-tap actions; shared by the cards (`HAStore.toggle`), widgets, tiles and shortcuts. */
object EntityService {
    data class Call(val domain: String, val service: String)

    fun toggle(domain: String, state: String): Call = when (domain) {
        "lock" -> Call("lock", if (state == "locked") "unlock" else "lock")
        "cover" -> Call("cover", "toggle")
        "button", "input_button" -> Call(domain, "press")
        "scene" -> Call("scene", "turn_on")
        "script" -> Call("script", "turn_on")
        "automation", "light", "switch", "fan", "input_boolean", "siren", "humidifier", "media_player" -> Call(domain, "toggle")
        else -> Call("homeassistant", "toggle")
    }

    /** Null: the domain has no "on" (e.g. a sensor). */
    fun turnOn(domain: String): Call? = when (domain) {
        "lock" -> Call("lock", "unlock")
        "cover" -> Call("cover", "open_cover")
        "button", "input_button" -> Call(domain, "press")
        "scene", "script", "automation", "light", "switch", "fan", "input_boolean", "siren", "humidifier",
        "media_player", "climate" -> Call(domain, "turn_on")
        else -> null
    }

    /** Null: the domain has no "off" (scenes, buttons, sensors). */
    fun turnOff(domain: String): Call? = when (domain) {
        "lock" -> Call("lock", "lock")
        "cover" -> Call("cover", "close_cover")
        "script", "automation", "light", "switch", "fan", "input_boolean", "siren", "humidifier",
        "media_player", "climate" -> Call(domain, "turn_off")
        else -> null
    }

    /** Unlocking, or opening a cover (garage door, gate): from widgets / tiles / shortcuts only after a BiometricPrompt. */
    fun isSensitive(call: Call, state: String?): Boolean = when (call.domain to call.service) {
        "lock" to "unlock", "lock" to "open", "cover" to "open_cover" -> true
        "cover" to "toggle" -> state != "open" && state != "opening"
        else -> false
    }
}
