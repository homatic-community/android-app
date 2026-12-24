package com.istvanmakary.homatic.core.charts

import com.istvanmakary.homatic.core.support.entity
import com.istvanmakary.homatic.core.tr
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Port of iOS `DialTests` (CardHelpersTests.swift) plus the thermostat dial's pure parts. */
class DialTest {
    private val cx = 100.0
    private val cy = 100.0

    /** A point on the ring at `deg` (0 = right, clockwise: screen coordinates). */
    private fun at(deg: Double, r: Double = 80.0) = (cx + r * cos(Math.toRadians(deg))) to (cy + r * sin(Math.toRadians(deg)))
    private fun value(p: Pair<Double, Double>, previous: Double) = DialRing.value(p.first, p.second, cx, cy, previous)

    @Test fun angleToValue() {
        assertTrue(abs(value(at(135.0), 0.0)!! - 0) < 1e-9) // ring start (bottom left)
        assertTrue(abs(value(at(270.0), 0.4)!! - 0.5) < 1e-9) // top
        assertTrue(abs(value(at(45.0), 0.9)!! - 1) < 1e-9) // end (bottom right)
    }

    @Test fun centreGivesNothing() {
        assertNull(DialRing.value(105.0, 105.0, cx, cy, 0.5))
    }

    @Test fun gapHoldsTheNearEnd() {
        assertEquals(1.0, value(at(90.0), 0.9))
        assertEquals(0.0, value(at(90.0), 0.1))
    }

    @Test fun noJumpAcrossTheGap() {
        // from near the end straight to near the start: stays at the end
        assertEquals(1.0, value(at(140.0), 0.95))
        assertEquals(0.0, value(at(40.0), 0.05))
    }

    @Test fun fraction() {
        assertEquals(0.5, (10.0..30.0).fraction(20.0))
        assertEquals(0.0, (10.0..30.0).fraction(5.0))
        assertEquals(1.0, (10.0..30.0).fraction(50.0))
        assertEquals(0.0, (10.0..10.0).fraction(10.0))
    }

    @Test fun grabbingNeedsTheRing() {
        assertTrue(DialRing.grabbed(188.0, 100.0, cx, cy, 200.0)) // on the ring (radius 95.5)
        assertFalse(DialRing.grabbed(100.0, 100.0, cx, cy, 200.0)) // the middle
        assertEquals(135.0, DialRing.arcSweep(0.5))
    }

    @Test fun thermostatRangeSnapAndFormat() {
        val dial = TargetDial(TargetDial.Kind.CLIMATE)
        val c = entity("climate.c", "heat", mapOf("temperature" to 21.0, "current_temperature" to 20.4, "hvac_action" to "heating"))
        val r = dial.range(c)
        assertEquals(TargetDial.Range(7.0, 35.0, 0.5), r)
        assertEquals(TargetDial.Range(10.0, 30.0, 1.0), dial.range(entity("climate.c", "heat", mapOf("min_temp" to 10, "max_temp" to 30, "temperature_unit" to "°F"))))
        assertEquals(21.0, dial.targetValue(c))
        assertEquals(20.4, dial.currentValue(c))
        assertEquals(21.5, dial.snap(21.37, r))
        assertEquals(35.0, dial.snap(99.0, r))
        assertEquals(7.0, dial.snap(-3.0, r))
        assertEquals(14.0 / 28, dial.ringValue(c, null), 1e-9)
        assertEquals(0.0, dial.ringValue(entity("climate.c", "off", mapOf("temperature" to 21.0)), null))
        assertEquals(ChartColors.DEEP_ORANGE, dial.accent(c))
        assertEquals(ChartColors.BLUE, dial.accent(entity("climate.c", "cool")))
        assertEquals(ChartColors.AMBER, dial.accent(entity("climate.c", "heat", mapOf("hvac_action" to "idle"))))
        assertEquals(34.5, dial.stepDown(35.0, r))
        assertEquals(35.0, dial.stepUp(35.0, r))
        assertEquals("21.5", com.istvanmakary.homatic.core.support.withLocale("en") { dial.format(21.5, 0.5) })
    }

    @Test fun humidifierDial() {
        val dial = TargetDial(TargetDial.Kind.HUMIDIFIER)
        val h = entity("humidifier.h", "on", mapOf("humidity" to 55, "current_humidity" to 48, "action" to "drying"))
        assertEquals(TargetDial.Range(0.0, 100.0, 1.0), dial.range(h))
        assertEquals(55.0, dial.targetValue(h))
        assertEquals(ChartColors.LIGHT_BLUE, dial.accent(h))
        assertEquals(tr("Drying"), dial.actionText(h) { "word:$it" })
        assertEquals("word:fan", dial.actionText(entity("humidifier.h", "on", mapOf("action" to "fan"))) { "word:$it" })
        assertEquals("word:on", dial.actionText(entity("humidifier.h", "on")) { "word:$it" })
        assertEquals("80", dial.format(80.0, 1.0))
    }

    @Test fun lightDial() {
        assertEquals(0.2, LightDial.brightness(entity("light.l", "on", mapOf("brightness" to 51))))
        assertEquals(1.0, LightDial.brightness(entity("light.l", "on")))
        assertEquals(0.0, LightDial.brightness(entity("light.l", "off", mapOf("brightness" to 51))))
        assertEquals(0.3, LightDial.brightness(entity("light.l", "on"), 0.3))
        assertTrue(LightDial.dimmable(entity("light.l", "on", mapOf("brightness" to 5))))
        assertTrue(LightDial.dimmable(entity("light.l", "on", mapOf("supported_color_modes" to listOf("onoff", "brightness")))))
        assertFalse(LightDial.dimmable(entity("light.l", "on", mapOf("supported_color_modes" to listOf("onoff")))))
        assertFalse(LightDial.dimmable(entity("light.l", "on")))
        assertEquals(0.01, LightDial.held(0.0))
        assertEquals(1.0, LightDial.brightnessPct(0.004))
        assertEquals(43.0, LightDial.brightnessPct(0.426))
    }
}
