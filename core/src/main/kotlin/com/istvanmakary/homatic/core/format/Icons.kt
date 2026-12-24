package com.istvanmakary.homatic.core.format

import com.istvanmakary.homatic.core.Entity
import kotlin.math.roundToInt

/**
 * Resolves the Material Design Icon an entity / card shows. Android renders the MDI webfont directly (see [MdiCodepoints]),
 * so unlike iOS (which maps to SF Symbols) the result is an `mdi:` name. The decision order is the iOS one: an explicit
 * (card) icon, then the entity's own `icon` attribute, then Home Assistant's frontend default by domain, device class and
 * state (on/off variants, battery levels, cover / door open and closed, weather conditions).
 */
object Icons {
    /** Used when there is neither an icon nor an entity (iOS `square.grid.2x2`). */
    const val UNKNOWN = "mdi:view-dashboard"

    /** [icon] is a card's configured icon (`mdi:...`, or a bare name), [entity] the entity it shows. */
    fun mdiName(icon: String?, entity: Entity?): String {
        icon?.takeIf { it.isNotEmpty() }?.let { return normalize(it) }
        val e = entity ?: return UNKNOWN
        e.icon?.takeIf { it.isNotEmpty() }?.let { return normalize(it) }
        return fallback(e)
    }

    private fun normalize(name: String) = if (name.contains(':')) name else "mdi:$name"

    /** HA's default icon for the entity's domain, device class and state. */
    fun fallback(e: Entity): String {
        val on = Format.isActive(e)
        return "mdi:" + when (e.domain) {
            "light" -> if (on) "lightbulb" else "lightbulb-off"
            "switch" -> if (on) "toggle-switch-variant" else "toggle-switch-variant-off"
            "input_boolean" -> if (on) "toggle-switch-variant" else "toggle-switch-variant-off"
            "climate" -> "thermostat"
            "water_heater" -> if (on) "water-boiler" else "water-boiler-off"
            "fan" -> if (on) "fan" else "fan-off"
            "humidifier" -> if (on) "air-humidifier" else "air-humidifier-off"
            "cover" -> when (e.deviceClass) {
                "garage" -> if (on) "garage-open" else "garage"
                "gate" -> if (on) "gate-open" else "gate"
                "door" -> if (on) "door-open" else "door-closed"
                "window" -> if (on) "window-open" else "window-closed"
                "curtain" -> if (on) "curtains" else "curtains-closed"
                else -> if (on) "window-shutter-open" else "window-shutter"
            }
            "valve" -> if (on) "valve-open" else "valve-closed"
            "lock" -> when (e.state) {
                "locked" -> "lock"
                "jammed" -> "lock-alert"
                "locking", "unlocking" -> "lock-clock"
                else -> "lock-open-variant"
            }
            "media_player" -> if (e.state == "off") "cast-off" else "cast"
            "camera" -> if (e.state == "off") "video-off" else "video"
            "person" -> "account"
            "device_tracker" -> if (e.state == "home") "account" else "account-arrow-right"
            "scene" -> "palette"
            "script" -> "script-text"
            "automation" -> if (e.state == "off") "robot-off" else "robot"
            "input_select", "select" -> "format-list-bulleted"
            "input_number", "number" -> "ray-vertex"
            "input_button", "button" -> "gesture-tap-button"
            "weather" -> weather(e.state)
            "sun" -> if (e.state == "above_horizon") "white-balance-sunny" else "weather-night"
            "update" -> if (e.state == "on") "package-up" else "package"
            "schedule" -> "calendar-clock"
            "timer" -> "timer-outline"
            "vacuum" -> "robot-vacuum"
            "lawn_mower" -> "robot-mower"
            "siren" -> "bullhorn"
            "remote" -> "remote"
            "alarm_control_panel" -> when (e.state) {
                "disarmed" -> "shield-off"
                "armed_home" -> "shield-home"
                "armed_night" -> "shield-moon"
                "armed_vacation" -> "shield-airplane"
                "triggered" -> "bell-ring"
                "arming", "pending", "disarming" -> "shield"
                else -> "shield-lock"
            }
            "binary_sensor" -> when (e.deviceClass) {
                "door" -> if (on) "door-open" else "door-closed"
                "garage_door" -> if (on) "garage-open" else "garage"
                "window" -> if (on) "window-open" else "window-closed"
                "opening" -> if (on) "square-outline" else "square"
                "motion" -> if (on) "motion-sensor" else "motion-sensor-off"
                "occupancy", "presence" -> if (on) "home" else "home-outline"
                "moisture" -> if (on) "water" else "water-off"
                "smoke" -> if (on) "smoke-detector-variant-alert" else "smoke-detector-variant"
                "battery" -> if (on) "battery-alert" else "battery"
                "connectivity" -> if (on) "check-network-outline" else "close-network-outline"
                "problem" -> if (on) "alert-circle" else "check-circle"
                "lock" -> if (on) "lock-open" else "lock"
                else -> if (on) "checkbox-marked-circle" else "radiobox-blank"
            }
            "sensor" -> when (e.deviceClass) {
                "temperature" -> "thermometer"
                "humidity" -> "water-percent"
                "power" -> "flash"
                "energy" -> "lightning-bolt"
                "battery" -> battery(e.numericState)
                "illuminance" -> "brightness-5"
                "pressure" -> "gauge"
                "carbon_dioxide" -> "molecule-co2"
                "pm25", "pm10", "volatile_organic_compounds" -> "molecule"
                "timestamp" -> "clock-outline"
                "water", "volume" -> "water"
                "voltage", "current" -> "sine-wave"
                else -> "eye"
            }
            else -> "bookmark"
        }
    }

    private fun weather(state: String): String = when (state) {
        "clear-night" -> "weather-night"
        "cloudy" -> "weather-cloudy"
        "exceptional" -> "alert-circle-outline"
        "fog" -> "weather-fog"
        "hail" -> "weather-hail"
        "lightning" -> "weather-lightning"
        "lightning-rainy" -> "weather-lightning-rainy"
        "pouring" -> "weather-pouring"
        "rainy" -> "weather-rainy"
        "snowy" -> "weather-snowy"
        "snowy-rainy" -> "weather-snowy-rainy"
        "sunny" -> "weather-sunny"
        "windy" -> "weather-windy"
        "windy-variant" -> "weather-windy-variant"
        else -> "weather-partly-cloudy"
    }

    /** Battery level in 10 % steps like HA's `batteryIcon`: `battery`, `battery-90` ... `battery-10`, `battery-outline`; unknown level: `battery-unknown`. */
    private fun battery(level: Double?): String {
        if (level == null) return "battery-unknown"
        return when {
            level >= 95 -> "battery"
            level < 5 -> "battery-outline"
            else -> "battery-${(level / 10).roundToInt() * 10}"
        }
    }
}
