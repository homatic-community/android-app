package com.istvanmakary.homatic.core.charts

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.L10n
import com.istvanmakary.homatic.core.string
import kotlin.math.roundToInt

/** Colours are ARGB ints (0xAARRGGBB). */
object ChartColors {
    /** Home Assistant's palette (iOS `HAColor`). */
    const val RED = 0xFFF44336.toInt()
    const val PINK = 0xFFE91E63.toInt()
    const val PURPLE = 0xFF926BC7.toInt()
    const val BLUE = 0xFF2196F3.toInt()
    const val LIGHT_BLUE = 0xFF03A9F4.toInt()
    const val CYAN = 0xFF00BCD4.toInt()
    const val TEAL = 0xFF009688.toInt()
    const val GREEN = 0xFF4CAF50.toInt()
    const val AMBER = 0xFFFFC107.toInt()
    const val ORANGE = 0xFFFF9800.toInt()
    const val DEEP_ORANGE = 0xFFFF6F22.toInt()

    /** SwiftUI's `.gray` (system gray), used for inactive timeline spans. */
    const val GRAY = 0xFF8E8E93.toInt()

    /** The energy grid-neutrality gauge's halves (`returnColor` / `importColor`). */
    val GAUGE_RETURN = rgb(0.64, 0.50, 0.85)
    val GAUGE_IMPORT = rgb(0.73, 0.73, 0.93)

    /** Series colours (iOS `chartPalette`: blue, orange, red, green, purple, teal, pink, brown; system light values). */
    val palette: List<Int> = listOf(0xFF007AFF, 0xFFFF9500, 0xFFFF3B30, 0xFF34C759, 0xFFAF52DE, 0xFF30B0C7, 0xFFFF2D55, 0xFFA2845E)
        .map { it.toInt() }

    fun paletteColor(i: Int): Int = palette[Math.floorMod(i, palette.size)]

    fun hex(v: Int): Int = 0xFF000000.toInt() or (v and 0xFFFFFF)

    fun rgb(r: Double, g: Double, b: Double): Int =
        (0xFF shl 24) or ((r * 255).roundToInt() shl 16) or ((g * 255).roundToInt() shl 8) or (b * 255).roundToInt()

    /** The colour with its alpha scaled to `opacity` (SwiftUI `.opacity`). */
    fun withOpacity(argb: Int, opacity: Double): Int {
        val a = (((argb ushr 24) and 0xFF) * opacity).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (argb and 0xFFFFFF)
    }

    /** "#ff9800", "red", "var(--accent-color)" (null). Mini-graph-card / apexcharts-card colours. */
    fun cssColor(s: String): Int? {
        if (s.startsWith("#")) s.drop(1).take(6).toIntOrNull(16)?.let { return hex(it) }
        return namedColor(s)
    }

    /**
     * HA colour names (and #hex / rgb()) as in iOS `Format.namedColor`; `primary` / `accent` (the app's accent) are
     * not known here and give null. Temporary copy: dedup with the `format` package.
     */
    fun namedColor(name: String): Int? = when (name) {
        "red" -> RED
        "pink" -> PINK
        "purple" -> PURPLE
        "deep-purple" -> hex(0x6E41AB)
        "indigo" -> hex(0x3F51B5)
        "blue" -> BLUE
        "light-blue" -> LIGHT_BLUE
        "cyan" -> CYAN
        "teal" -> TEAL
        "green" -> GREEN
        "light-green" -> hex(0x8BC34A)
        "lime" -> hex(0xCDDC39)
        "yellow" -> hex(0xFFEB3B)
        "amber" -> AMBER
        "orange" -> ORANGE
        "deep-orange" -> DEEP_ORANGE
        "brown" -> hex(0x795548)
        "light-grey", "disabled" -> hex(0xBDBDBD)
        "grey" -> hex(0x9E9E9E)
        "dark-grey" -> hex(0x606060)
        "blue-grey" -> hex(0x607D8B)
        "black" -> hex(0x000000)
        "white" -> hex(0xFFFFFF)
        else -> when {
            name.startsWith("#") && name.length >= 7 -> name.drop(1).take(6).toIntOrNull(16)?.let { hex(it) }
            name.startsWith("rgb") -> {
                val n = name.split(Regex("[^0-9.]")).filter { it.isNotEmpty() }.mapNotNull { it.toDoubleOrNull() }
                if (n.size >= 3) rgb(n[0] / 255, n[1] / 255, n[2] / 255) else null
            }
            else -> null
        }
    }
}

