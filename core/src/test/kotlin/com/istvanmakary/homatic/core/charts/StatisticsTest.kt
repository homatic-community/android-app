package com.istvanmakary.homatic.core.charts

import com.istvanmakary.homatic.core.StatPoint
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.support.entity
import com.istvanmakary.homatic.core.support.pinnedNow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The pure parts of `StatisticsScreen.swift` and the statistics-graph card (no iOS tests exist for them). */
class StatisticsTest {
    @Test fun rangeFromHours() {
        assertEquals(StatsRange.DAY, StatsRange.ofHours(24.0))
        assertEquals(StatsRange.DAY, StatsRange.ofHours(30.0))
        assertEquals(StatsRange.WEEK, StatsRange.ofHours(31.0))
        assertEquals(StatsRange.WEEK, StatsRange.ofHours(24.0 * 8))
        assertEquals(StatsRange.MONTH, StatsRange.ofHours(24.0 * 30))
        assertEquals(StatsRange.YEAR, StatsRange.ofHours(24.0 * 41))
        assertEquals("week", StatsRange.YEAR.meanPeriod)
        assertEquals(CalUnit.MONTH, StatsRange.YEAR.changePeriod.unit)
        assertEquals(24.0, StatsRange.DAY.maxZoom)
    }

    @Test fun windowStepsBackWholeRanges() {
        val (s, e) = StatisticsScreen.window(StatsRange.WEEK, 1, pinnedNow)
        assertEquals(pinnedNow.plusSec(-7 * 86400.0), e)
        assertEquals(pinnedNow.plusSec(-14 * 86400.0), s)
    }

    @Test fun kindsAndPlan() {
        assertEquals(StatsKind.CLIMATE, StatsKind.of(entity("climate.c")))
        assertEquals(StatsKind.COUNTER, StatsKind.of(entity("sensor.e", "5", mapOf("state_class" to "total_increasing"))))
        assertEquals(StatsKind.MEASUREMENT, StatsKind.of(entity("sensor.t", "21", mapOf("state_class" to "measurement"))))
        assertEquals(StatsKind.MEASUREMENT, StatsKind.of(entity("input_number.n", "3")))
        assertEquals(StatsKind.TIMELINE, StatsKind.of(entity("light.l")))
        assertEquals(StatsKind.TIMELINE, StatsKind.of(entity("sensor.s", "abc")))
        val kinds = mapOf("m" to StatsKind.MEASUREMENT, "n" to StatsKind.MEASUREMENT, "c" to StatsKind.COUNTER, "t" to StatsKind.TIMELINE, "k" to StatsKind.CLIMATE)
        val stats = mapOf("m" to true, "n" to false)
        val ids = listOf("m", "n", "c", "t", "k")
        val week = StatisticsScreen.plan(StatsRange.WEEK, kinds, stats, ids)
        assertEquals(listOf("m"), week.ltsMeasurements)
        assertEquals(listOf("n", "t"), week.rawIDs)
        assertEquals(listOf("c"), week.counters)
        assertEquals(listOf("k"), week.climates)
        val day = StatisticsScreen.plan(StatsRange.DAY, kinds, stats, ids)
        assertEquals(emptyList<String>(), day.ltsMeasurements)
        assertEquals(listOf("m", "n", "t"), day.rawIDs)
        assertEquals(emptyList<String>(), StatisticsScreen.plan(StatsRange.MONTH, kinds, stats, ids).climates)
    }

    @Test fun measurementsAndCounters() {
        val t0 = date("2026-12-01T00:00:00Z")
        val rows = listOf(
            StatPoint(t0, t0.plusSeconds(3600), mapOf("mean" to 10.0, "min" to 8.0, "max" to 12.0, "change" to 1.0)),
            StatPoint(t0.plusSeconds(3600), t0.plusSeconds(7200), mapOf("mean" to 20.0, "change" to 3.0)),
            StatPoint(t0.plusSeconds(7200), t0.plusSeconds(10800), mapOf("change" to 3.0)),
        )
        val (pts, avg) = StatisticsScreen.measurementFromStats(rows)
        assertEquals(2, pts.size)
        assertEquals(15.0, avg)
        assertEquals(8.0 to 20.0, StatisticsScreen.measurementRange(pts))
        val bars = StatisticsScreen.counterBars(rows)
        assertEquals(listOf(1.0, 3.0, 3.0), bars.map { it.value })
        val sum = StatisticsScreen.counterSummary(bars, StatsRange.WEEK)!!
        assertEquals(7.0, sum.total)
        assertEquals(1.0, sum.dailyAverage)
        assertEquals(bars[1], sum.peak) // the first of equal maxima
        assertNull(StatisticsScreen.counterSummary(bars, StatsRange.DAY)!!.dailyAverage)
        assertNull(StatisticsScreen.counterSummary(emptyList(), StatsRange.DAY))
        assertEquals(bars[1].value, StatisticsScreen.bucket(bars, t0.plusSeconds(4000), CalUnit.HOUR))
        assertEquals(pts[1], StatisticsScreen.nearest(pts, t0.plusSeconds(3000)))
    }

