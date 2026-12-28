package com.istvanmakary.homatic.core.format

import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.displayString
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.isNull
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.swiftDouble
import com.istvanmakary.homatic.core.tr
import java.time.Instant
import kotlin.math.floor

/** Swift's `rounded()` (half away from zero), as an Int. */
internal fun roundedInt(x: Double): Int = (if (x < 0) -floor(-x + 0.5) else floor(x + 0.5)).toInt()

/** State text, icons and colors: a small stand-in for the HA frontend's formatting. */
object Format {
    /** `state` overrides the entity's current state (e.g. a past one from the logbook), formatted the same way. */
    fun stateText(e: Entity, state: String? = null): String {
        val s = state ?: e.state
        when (s) {
            "unavailable" -> return tr("Unavailable")
            "unknown" -> return tr("Unknown")
        }
        if (e.domain == "binary_sensor") {
            val on = s == "on"
            return when (e.deviceClass) {
                "door", "window", "opening", "garage_door" -> if (on) tr("Open") else tr("Closed")
                "moisture" -> if (on) tr("Wet") else tr("Dry")
                "motion", "occupancy", "presence" -> if (on) tr("Detected") else tr("state.clear")
                "battery" -> if (on) tr("Low") else tr("Normal")
                "connectivity" -> if (on) tr("Connected") else tr("Disconnected")
                "lock" -> if (on) tr("Unlocked") else tr("Locked")
                "problem" -> if (on) tr("Problem") else tr("OK")
                else -> if (on) tr("On") else tr("Off")
            }
        }
        val n = swiftDouble(s)
        if (n != null && e.domain in listOf("sensor", "number", "input_number")) {
            val text = numberText(n, s, e.displayPrecision)
            val u = e.unit
            if (u != null) return if (u == "%") "$text%" else "$text $u"
            return text
        }
        // Timestamp sensors, and domains whose state is when it was last pressed / activated / fired: "5 minutes ago".
        if ((e.domain == "sensor" && e.deviceClass == "timestamp") || e.domain in timestampDomains) {
            Iso8601.parse(s, fractional = true)?.let { return relative(it) }
        }
        return stateWord(s)
    }

    /**
     * Domains whose state is a timestamp (the frontend's `TIMESTAMP_STATE_DOMAINS`): a scene's last activation, a
     * button's last press, an event's last firing…
     */
    val timestampDomains = setOf(
        "ai_task", "button", "conversation", "event", "image", "infrared", "input_button", "notify", "radio_frequency",
        "scene", "stt", "tag", "tts", "wake_word", "datetime",
    )

    /**
     * "5 minutes ago": against [Clock.now], so a pinned clock gives stable text. This is the iOS path with a pinned
     * debug clock (`RelativeDateTimeFormatter`, named style); the release path (`Date.FormatStyle.relative`) reads the same.
     */
    fun relative(d: Instant): String = LocaleFormat.relative(d, Clock.now())

    fun numberText(n: Double, raw: String, precision: Int? = null): String {
        if (precision != null) return LocaleFormat.fixed(n, precision)
        // keep the server's precision but drop float noise
        val dot = raw.indexOf('.')
        if (dot >= 0 && raw.length - dot > 3) return LocaleFormat.number(n, 0, 2)
        return raw
    }

