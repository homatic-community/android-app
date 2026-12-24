package com.istvanmakary.homatic.core.format

import com.istvanmakary.homatic.core.support.entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Android resolves to MDI names (the iOS tests assert SF Symbols). Translated: mdiMapping (explicit icon / nil),
 * entityIconThenDomainFallback, fallbacks (HA's MDI defaults), pluginMDIGlyphs (codepoints). Skipped: the keyword guess and
 * SF-symbol table assertions (`ceiling-fan-light` -> lightbulb, `snowman` -> snowflake, `sofa` -> sofa), narrowGlyphs
 * (SF-symbol weights), and the UIImage / UIFont rendering lines of pluginMDIGlyphs.
 */
class IconsTest {
    private val mdi by lazy { MdiCodepoints.parse(File(System.getProperty("homatic.pluginResources"), "mdi-codepoints.json").inputStream()) }

    @Test fun explicitIconWins() {
        assertEquals("mdi:lightbulb", Icons.mdiName("mdi:lightbulb", null))
        assertEquals("mdi:sofa", Icons.mdiName("sofa", null))
        assertEquals("mdi:view-dashboard", Icons.mdiName(null, null))
        assertEquals("mdi:view-dashboard", Icons.mdiName("", null))
    }

    @Test fun pluginMDIGlyphs() {
        assertEquals(0xF0004, mdi.glyph("mdi:account").codePointAt(0))
        assertEquals(0xF099C, mdi.glyph("mdi:shield-off-outline").codePointAt(0))
        // other sets by their MDI namesake; unknown → help-circle-outline, like the web
        assertEquals(mdi.glyph("mdi:account"), mdi.glyph("hass:account"))
        assertEquals(mdi.glyph("mdi:help-circle-outline"), mdi.glyph("mdi:zzz-unknown"))
        assertEquals(mdi.glyph("mdi:help-circle-outline"), mdi.glyph(null))
        assertEquals(0xF02D7, MdiCodepoints(emptyMap()).codepoint("mdi:x"))
        assertTrue(mdi.contains("mdi:lightbulb"))
    }

    @Test fun entityIconThenDomainFallback() {
        assertEquals("mdi:television", Icons.mdiName(null, entity("switch.x", "on", mapOf("icon" to "mdi:television"))))
        assertEquals("mdi:lightbulb", Icons.mdiName(null, entity("light.x", "on")))
        assertEquals("mdi:lightbulb-off", Icons.mdiName(null, entity("light.x", "off")))
        // an explicit card icon wins over the entity's
        assertEquals("mdi:sofa", Icons.mdiName("mdi:sofa", entity("switch.x", "on", mapOf("icon" to "mdi:television"))))
    }

    @Test fun fallbacks() {
        assertEquals("mdi:garage-open", Icons.fallback(entity("cover.g", "open", mapOf("device_class" to "garage"))))
        assertEquals("mdi:garage", Icons.fallback(entity("cover.g", "closed", mapOf("device_class" to "garage"))))
        assertEquals("mdi:window-shutter", Icons.fallback(entity("cover.b", "closed")))
        assertEquals("mdi:lock", Icons.fallback(entity("lock.l", "locked")))
        assertEquals("mdi:lock-open-variant", Icons.fallback(entity("lock.l", "unlocked")))
        assertEquals("mdi:door-open", Icons.fallback(entity("binary_sensor.d", "on", mapOf("device_class" to "door"))))
        assertEquals("mdi:motion-sensor-off", Icons.fallback(entity("binary_sensor.m", "off", mapOf("device_class" to "motion"))))
        assertEquals("mdi:thermometer", Icons.fallback(entity("sensor.t", "20", mapOf("device_class" to "temperature"))))
        assertEquals("mdi:eye", Icons.fallback(entity("sensor.x", "20")))
        assertEquals("mdi:robot-vacuum", Icons.fallback(entity("vacuum.x", "docked")))
        assertEquals("mdi:bookmark", Icons.fallback(entity("zzz.x", "on")))
    }

    @Test fun batteryAndWeather() {
        fun b(s: String) = Icons.fallback(entity("sensor.b", s, mapOf("device_class" to "battery")))
        assertEquals("mdi:battery", b("100"))
        assertEquals("mdi:battery-70", b("72"))
        assertEquals("mdi:battery-10", b("12"))
        assertEquals("mdi:battery-outline", b("2"))
        assertEquals("mdi:battery-unknown", b("n/a"))
        assertEquals("mdi:weather-pouring", Icons.fallback(entity("weather.w", "pouring")))
        assertEquals("mdi:weather-partly-cloudy", Icons.fallback(entity("weather.w", "partlycloudy")))
        assertEquals("mdi:shield-home", Icons.fallback(entity("alarm_control_panel.a", "armed_home")))
    }

    @Test fun everyDefaultExistsInTheFont() {
        val domains = listOf("light", "switch", "input_boolean", "climate", "water_heater", "fan", "humidifier", "cover", "valve", "lock", "media_player",
            "camera", "person", "device_tracker", "scene", "script", "automation", "input_select", "input_number", "input_button", "weather", "sun",
            "update", "schedule", "timer", "vacuum", "lawn_mower", "siren", "remote", "alarm_control_panel", "binary_sensor", "sensor", "zzz")
        val states = listOf("on", "off", "locked", "unlocked", "jammed", "locking", "armed_home", "armed_night", "armed_vacation", "armed_away", "triggered",
            "disarmed", "pending", "home", "not_home", "above_horizon", "below_horizon", "sunny", "clear-night", "cloudy", "exceptional", "fog", "hail",
            "lightning", "lightning-rainy", "partlycloudy", "pouring", "rainy", "snowy", "snowy-rainy", "windy", "windy-variant", "open", "closed", "50", "2", "100")
        val classes = listOf(null, "garage", "gate", "door", "window", "curtain", "garage_door", "opening", "motion", "occupancy", "presence", "moisture",
            "smoke", "battery", "connectivity", "problem", "lock", "temperature", "humidity", "power", "energy", "illuminance", "pressure", "carbon_dioxide",
            "pm25", "timestamp", "water", "voltage")
        for (d in domains) for (s in states) for (c in classes) {
            val name = Icons.fallback(entity("$d.x", s, if (c != null) mapOf("device_class" to c) else emptyMap()))
            assertTrue(mdi.contains(name), "$name ($d $s $c) is not an MDI icon")
        }
        assertTrue(mdi.contains(Icons.UNKNOWN))
    }
}
