package com.istvanmakary.homatic.core.charts

import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.support.withLocale
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

private val zone = ZoneId.of("Europe/Budapest")
private val cal = ChartCalendar(zone)

private fun local(s: String): Instant = LocalDateTime.parse(s.replace(' ', 'T')).atZone(zone).toInstant()
private fun spec(vararg p: Pair<String, Any?>) = ApexSpec(json(mapOf(*p)))
private fun pts(vararg p: Pair<Instant, Double>) = p.map { TimedValue(it.first, it.second) }

/** Port of iOS `ApexChartsTests.swift`. */
class ApexChartsTest {
    @Test fun durations() {
        fun d(s: String?) = ApexDuration.parse(s)
        assertEquals(ApexDuration(1, CalUnit.YEAR), d("1y"))
        assertEquals(ApexDuration(5, CalUnit.YEAR), d("5y"))
        assertEquals(ApexDuration(12, CalUnit.MONTH), d("12month"))
        assertEquals(ApexDuration(1, CalUnit.WEEK_OF_YEAR), d("1w"))
        assertEquals(ApexDuration(2, CalUnit.DAY), d("2d"))
        assertEquals(ApexDuration(4, CalUnit.HOUR), d("4h"))
        assertEquals(ApexDuration(30, CalUnit.MINUTE), d("30min"))
        assertEquals(ApexDuration(1, CalUnit.DAY), d("day"))
        assertTrue(d("") == null && d(null) == null && d("3x") == null && d("0d") == null)
    }

    @Test fun statisticsDetection() {
        assertFalse(spec("series" to listOf(mapOf("entity" to "sensor.a"))).usesStatistics)
        assertTrue(spec("series" to listOf(mapOf("entity" to "sensor.a", "statistics" to mapOf("type" to "change")))).usesStatistics)
        assertTrue(spec("series" to listOf(mapOf("entity" to "sensor.a", "group_by" to mapOf("func" to "avg", "duration" to "1d")))).usesStatistics)
    }

    @Test fun seriesDefaults() {
        val s = spec("header" to mapOf("title" to "T", "show" to false), "series" to listOf(
            mapOf("entity" to "sensor.a", "type" to "column", "yaxis_id" to "kwh", "color" to "#ff0000", "float_precision" to 1,
                "statistics" to mapOf("type" to "change", "period" to "month"), "group_by" to mapOf("func" to "sum", "duration" to "1y"),
                "show" to mapOf("in_legend" to false)),
            mapOf("entity" to "sensor.b"),
        ))
        assertNull(s.title)
        assertEquals(2, s.series.size)
        val a = s.series[0]
        val b = s.series[1]
        assertTrue(a.kind == "column" && a.axis == "kwh" && a.precision == 1 && a.color != null)
        assertEquals(ChartColors.hex(0xFF0000), a.color)
        assertTrue(a.statType == "change" && a.period == "month" && a.groupFunc == "sum" && a.groupBy?.unit == CalUnit.YEAR)
        assertTrue(!a.inLegend && a.inChart && a.statSource)
        assertTrue(b.kind == "line" && b.statType == "mean" && b.period == "hour" && b.groupBy == null && !b.statSource)
    }

    @Test fun windowEndsAtTheEndOfTheYear() {
        val s = spec("graph_span" to "5y", "span" to mapOf("end" to "year"), "series" to emptyList<Any>())
        val (start, end) = s.window(local("2026-12-24 10:00"), cal)
        assertEquals(local("2027-01-01 00:00"), end)
        assertEquals(local("2022-01-01 00:00"), start)
        val plain = spec("graph_span" to "2d", "series" to emptyList<Any>()).window(local("2026-12-24 10:00"), cal)
        assertTrue(plain.first == local("2026-12-22 10:00") && plain.second == local("2026-12-24 10:00"))
    }