    /** A raw HA state / mode / weather word in the app's language (HA's own translations); unknown ones are humanized. */
    fun stateWord(s: String): String = when (s) {
        "on" -> tr("state.on")
        "off" -> tr("state.off")
        "home" -> tr("state.home")
        "not_home" -> tr("state.not_home")
        "open" -> tr("state.open")
        "closed" -> tr("state.closed")
        "opening" -> tr("state.opening")
        "closing" -> tr("state.closing")
        "stopped" -> tr("state.stopped")
        "locked" -> tr("state.locked")
        "unlocked" -> tr("state.unlocked")
        "locking" -> tr("state.locking")
        "unlocking" -> tr("state.unlocking")
        "jammed" -> tr("state.jammed")
        "playing" -> tr("state.playing")
        "paused" -> tr("state.paused")
        "idle" -> tr("state.idle")
        "standby" -> tr("state.standby")
        "buffering" -> tr("state.buffering")
        "heat" -> tr("state.heat")
        "cool" -> tr("state.cool")
        "heat_cool" -> tr("state.heat_cool")
        "auto" -> tr("state.auto")
        "dry" -> tr("state.dry")
        "fan_only" -> tr("state.fan_only")
        "heating" -> tr("state.heating")
        "cooling" -> tr("state.cooling")
        "drying" -> tr("state.drying")
        "humidifying" -> tr("Humidifying")
        "fan" -> tr("state.fan")
        "preheating" -> tr("state.preheating")
        "defrosting" -> tr("state.defrosting")
        "eco" -> tr("state.eco")
        "away" -> tr("state.away")
        "boost" -> tr("state.boost")
        "comfort" -> tr("state.comfort")
        "sleep" -> tr("state.sleep")
        "activity" -> tr("state.activity")
        "disarmed" -> tr("state.disarmed")
        "armed_home" -> tr("state.armed_home")
        "armed_away" -> tr("state.armed_away")
        "armed_night" -> tr("state.armed_night")
        "armed_vacation" -> tr("state.armed_vacation")
        "armed_custom_bypass" -> tr("state.armed_custom_bypass")
        "arming" -> tr("state.arming")
        "disarming" -> tr("state.disarming")
        "pending" -> tr("state.pending")
        "triggered" -> tr("state.triggered")
        "above_horizon" -> tr("state.above_horizon")
        "below_horizon" -> tr("state.below_horizon")
        "active" -> tr("state.active")
        "docked" -> tr("state.docked")
        "cleaning" -> tr("state.cleaning")
        "returning" -> tr("state.returning")
        "error" -> tr("state.error")
        "clear-night" -> tr("state.clear-night")
        "cloudy" -> tr("state.cloudy")
        "exceptional" -> tr("state.exceptional")
        "fog" -> tr("state.fog")
        "hail" -> tr("state.hail")
        "lightning" -> tr("state.lightning")
        "lightning-rainy" -> tr("state.lightning-rainy")
        "partlycloudy" -> tr("state.partlycloudy")
        "pouring" -> tr("state.pouring")
        "rainy" -> tr("state.rainy")
        "snowy" -> tr("state.snowy")
        "snowy-rainy" -> tr("state.snowy-rainy")
        "sunny" -> tr("state.sunny")
        "windy" -> tr("state.windy")
        "windy-variant" -> tr("state.windy-variant")
        else -> humanize(s)
    }

    fun humanize(s: String): String {
        if (s.isEmpty()) return s
        val spaced = s.replace("_", " ")
        // Swift: first Character uppercased (a grapheme), the rest as is
        val first = spaced.offsetByCodePoints(0, 1)
        return spaced.substring(0, first).uppercase() + spaced.substring(first)
    }

    fun attributeText(e: Entity, key: String): String? {
        when (key) {
            "state" -> return stateText(e)
            "last_changed" -> return relative(e.lastChanged)
            "last_updated" -> return relative(e.lastUpdated)
            "current_temperature", "temperature", "target_temperature" -> {
                val k = if (key == "target_temperature") "temperature" else key
                val v = e.attributes[k].double ?: return null
                return "${numberText(v, e.attributes[k].string ?: "")} °C"
            }
            "current_humidity", "humidity" -> {
                val v = e.attributes[key].double ?: return null
                return "${numberText(v, e.attributes[key].string ?: "")} %"
            }
            "brightness" -> {
                val b = e.attributes["brightness"].double ?: return null
                return "${roundedInt(b / 255 * 100)}%"
            }
            "volume_level", "current_position" -> {
                val v = e.attributes[key].double ?: return null
                return "${roundedInt(if (key == "volume_level") v * 100 else v)}%"
            }
            "preset_mode" -> {
                val v = e.attributes[key].string ?: return null
                return if (v == "none") tr("Manual") else stateWord(v)
            }
            else -> {
                val v = e.attributes[key]
                if (v == null || v.isNull) return null
                return stateWord(v.displayString)
            }
        }
    }

