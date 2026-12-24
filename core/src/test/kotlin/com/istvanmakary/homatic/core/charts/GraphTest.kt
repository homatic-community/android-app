package com.istvanmakary.homatic.core.charts

import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.support.entity
import com.istvanmakary.homatic.core.support.withLocale
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

fun date(iso: String): Instant = Instant.parse(iso)

private val t0 = date("2026-12-01T00:00:00Z")
private fun t(h: Double): Instant = t0.plusSec(h * 3600)
private fun t(h: Int): Instant = t(h.toDouble())

/** Port of iOS `GraphTests.swift`. */
class HistoryChartTest {
    @Test fun numericIDsNeedMostlyNumbers() {
        val data = mapOf(
            "sensor.a" to listOf(t(0) to "1", t(1) to "unavailable", t(2) to "3"),
            "sensor.b" to listOf(t(0) to "1", t(1) to "x", t(2) to "y"),
            "light.l" to listOf(t(0) to "on"),
        )
        assertEquals(listOf("sensor.a"), HistoryChart.numericIDs(listOf("sensor.a", "sensor.b", "light.l", "sensor.none"), data))
    }

    @Test fun smoothFewPointsExtendsToTheEnd() {
        assertTrue(HistoryChart.smooth(emptyList(), t(0), t(10)).isEmpty())
        val out = HistoryChart.smooth(listOf(TimedValue(t(1), 5.0)), t(0), t(10))
        assertEquals(listOf(t(1), t(10)), out.map { it.time })
        assertEquals(listOf(5.0, 5.0), out.map { it.value })
    }

    @Test fun smoothIsTimeWeighted() {
        // 0 until 6 h, then 10; 2.5 h buckets: the third (5...7.5 h) is 1 h of 0 and 1.5 h of 10 = 6
        val pts = listOf(TimedValue(t(0), 0.0), TimedValue(t(6), 10.0), TimedValue(t(8), 10.0))
        val out = HistoryChart.smooth(pts, t(0), t(10), buckets = 4)
        assertEquals(listOf(0.0, 0.0, 0.0, 6.0, 10.0, 10.0), out.map { it.value })
        assertEquals(t(0), out.first().time) // first raw point kept
        assertEquals(t(10), out.last().time)
        assertEquals(t(1.25), out[1].time) // bucket midpoint
    }

    @Test fun smoothClipsToTheWindow() {
        val pts = listOf(TimedValue(t(-5), 2.0), TimedValue(t(-1), 4.0), TimedValue(t(2), 6.0))
        val out = HistoryChart.smooth(pts, t(0), t(4), buckets = 2)
        // value in force from the start is 4 (set before the window), 6 from 2 h
        assertEquals(listOf(4.0, 6.0, 6.0), out.map { it.value })
    }

    @Test fun chartFormats() {
        assertEquals(TimeFormat.HOUR_MINUTE, ChartTime.axisFormat(24.0 * 3600))
        assertEquals(TimeFormat.WEEKDAY, ChartTime.axisFormat(7.0 * 86400))
        assertEquals(TimeFormat.MONTH_DAY, ChartTime.axisFormat(30.0 * 86400))
        assertEquals(TimeFormat.MONTH, ChartTime.axisFormat(365.0 * 86400))
    }

    @Test fun duration() {
        withLocale("en") {
            assertEquals("1h 30m", ChartTime.durationText(5400.0))
            assertNotEquals(ChartTime.durationText(60.0), ChartTime.durationText(5400.0))
        }
        withLocale("hu") { assertEquals("1 ó 30 p", ChartTime.durationText(5400.0)) }
    }

    @Test fun linePointsAreNamedAndSmoothed() {
        val data = mapOf("sensor.a" to listOf(t(0) to "1", t(2) to "3"), "light.l" to listOf(t(0) to "on"))
        val pts = HistoryChart.linePoints(listOf("sensor.a", "light.l"), data, t(0), t(4), { "A" })
        assertEquals(listOf("A", "A", "A"), pts.map { it.series }) // two raw points + the extension to the end
        assertEquals(listOf(1.0, 3.0, 3.0), pts.map { it.value })
        assertEquals(listOf("light.l"), HistoryChart.timelineIDs(listOf("sensor.a", "light.l", "none"), data))
    }

    @Test fun sparkScalePadsTheValues() {
        val s = SparkScale.of(listOf(10.0, 20.0))
        assertEquals(8.8, s.lower, 1e-9)
        assertEquals(21.2, s.upper, 1e-9)
        assertEquals(-0.12 - 0.0, SparkScale.of(listOf(0.0, 1.0)).lower, 1e-9)
    }
}

class TimelineTest {
    @Test fun spansAreClippedAndLabelled() = withLocale("hu") {
        val e = entity("light.l", "on")
        val s = TimelineChart.spans(e, listOf(t(-2) to "off", t(1) to "on", t(3) to "off", t(9) to "on"), t(0), t(5))
        assertEquals(listOf(t(0), t(1), t(3)), s.map { it.start })
        assertEquals(listOf(t(1), t(3), t(5)), s.map { it.end })
        assertEquals(listOf("Ki", "Be", "Ki"), s.map { it.state })
        assertTrue(s.all { it.row == "light.l" })
    }