    @Test fun groupByYearSums() {
        val p = pts(
            local("2021-12-01 00:00") to 99.0, // before the window: dropped
            local("2022-07-01 00:00") to 10.0, local("2022-12-01 00:00") to 5.0,
            local("2023-01-01 00:00") to 1.0, local("2023-06-01 00:00") to 2.0,
            local("2025-03-01 00:00") to 7.0, // 2024 has no data: no bucket
        )
        val out = ApexSpec.group(p, ApexDuration(1, CalUnit.YEAR), "sum", local("2022-01-01 00:00"), cal)
        assertEquals(listOf(local("2022-01-01 00:00"), local("2023-01-01 00:00"), local("2025-01-01 00:00")), out.map { it.time })
        assertEquals(listOf(15.0, 3.0, 7.0), out.map { it.value })
    }

    @Test fun groupAlignsCalendarUnitsAndKeepsFixedSteps() {
        val p = pts(local("2026-12-01 05:00") to 1.0, local("2026-12-01 07:00") to 3.0, local("2026-12-01 09:00") to 5.0)
        // a 1d bucket starts at midnight even when the window starts mid-day
        val day = ApexSpec.group(p, ApexDuration(1, CalUnit.DAY), "avg", local("2026-12-01 04:30"), cal)
        assertEquals(listOf(local("2026-12-01 00:00")), day.map { it.time })
        assertEquals(listOf(3.0), day.map { it.value })
        // 4h steps run from the window start
        val fixed = ApexSpec.group(p, ApexDuration(4, CalUnit.HOUR), "max", local("2026-12-01 04:00"), cal)
        assertEquals(listOf(local("2026-12-01 04:00"), local("2026-12-01 08:00")), fixed.map { it.time })
        assertEquals(listOf(3.0, 5.0), fixed.map { it.value })
    }

    @Test fun reducers() {
        val v = listOf(4.0, 1.0, 3.0, 2.0)
        assertEquals(2.5, ApexSpec.reduce(v, "avg"))
        assertTrue(ApexSpec.reduce(v, "min") == 1.0 && ApexSpec.reduce(v, "max") == 4.0 && ApexSpec.reduce(v, "sum") == 10.0)
        assertTrue(ApexSpec.reduce(v, "first") == 4.0 && ApexSpec.reduce(v, "last") == 2.0)
        assertTrue(ApexSpec.reduce(v, "delta") == 3.0 && ApexSpec.reduce(v, "diff") == -2.0)
        assertTrue(ApexSpec.reduce(v, "median") == 2.5 && ApexSpec.reduce(listOf(5.0, 1.0, 3.0), "median") == 3.0)
        assertNull(ApexSpec.reduce(emptyList(), "avg"))
    }

    @Test fun panelsFollowTheAxes() {
        val s = spec("yaxis" to listOf(mapOf("id" to "a"), mapOf("id" to "b")), "series" to listOf(
            mapOf("entity" to "x", "yaxis_id" to "b"), mapOf("entity" to "y"), mapOf("entity" to "z", "yaxis_id" to "nope"),
            mapOf("entity" to "w", "show" to mapOf("in_chart" to false), "yaxis_id" to "b")))
        assertEquals(listOf(listOf(1, 2), listOf(0)), s.panels().map { it.series })
        assertEquals(listOf("a", "b"), s.panels().map { it.axis?.id })
    }

    @Test fun barUnitFollowsGroupByThenPeriod() {
        val s = spec("series" to listOf(
            mapOf("entity" to "x", "group_by" to mapOf("func" to "sum", "duration" to "1d")),
            mapOf("entity" to "y", "statistics" to mapOf("period" to "month")),
            mapOf("entity" to "z", "group_by" to mapOf("func" to "sum", "duration" to "4h"))))
        assertEquals(CalUnit.DAY, s.barUnit(listOf(0)))
        assertEquals(CalUnit.MONTH, s.barUnit(listOf(1)))
        assertEquals(CalUnit.HOUR, s.barUnit(listOf(2))) // 4h is a fixed step: the period's unit
        assertEquals(CalUnit.HOUR, s.barUnit(emptyList()))
    }

