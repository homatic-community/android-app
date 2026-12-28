package com.istvanmakary.homatic.core.moreinfo

import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.format.HAColor
import com.istvanmakary.homatic.core.support.entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Light colour controls and icon colour (iOS `LightColorControls`, `Format.lightColor`). */
class LightColorTest {
    @Test fun controlsFollowSupportedModes() {
        val both = entity("light.a", "on", mapOf("supported_color_modes" to listOf("color_temp", "hs")))
        assertTrue(LightColor.supportsTemperature(both))
        assertTrue(LightColor.supportsColor(both))
        val rgbw = entity("light.a", "on", mapOf("supported_color_modes" to listOf("rgbw")))
        assertFalse(LightColor.supportsTemperature(rgbw))
        assertTrue(LightColor.supportsColor(rgbw))
        val dim = entity("light.a", "on", mapOf("supported_color_modes" to listOf("brightness")))
        assertFalse(LightColor.supportsTemperature(dim))
        assertFalse(LightColor.supportsColor(dim))
    }

    @Test fun kelvinRangeFallsBackWhenMissingOrInverted() {
        assertEquals(2202.0..6535.0, LightColor.kelvinRange(entity("light.a", "on", mapOf("min_color_temp_kelvin" to 2202, "max_color_temp_kelvin" to 6535))))
        assertEquals(2000.0..6500.0, LightColor.kelvinRange(entity("light.a", "on")))
        assertEquals(2000.0..6500.0, LightColor.kelvinRange(entity("light.a", "on", mapOf("min_color_temp_kelvin" to 6000, "max_color_temp_kelvin" to 3000))))
    }

    @Test fun hsDefaultsToWarmWhite() {
        assertEquals(210.0 to 70.0, LightColor.hs(entity("light.a", "on", mapOf("hs_color" to listOf(210, 70)))))
        assertEquals(30.0 to 0.0, LightColor.hs(entity("light.a", "on")))
        assertEquals(100.0, LightColor.saturationForHue(2.0))
        assertEquals(40.0, LightColor.saturationForHue(40.0))
    }

    @Test fun colourConversions() {
        assertEquals(Triple(255, 255, 255), LightColor.kelvinRgb(6600.0))
        val warm = LightColor.kelvinRgb(2700.0)
        assertEquals(255, warm.first)
        assertTrue(warm.third < warm.second)
        assertEquals(Triple(255, 0, 0), LightColor.hsRgb(0.0, 100.0))
        assertEquals(Triple(0, 0, 255), LightColor.hsRgb(240.0, 100.0))
        assertEquals(Triple(255, 255, 255), LightColor.hsRgb(120.0, 0.0))
    }

    @Test fun iconTakesTheLightsColourUnlessNearWhite() {
        val blue = entity("light.a", "on", mapOf("rgb_color" to listOf(77, 153, 255)))
        assertEquals(0xFF4D99FF.toInt(), Format.domainColor(blue)?.argb)
        assertNull(Format.lightColor(entity("light.a", "on", mapOf("rgb_color" to listOf(255, 249, 253)))))
        assertEquals(HAColor.amber, Format.domainColor(entity("light.a", "on", mapOf("rgb_color" to listOf(255, 249, 253)))))
        assertNull(Format.domainColor(entity("light.a", "off", mapOf("rgb_color" to listOf(77, 153, 255)))))
    }
}