    @Test fun rawMeasurementAverageIsTimeWeighted() {
        val t0 = date("2026-12-01T00:00:00Z")
        val rows = listOf(t0 to "10", t0.plusSeconds(3600) to "20", t0.plusSeconds(7200) to "unavailable")
        val (pts, avg) = StatisticsScreen.measurementFromRaw(rows, t0, t0.plusSeconds(10800))
        assertTrue(pts.isNotEmpty())
        // 10 for 1 h, 20 for 2 h (the last numeric value stays in force)
        assertEquals((10.0 + 20.0 + 20.0) / 3, avg!!, 1e-9)
    }

    @Test fun daysAreClippedToTheWindow() {
        val cal = ChartCalendar()
        val days = StatisticsScreen.days(date("2026-12-01T10:00:00Z"), date("2026-12-03T05:00:00Z"), cal)
        assertEquals(3, days.size)
        assertEquals(date("2026-12-01T10:00:00Z"), days[0].first)
        assertEquals(date("2026-12-01T23:00:00Z"), days[0].second)
        assertEquals(date("2026-12-03T05:00:00Z"), days[2].second)
    }

    @Test fun activeTimeAndTurnOns() {
        val e = entity("light.l")
        val t0 = date("2026-12-01T00:00:00Z")
        val pts = listOf(t0 to "off", t0.plusSeconds(3600) to "on", t0.plusSeconds(7200) to "off", t0.plusSeconds(10800) to "on")
        assertEquals(3600.0 + 3600.0, StatisticsScreen.activeSeconds(e, pts, t0, t0.plusSeconds(14400), t0.plusSeconds(14400)))
        assertEquals(1800.0, StatisticsScreen.activeSeconds(e, pts, t0.plusSeconds(1800), t0.plusSeconds(5400), t0.plusSeconds(14400)))
        assertEquals(2, StatisticsScreen.turnOns(e, pts))
    }

    @Test fun bucketAxes() {
        assertEquals(StatisticsScreen.BucketAxis(CalUnit.HOUR, 6, TimeFormat.HOUR), StatisticsScreen.bucketAxis(CalUnit.HOUR, StatsRange.DAY))
        assertTrue(StatisticsScreen.bucketAxis(CalUnit.DAY, StatsRange.WEEK).centered)
        assertEquals(7, StatisticsScreen.bucketAxis(CalUnit.DAY, StatsRange.MONTH).count)
        assertEquals(TimeFormat.MONTH, StatisticsScreen.bucketAxis(CalUnit.MONTH, StatsRange.YEAR).format)
    }

    @Test fun statisticsGraphCard() {
        val spec = StatisticsGraphSpec.parse(json(mapOf("title" to "T", "chart_type" to "bar", "period" to "month", "days_to_show" to 90,
            "stat_types" to listOf("sum"), "entities" to listOf("sensor.a", mapOf("entity" to "sensor.b", "name" to "B")))))
        assertTrue(spec.bars && spec.statType == "sum" && spec.barUnit == CalUnit.MONTH && spec.hours == 2160.0)
        val t0 = date("2026-12-01T00:00:00Z")
        val pts = spec.points(mapOf("sensor.a" to listOf(StatPoint(t0, t0, mapOf("sum" to 4.0), ), StatPoint(t0, t0, mapOf("mean" to 1.0))),
            "sensor.b" to listOf(StatPoint(t0, t0, mapOf("sum" to 2.0))))) { "name of $it" }
        assertEquals(listOf("name of sensor.a" to 4.0, "B" to 2.0), pts.map { it.series to it.value })
        val d = StatisticsGraphSpec.parse(json(emptyMap<String, Any>()))
        assertTrue(!d.bars && d.days == 30.0 && d.period == "day" && d.statType == "mean" && d.barUnit == CalUnit.DAY)
    }

    @Test fun miniGraphConfig() {
        val s = MiniGraphSpec.parse(json(mapOf("entities" to listOf(mapOf("entity" to "sensor.a", "color" to "#ff9800"), "sensor.b"),
            "line_color" to "red", "show" to mapOf("graph" to "false", "fill" to false), "height" to 100, "hours_to_show" to 6)))
        assertEquals(listOf("sensor.a", "sensor.b"), s.items.map { it.id })
        assertEquals(listOf(ChartColors.hex(0xFF9800), ChartColors.RED), s.colors)
        assertTrue(!s.showGraph && !s.fill && s.showName && s.showLegend && s.hours == 6.0)
        assertEquals(60.0, s.graphHeight)
        assertEquals(ChartColors.paletteColor(2), s.color(2))
        assertEquals(listOf("sensor.x"), MiniGraphSpec.parse(json(mapOf("entity" to "sensor.x"))).items.map { it.id })
    }
}