    @Test fun colors() {
        val l = entity("light.l", "off")
        assertEquals(ChartColors.AMBER, TimelineChart.color(l, "on"))
        assertEquals(ChartColors.withOpacity(ChartColors.GRAY, 0.45), TimelineChart.color(l, "off"))
        assertEquals(ChartColors.withOpacity(ChartColors.GRAY, 0.15), TimelineChart.color(l, "unavailable"))
        val sel = entity("input_select.m", "a")
        // multi-state: stable per state, different for different states
        assertEquals(TimelineChart.color(sel, "eco"), TimelineChart.color(sel, "eco"))
        assertNotEquals(TimelineChart.color(sel, "eco"), TimelineChart.color(sel, "comfort"))
    }
}

class ClimateSeriesTest {
    private val series: ClimateSeries
        get() = ClimateSeries.parse(listOf(
            Triple(t(0), "heat", attrs("current_temperature" to 20, "temperature" to 21, "hvac_action" to "heating")),
            Triple(t(1), "heat", attrs("current_temperature" to 20, "temperature" to 21, "hvac_action" to "idle")), // same temp: dropped
            Triple(t(2), "off", attrs("current_temperature" to 21, "hvac_action" to "off")),
            Triple(t(3), "cool", attrs("current_temperature" to 22, "temperature" to 20, "hvac_action" to "cooling")),
        ), t(0), t(4))

    private fun attrs(vararg p: Pair<String, Any>) = p.associate { it.first to json(it.second) }

    @Test fun measuredKeepsChangesAndReachesTheEnd() {
        assertEquals(listOf(t(0), t(2), t(3), t(4)), series.measured.map { it.time })
        assertEquals(listOf(20.0, 21.0, 22.0, 22.0), series.measured.map { it.value })
    }

    @Test fun targetBreaksWhileOff() {
        assertEquals(listOf(t(0), t(2), t(3), t(4)), series.target.map { it.time })
        assertEquals(listOf(21.0, 21.0, 20.0, 20.0), series.target.map { it.value })
        assertEquals(listOf(1, 1, 2, 2), series.target.map { it.segment })
        assertEquals(21.0, series.valuesAt(t(1)).target)
        assertNull(series.valuesAt(t(2.5)).target) // off
        assertEquals(20.0, series.valuesAt(t(3.5)).target)
    }

    @Test fun activeSpans() {
        val s = series
        assertEquals(2, s.active.size)
        assertTrue(s.active[0].start == t(0) && s.active[0].end == t(1) && !s.active[0].cooling)
        assertTrue(s.active[1].start == t(3) && s.active[1].end == t(4) && s.active[1].cooling)
        assertFalse(s.isCooling)
        assertEquals(7200.0, s.activeSeconds(t(0), t(4)))
        assertEquals(3600.0, s.activeSeconds(t(0.5), t(3.5)))
        assertTrue(s.valuesAt(t(0.5)).active && !s.valuesAt(t(1.5)).active)
        assertEquals(21.0, s.valuesAt(t(2.5)).measured)
    }

    @Test fun empty() {
        val s = ClimateSeries.parse(emptyList(), t(0), t(1))
        assertTrue(s.isEmpty && s.active.isEmpty())
        assertNull(s.valuesAt(t(0.5)).measured)
    }

    @Test fun humidifierUsesItsOwnKeys() {
        val s = ClimateSeries.parse(listOf(
            Triple(t(0), "on", attrs("current_humidity" to 40, "humidity" to 50, "action" to "drying")),
        ), t(0), t(2), humidity = true)
        assertEquals(listOf(40.0, 40.0), s.measured.map { it.value })
        assertTrue(s.humidity && s.isCooling)
        assertEquals(ChartColors.AMBER, s.activeColor())
        assertEquals(ChartColors.LIGHT_BLUE, s.accent)
    }
}

class ChartZoomTest {
    private val s = date("2026-12-01T00:00:00Z")
    private val e = date("2026-12-01T10:00:00Z")

    @Test fun windows() {
        assertEquals(s to e, ChartZoom().window(s, e))
        assertTrue(!ChartZoom().isZoomed && ChartZoom(scale = 2.0).isZoomed)
        val z = ChartZoom(scale = 2.0, origin = s.plusSec(3600.0))
        assertEquals(s.plusSec(3600.0) to s.plusSec(6 * 3600.0), z.window(s, e))
        // origin past the end: clamped so the window still fits
        val late = ChartZoom(scale = 2.0, origin = e)
        assertEquals(s.plusSec(5 * 3600.0) to e, late.window(s, e))
        val early = ChartZoom(scale = 4.0, origin = s.plusSec(-3600.0))
        assertEquals(s, early.window(s, e).first)
    }

    @Test fun pinchRescalesAroundTheCentre() {
        val z = ChartZoom().rescaled(2.0, s, e, maxScale = 24.0)
        assertEquals(s.plusSec(2.5 * 3600) to s.plusSec(7.5 * 3600), z.window(s, e))
        assertEquals(24.0, ChartZoom().rescaled(100.0, s, e, maxScale = 24.0).scale)
        assertEquals(1.0, z.rescaled(0.2, s, e, maxScale = 24.0).scale)
    }
}