    @Test fun yDomainAddsHeadroomAndKeepsBarsOnZero() {
        val s = spec("series" to emptyList<Any>())
        fun m(kind: String, v: Double) = ApexMark(0, "s", Instant.EPOCH, v, kind, null)
        val bars = s.yDomain(null, listOf(m("column", 4.0), m("column", 10.0)))
        assertEquals(0.0, bars.start)
        assertEquals(10.8, bars.endInclusive, 1e-9)
        val line = s.yDomain(null, listOf(m("line", 4.0), m("line", 10.0)))
        assertEquals(4.0, line.start)
        assertEquals(10.48, line.endInclusive, 1e-9)
        assertEquals(4.0..6.0, s.yDomain(ApexAxis(null, 4.0, 6.0, null, false), listOf(m("line", 5.0))))
        val flat = s.yDomain(null, listOf(m("line", 5.0)))
        assertTrue(flat.start < 5.0 && flat.endInclusive > 5.0)
    }
}

class ApexAxisTest {
    @Test fun ticksRespectDecimals() {
        // 13...15 C with decimals: 0 gives whole degrees only
        val t = ApexSpec.ticks(13.2..15.1, 3, 0)
        assertTrue(t.values == listOf(14.0, 15.0) && t.decimals == 0)
        assertEquals(t.values.size, t.values.toSet().size)
    }

    @Test fun ticksPickRoundSteps() {
        val kwh = ApexSpec.ticks(0.0..8100.0, 4, null)
        assertTrue(kwh.values == listOf(0.0, 2500.0, 5000.0, 7500.0) && kwh.decimals == 0)
        val cop = ApexSpec.ticks(0.0..4.0, 4, 1)
        assertTrue(cop.values == listOf(0.0, 1.0, 2.0, 3.0, 4.0) && cop.decimals == 1)
        val small = ApexSpec.ticks(1.9..2.6, 3, null)
        assertTrue(small.values == listOf(2.0, 2.25, 2.5) && small.decimals == 2)
    }

    @Test fun xDomainCoversWholeUnits() {
        val d = ApexSpec.xDomain(Instant.parse("2026-06-01T09:41:00Z"), Instant.parse("2026-12-01T09:41:00Z"), CalUnit.MONTH, cal)
        assertEquals(Instant.parse("2026-05-31T22:00:00Z"), d.start) // Jun 1 local
        assertEquals(Instant.parse("2026-12-31T23:00:00Z"), d.endInclusive) // Jan 1 local
    }
}

class ApexNiceAxisTest {
    @Test fun freeBoundsGrowToRoundTicks() {
        val (d, t) = ApexSpec.niceAxis(14.1..15.4, 3, 0, fixedMin = false, fixedMax = false)
        assertTrue(d == 14.0..16.0 && t.values == listOf(14.0, 15.0, 16.0))
    }

    @Test fun fixedBoundsStay() {
        val (d, t) = ApexSpec.niceAxis(0.0..4.0, 4, 1, fixedMin = true, fixedMax = true)
        assertTrue(d == 0.0..4.0 && t.values == listOf(0.0, 1.0, 2.0, 3.0, 4.0))
        val (d2, _) = ApexSpec.niceAxis(0.0..8100.0, 4, null, fixedMin = true, fixedMax = false)
        assertEquals(0.0..10000.0, d2)
    }
}

class ApexLogAxisTest {
    @Test fun decadesAroundTheValues() {
        val (d, t) = ApexSpec.logAxis(listOf(2.48, 13.6, 2318.0, 7401.0), null, null)
        assertTrue(d == 1.0..10000.0 && t.values == listOf(1.0, 10.0, 100.0, 1000.0, 10000.0) && t.decimals == 0)
    }