/**
 * What the timeline charts need from the state formatting (iOS `Format`): text of a state, whether a state counts as
 * active, and the domain colour. [Basic] is a minimal stand-in until the `format` package is wired in.
 */
interface StateStyle {
    /** `Format.stateText(e, state:)`. */
    fun stateText(e: Entity, state: String): String

    /** `Format.isActive` of a detached snapshot ([Entity.snapshot]). */
    fun isActive(snapshot: Entity): Boolean

    /** `Format.domainColor` of a snapshot (nullable: uncoloured). */
    fun domainColor(snapshot: Entity): Int?

    /** `Format.alwaysActiveDomains`. */
    fun isAlwaysActive(domain: String): Boolean = domain in ALWAYS_ACTIVE

    companion object {
        val ALWAYS_ACTIVE = setOf("button", "input_button", "scene", "event", "script", "sensor", "number",
            "input_number", "input_select", "select", "input_text", "text", "weather")

        /** Minimal [StateStyle]; temporary copy of the parts of iOS `Format` the charts use (dedup with `format`). */
        val Basic: StateStyle = object : StateStyle {
            private fun word(key: String, default: String): String = L10n.tr(key).takeIf { it != key } ?: default

            override fun stateText(e: Entity, state: String): String = when (state) {
                "unavailable" -> L10n.tr("Unavailable")
                "unknown" -> L10n.tr("Unknown")
                "on" -> word("state.on", "On")
                "off" -> word("state.off", "Off")
                "home" -> word("state.home", "Home")
                "not_home" -> word("state.not_home", "Away")
                "open" -> word("state.open", "Open")
                "closed" -> word("state.closed", "Closed")
                "locked" -> word("state.locked", "Locked")
                "unlocked" -> word("state.unlocked", "Unlocked")
                else -> state
            }

            override fun isActive(snapshot: Entity): Boolean {
                val e = snapshot
                if (e.isUnavailable) return false
                if (e.domain == "climate" || e.domain == "water_heater") e.attributes["hvac_action"].string?.let {
                    return it in setOf("heating", "cooling", "drying", "fan", "preheating", "defrosting")
                }
                if (isAlwaysActive(e.domain)) return e.domain != "script" || e.state == "on"
                return when (e.domain) {
                    "alarm_control_panel" -> e.state != "disarmed"
                    "cover", "valve" -> e.state != "closed"
                    "person", "device_tracker" -> e.state != "not_home"
                    "lock" -> e.state != "locked"
                    "media_player" -> e.state !in setOf("off", "standby", "idle")
                    "timer" -> e.state == "active"
                    "vacuum" -> e.state !in setOf("docked", "idle", "off")
                    "camera" -> e.state == "streaming"
                    else -> e.state !in setOf("off", "idle", "closed", "not_home")
                }
            }

            override fun domainColor(snapshot: Entity): Int? {
                val e = snapshot
                if (!isActive(e)) return null
                return when (e.domain) {
                    "light", "switch", "input_boolean", "automation", "script", "group", "remote", "schedule", "calendar",
                    "timer", "sun", "camera" -> ChartColors.AMBER
                    "cover" -> ChartColors.PURPLE
                    "valve" -> ChartColors.BLUE
                    "fan" -> ChartColors.CYAN
                    "humidifier", "vacuum", "lawn_mower" -> ChartColors.TEAL
                    "media_player" -> ChartColors.LIGHT_BLUE
                    "alert", "siren", "plant" -> ChartColors.RED
                    "update" -> ChartColors.ORANGE
                    else -> null
                }
            }
        }
    }
}