    /** Default secondary line of a tile, roughly like HA's. */
    fun tileSecondary(e: Entity): String {
        if (e.isUnavailable) return stateText(e)
        when (e.domain) {
            "climate" -> {
                val parts = mutableListOf<String>()
                attributeText(e, "current_temperature")?.let { parts += it }
                val a = e.attributes["hvac_action"].string
                parts += if (a != null) stateWord(a) else stateWord(e.state)
                return parts.joinToString(" · ")
            }
            "humidifier" -> {
                val parts = mutableListOf<String>()
                attributeText(e, "current_humidity")?.let { parts += it }
                val a = e.attributes["action"].string
                parts += if (a != null && e.state == "on") stateWord(a) else stateWord(e.state)
                return parts.joinToString(" · ")
            }
            "light" -> {
                if (e.state == "on") attributeText(e, "brightness")?.let { return it }
                return stateText(e)
            }
            "cover" -> {
                val p = e.attributes["current_position"].int
                if (p != null && e.state == "open") return tr("Open · %lld%%", p)
                return stateText(e)
            }
            "media_player" -> {
                val t = e.attributes["media_title"].string
                if (t != null && (e.state == "playing" || e.state == "paused")) return listOf(stateWord(e.state), t).joinToString(" · ")
                return stateText(e)
            }
            else -> return stateText(e)
        }
    }

    /** Domains that are "active" whenever available (HA: stateActive). */
    val alwaysActiveDomains: Set<String> = setOf(
        "button", "input_button", "scene", "event", "script", "sensor", "number",
        "input_number", "input_select", "select", "input_text", "text", "weather",
    )

    /** Roughly HA's `stateActive`, except climate / water heater: lit only while actually heating or cooling. */
    fun isActive(e: Entity): Boolean {
        if (e.isUnavailable) return false
        if (e.domain == "climate" || e.domain == "water_heater") {
            val action = e.attributes["hvac_action"].string
            if (action != null) return action in listOf("heating", "cooling", "drying", "fan", "preheating", "defrosting")
        }
        if (e.domain in alwaysActiveDomains) return e.domain != "script" || e.state == "on"
        return when (e.domain) {
            "alarm_control_panel" -> e.state != "disarmed"
            "cover", "valve" -> e.state != "closed"
            "person", "device_tracker" -> e.state != "not_home"
            "lock" -> e.state != "locked"
            "media_player" -> e.state !in listOf("off", "standby", "idle")
            "timer" -> e.state == "active"
            "vacuum" -> e.state !in listOf("docked", "idle", "off")
            "camera" -> e.state == "streaming"
            else -> e.state !in listOf("off", "idle", "closed", "not_home")
        }
    }

    /** Whether the whole card should take the entity's colour (stateful things that are switched on). */
    fun tintsCard(e: Entity): Boolean = isActive(e) && e.domain !in alwaysActiveDomains

    /**
     * Icon colour like HA's tile: a configured `color` applies while active, otherwise the domain's state colour.
     * null = inactive / uncoloured (grey).
     */
    fun stateColor(e: Entity, config: String? = null): Rgba? {
        if (config != null && config != "state") {
            if (config == "none") return null
            return if (isActive(e)) namedColor(config) else null
        }
        return domainColor(e)
    }

    /** Badge icon colour: a configured colour is always used (HA entity badge). */
    fun badgeColor(e: Entity, config: String?): Rgba? {
        if (config != null && config != "state") return if (config == "none") null else namedColor(config)
        return domainColor(e)
    }