    @Test fun smallValuesAndZeros() {
        val (d, t) = ApexSpec.logAxis(listOf(0.0, -3.0, 0.4, 5.0), null, null)
        assertTrue(d == 0.1..10.0 && t.values == listOf(0.1, 1.0, 10.0) && t.decimals == 1)
    }

    @Test fun configBoundsWin() {
        val (d, _) = ApexSpec.logAxis(listOf(3.0, 300.0), 1.0, 1000.0)
        assertEquals(1.0..1000.0, d)
        assertEquals(1.0..10.0, ApexSpec.logAxis(emptyList(), null, null).domain)
    }
}

class ApexConfigTest {
    @Test fun logarithmicFromApexConfig() {
        // apexcharts-card only accepts it inside apex_config; the root key is the native shorthand
        assertEquals(true, spec("yaxis" to listOf(mapOf("apex_config" to mapOf("logarithmic" to true))), "series" to emptyList<Any>()).axes.firstOrNull()?.log)
        assertEquals(true, spec("yaxis" to listOf(mapOf("logarithmic" to true)), "series" to emptyList<Any>()).axes.firstOrNull()?.log)
        assertEquals(false, spec("yaxis" to listOf(mapOf("min" to 1)), "series" to emptyList<Any>()).axes.firstOrNull()?.log)
    }
}

class ApexHeaderTest {
    @Test fun statesFollowTheHeader() {
        assertTrue(spec("header" to mapOf("title" to "T"), "series" to emptyList<Any>()).showStates)
        assertFalse(spec("header" to mapOf("title" to "T", "show_states" to false), "series" to emptyList<Any>()).showStates)
        assertFalse(spec("header" to mapOf("show" to false), "series" to emptyList<Any>()).showStates)
        assertFalse(spec("series" to emptyList<Any>()).showStates)
    }

    @Test fun seriesCanLeaveTheHeader() {
        val s = spec("header" to mapOf("title" to "T"), "series" to listOf(
            mapOf("entity" to "sensor.a", "show" to mapOf("in_header" to false)), mapOf("entity" to "sensor.b")))
        assertTrue(!s.series[0].inHeader && s.series[1].inHeader)
        val states = s.headerStates(mapOf(1 to listOf(TimedValue(Instant.EPOCH, 2.48))), { "name $it" }, { "kWh" })
        assertEquals(listOf(ApexHeaderState(1, ApexSpec.fractionText(2.48, 2), "kWh", "name sensor.b", ChartColors.paletteColor(1))), states)
        assertEquals("–", s.headerStates(emptyMap(), { it }, { null }).first().value)
    }

    @Test fun hungarianNumbersGroupFromFiveDigits() {
        withLocale("hu") {
            assertEquals("5866", ApexSpec.fractionText(5866.0, 0))
            assertEquals("10\u00a0000", ApexSpec.fractionText(10000.0, 0))
            assertEquals("1,90", ApexSpec.fractionText(1.9, 2))
        }
    }

    @Test fun valueText() {
        withLocale("en") {
            assertEquals("2,318", ApexSpec.valueText(2318.3, null))
            assertEquals("2.48", ApexSpec.valueText(2.48, null))
            assertEquals("13.3", ApexSpec.valueText(13.34, 1))
        }
        assertNotNull(ApexSpec.valueText(1.0, null))
    }

    @Test fun bubbleListsTheTappedBucket() {
        val s = spec("series" to listOf(mapOf("entity" to "sensor.a", "name" to "A", "float_precision" to 1, "unit" to "kWh")))
        val day = local("2026-12-02 00:00")
        val lines = withLocale("en") {
            s.bubbleLines(listOf(0), mapOf(0 to pts(local("2026-12-02 00:00") to 1.25)), day, CalUnit.DAY, { it }, { null }, cal)
        }
        assertEquals(listOf(ChartColors.paletteColor(0) to "A: 1.2 kWh"), lines)
    }
}