    fun domainColor(e: Entity): Rgba? {
        val s = e.state
        when (e.domain) {
            "lock" -> return when (s) {
                "locked" -> HAColor.green
                "unlocked", "jammed", "open" -> HAColor.red
                "locking", "unlocking", "opening" -> HAColor.orange
                else -> null
            }
            "alarm_control_panel" -> {
                if (s == "triggered") return HAColor.red
                if (s.startsWith("armed")) return HAColor.green
                return if (s == "arming" || s == "pending") HAColor.orange else null
            }
            "sensor" -> if (e.deviceClass == "battery") {
                val v = e.numericState ?: return null
                return if (v >= 70) HAColor.green else if (v >= 30) HAColor.orange else HAColor.red
            }
        }
        if (!isActive(e)) return null
        lightColor(e)?.let { return it }
        return when (e.domain) {
            "light", "switch", "input_boolean", "automation", "script", "group", "remote", "schedule", "calendar", "timer",
            "sun", "camera" -> HAColor.amber
            "climate", "water_heater" -> when (e.attributes["hvac_action"].string ?: s) {
                "cooling", "cool" -> HAColor.blue
                "drying", "dry" -> HAColor.orange
                "fan", "fan_only" -> HAColor.cyan
                "auto" -> HAColor.green
                "heat_cool" -> HAColor.amber
                else -> HAColor.deepOrange
            }
            "binary_sensor" -> when (e.deviceClass) {
                "battery", "carbon_monoxide", "gas", "heat", "moisture", "problem", "safety", "smoke", "tamper", "lock" -> HAColor.red
                "cold" -> HAColor.blue
                else -> HAColor.amber
            }
            "cover" -> HAColor.purple
            "valve" -> HAColor.blue
            "fan" -> HAColor.cyan
            "humidifier", "vacuum", "lawn_mower" -> HAColor.teal
            "media_player" -> HAColor.lightBlue
            "person", "device_tracker" -> if (s == "home") HAColor.green else HAColor.blue
            "alert", "siren", "plant" -> HAColor.red
            "update" -> HAColor.orange
            else -> null
        }
    }

    /**
     * A lit light's own colour (`rgb_color`), like HA's icon. Near-white (cool white, unsaturated) stays amber,
     * else it would vanish on a light background.
     */
    fun lightColor(e: Entity): Rgba? {
        if (e.domain != "light" || e.state != "on") return null
        val rgb = e.attributes["rgb_color"].array?.mapNotNull { it.double } ?: return null
        if (rgb.size != 3 || rgb.min() >= 200) return null
        return Rgba(rgb[0] / 255, rgb[1] / 255, rgb[2] / 255)
    }

    /** Colour a slider uses even while the entity is off. */
    fun domainColorWhenOn(e: Entity): Rgba? = when (e.domain) {
        "light", "switch", "fan" -> HAColor.amber
        "media_player" -> HAColor.lightBlue
        "cover" -> HAColor.purple
        else -> null
    }

    private val HEX6 = Regex("\\+?[0-9a-fA-F]{1,6}")
    private val RGB_SEP = Regex("[^0-9.]+")

    /** HA colour names (and #hex / rgb()) → colour. */
    fun namedColor(name: String): Rgba? = when (name) {
        "red" -> HAColor.red
        "pink" -> HAColor.pink
        "purple" -> HAColor.purple
        "deep-purple" -> HAColor.hex(0x6E41AB)
        "indigo" -> HAColor.hex(0x3F51B5)
        "blue" -> HAColor.blue
        "light-blue" -> HAColor.lightBlue
        "cyan" -> HAColor.cyan
        "teal" -> HAColor.teal
        "green" -> HAColor.green
        "light-green" -> HAColor.hex(0x8BC34A)
        "lime" -> HAColor.hex(0xCDDC39)
        "yellow" -> HAColor.hex(0xFFEB3B)
        "amber" -> HAColor.amber
        "orange" -> HAColor.orange
        "deep-orange" -> HAColor.deepOrange
        "brown" -> HAColor.hex(0x795548)
        "light-grey", "disabled" -> HAColor.hex(0xBDBDBD)
        "grey" -> HAColor.hex(0x9E9E9E)
        "dark-grey" -> HAColor.hex(0x606060)
        "blue-grey" -> HAColor.hex(0x607D8B)
        "black" -> Rgba.BLACK
        "white" -> Rgba.WHITE
        "primary", "accent" -> Theme.accent
        else -> {
            var out: Rgba? = null
            if (name.startsWith("#")) {
                // Swift: UInt32(name.dropFirst().prefix(6), radix: 16), only for names of 7+ characters
                val digits = name.drop(1).take(6)
                if (name.codePointCount(0, name.length) >= 7 && HEX6.matches(digits)) out = HAColor.hex(digits.toLong(16))
            }
            if (out == null && name.startsWith("rgb")) {
                val n = name.split(RGB_SEP).filter { it.isNotEmpty() }.mapNotNull { swiftDouble(it) }
                if (n.size >= 3) out = Rgba(n[0] / 255, n[1] / 255, n[2] / 255)
            }
            out
        }
    }
}
