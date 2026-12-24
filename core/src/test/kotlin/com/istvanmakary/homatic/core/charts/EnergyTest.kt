package com.istvanmakary.homatic.core.charts

import com.istvanmakary.homatic.core.StatPoint
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.support.pinnedNow
import com.istvanmakary.homatic.core.tr
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Port of iOS `EnergyTests.swift` (the mock-backed load test runs on the parsed settings). */
class EnergyRangeTest {
    private val cal = ChartCalendar()

    @Test fun dayIsTodayByDefault() {
        val r = EnergyRange()
        assertTrue(r.unit == EnergyRange.Unit.DAY && r.isCurrent())
        assertTrue(r.bucket == "hour" && r.bucketUnit == CalUnit.HOUR)
        assertEquals(tr("Today"), r.title())
        assertEquals(cal.startOfDay(pinnedNow), r.interval().start)
        assertEquals(86400.0, r.interval().duration)
    }

    @Test fun stepping() {
        var r = EnergyRange()
        r = r.step(-1)
        assertFalse(r.isCurrent())
        assertEquals(cal.startOfDay(pinnedNow), r.interval().end)
        assertNotEquals(tr("Today"), r.title())
        r = r.step(1)
        assertTrue(r.isCurrent())
    }

    @Test fun buckets() {
        assertEquals("day", EnergyRange(EnergyRange.Unit.WEEK).bucket)
        assertEquals("day", EnergyRange(EnergyRange.Unit.MONTH).bucket)
        assertEquals("month", EnergyRange(EnergyRange.Unit.YEAR).bucket)
        assertEquals(CalUnit.MONTH, EnergyRange(EnergyRange.Unit.YEAR).bucketUnit)
        assertEquals(date("2026-11-30T23:00:00Z"), EnergyRange(EnergyRange.Unit.MONTH).interval().start) // Dec 1, Budapest
    }

    @Test fun keyChangesWithThePeriod() {
        var r = EnergyRange()
        val k = r.key()
        r = r.step(-1)
        assertNotEquals(k, r.key())
        assertNotEquals(k, EnergyRange(EnergyRange.Unit.WEEK).key())
        assertEquals(tr("Week"), EnergyRange.Unit.WEEK.label)
    }

    @Test fun statisticsWindowIsAtLeastADay() {
        assertEquals(24.0, EnergyRange().statisticsHours())
        assertEquals(30.0 * 24, EnergyRange(EnergyRange.Unit.MONTH).step(-1).statisticsHours(), 1.0) // November, whole
    }
}

class EnergyModelTest {
    @Test fun totalsAndConsumption() {
        val m = EnergyModel()
        val d1 = pinnedNow
        val d2 = pinnedNow.plusSeconds(3600)
        m.gridFrom = listOf("g"); m.gridTo = listOf("r"); m.solar = listOf("s"); m.batteryOut = listOf("bo"); m.batteryIn = listOf("bi")
        m.changes = mapOf("g" to mapOf(d1 to 1.0, d2 to 2.0), "r" to mapOf(d1 to 0.5), "s" to mapOf(d2 to 4.0), "bo" to mapOf(d1 to 1.0), "bi" to mapOf(d2 to 1.5))
        assertEquals(6.0, m.at(listOf("g", "s"), d2))
        assertEquals(0.0, m.at(listOf("missing"), d1))
        assertTrue(m.fromGrid == 3.0 && m.toGrid == 0.5 && m.solarTotal == 4.0)
        assertEquals(3.0 + 4.0 + 1.0 - 0.5 - 1.5, m.consumption)
        m.changes = mapOf("r" to mapOf(d1 to 10.0))
        assertEquals(0.0, m.consumption) // never negative
    }

    private val prefs = jsonOf(
        "energy_sources" to listOf(
            jsonOf("type" to "grid", "stat_energy_from" to "sensor.grid_in", "stat_energy_to" to "sensor.grid_out"),
            jsonOf("type" to "solar", "stat_energy_from" to "sensor.solar"),
            jsonOf("type" to "gas", "stat_energy_from" to "sensor.gas"),
            jsonOf("type" to "water", "stat_energy_from" to "sensor.water"),
        ),
        "device_consumption" to listOf(jsonOf("stat_consumption" to "sensor.dev", "name" to "Dryer"), jsonOf("stat_consumption" to "sensor.dev2")),
    )

    @Test fun loadFromTheEnergySettings() {
        val m = EnergyModel()
        m.apply(EnergyPrefs.parse(prefs) { "named $it" })
        assertTrue(!m.noPrefs && m.gridFrom.isNotEmpty() && m.gridTo.isNotEmpty() && m.solar.isNotEmpty() && m.gas.isNotEmpty() && m.water.isNotEmpty())
        assertEquals(listOf(EnergyDevice("sensor.dev", "Dryer"), EnergyDevice("sensor.dev2", "named sensor.dev2")), m.devices)
        // today, hourly, up to the pinned now (10:41 in Budapest): 00...10
        val buckets = m.bucketStarts(EnergyRange())
        assertEquals(11, buckets.size)
        assertEquals(ChartCalendar().startOfDay(pinnedNow), buckets.first())
        assertEquals(m.gridFrom.size + m.gridTo.size + m.solar.size, m.allSeries.size)
        m.applyStatistics(mapOf("sensor.grid_in" to listOf(
            StatPoint(buckets[0], buckets[1], mapOf("change" to 1.0)), StatPoint(buckets[0], buckets[1], mapOf("change" to 0.5)),
            StatPoint(buckets[1], buckets[2], mapOf("sum" to 7.0)))))
        assertEquals(1.5, m.at(m.gridFrom, buckets[0])) // equal bar starts add up
        assertEquals(1.5, m.fromGrid)
        assertTrue(m.consumption >= 0)
    }

    @Test fun flatAndFlowGridFormats() {
        val p = EnergyPrefs.parse(jsonOf("energy_sources" to listOf(jsonOf(
            "type" to "grid", "flow_from" to listOf(jsonOf("stat_energy_from" to "a"), jsonOf("stat_energy_from" to "b")),
            "flow_to" to listOf(jsonOf("stat_energy_to" to "c"))))))
        assertEquals(listOf("a", "b"), p.gridFrom)
        assertEquals(listOf("c"), p.gridTo)
        assertEquals(listOf("a", "b"), GridNeutrality.ids(jsonOf("energy_sources" to listOf(jsonOf("type" to "grid", "flow_from" to listOf(jsonOf("stat_energy_from" to "a"), jsonOf("stat_energy_from" to "b")))))).first)
        assertTrue(EnergyModel().also { it.apply(EnergyPrefs()) }.noPrefs)
    }

    @Test fun unitFromTheEntity() {
        val m = EnergyModel()
        val units = mapOf("sensor.gas" to "m³")
        assertEquals("m³", m.unit(listOf("sensor.gas"), "kWh") { units[it] })
        assertEquals("kWh", m.unit(listOf("sensor.none"), "kWh") { units[it] })
        assertEquals("kWh", m.unit(emptyList(), "kWh") { units[it] })
    }
}

class EnergyCardsTest {
    private fun model(): EnergyModel {
        val m = EnergyModel(EnergyPrefs(gridFrom = listOf("g"), gridTo = listOf("r"), solar = listOf("s"), batteryIn = listOf("bi"),
            devices = listOf(EnergyDevice("d1", "Oven"), EnergyDevice("d2", "Dryer"))))
        val h0 = pinnedNow
        val h1 = pinnedNow.plusSeconds(3600)
        m.buckets = listOf(h0, h1)
        m.changes = mapOf("g" to mapOf(h0 to 2.0), "r" to mapOf(h1 to 1.0), "s" to mapOf(h0 to 1.0, h1 to 4.0), "bi" to mapOf(h1 to 0.5),
            "d1" to mapOf(h0 to 1.0), "d2" to mapOf(h0 to 3.0))
        return m
    }

    @Test fun usageBarsStackSourcesAndReturnsBelowZero() {
        val r = EnergyBars.series(EnergyBars.Kind.USAGE, model())
        val byName = r.bars.groupBy { it.series }
        assertEquals(listOf(2.0), byName.getValue(tr("From grid")).map { it.value })
        // solar used at home = solar - to grid - to battery
        assertEquals(listOf(1.0, 2.5), byName.getValue(tr("Solar")).map { it.value })
        assertEquals(listOf(-1.0), byName.getValue(tr("To grid")).map { it.value })
        assertEquals(listOf(-0.5), byName.getValue(tr("To battery")).map { it.value })
        assertEquals(listOf(tr("From grid"), tr("Solar"), tr("To grid"), tr("To battery")), r.names) // no battery out: not in the legend
        assertEquals("kWh", r.unit)
        assertEquals("${tr("Total")}: ${kWhText(5.5)}", EnergyBars.summary(r))
    }

    @Test fun deviceBarsAndRows() {
        val m = model()
        assertEquals(listOf("Oven", "Dryer"), EnergyBars.series(EnergyBars.Kind.DEVICES_DETAIL, m).names)
        val rows = EnergyDevices.rows(m)
        assertEquals(listOf("Dryer", "Oven"), rows.map { it.name })
        assertEquals(1.0, EnergyDevices.fraction(rows, 0))
        assertEquals(1.0 / 3, EnergyDevices.fraction(rows, 1), 1e-9)
        assertEquals(listOf("From grid", "To grid", "Solar", "To battery").map { tr(it) }, EnergySources.rows(m).map { it.label })
    }

    @Test fun percentGauges() {
        val m = model() // from grid 2, to grid 1, solar 5, battery in 0.5 -> consumption 2 + 5 - 1 - 0.5 = 5.5
        assertEquals(5.5, m.consumption)
        assertEquals((5.0 - 1.0) / 5.0 * 100, EnergyPercent.percent(EnergyPercent.Kind.SOLAR_CONSUMED, m, null)!!, 1e-9)
        assertEquals((1 - 2.0 / 5.5) * 100, EnergyPercent.percent(EnergyPercent.Kind.SELF_SUFFICIENCY, m, null)!!, 1e-9)
        assertEquals((5.5 - 2.0 * 40 / 100) / 5.5 * 100, EnergyPercent.percent(EnergyPercent.Kind.CARBON, m, 40.0)!!, 1e-9)
        assertNull(EnergyPercent.percent(EnergyPercent.Kind.CARBON, m, null))
        assertNull(EnergyPercent.percent(EnergyPercent.Kind.SOLAR_CONSUMED, EnergyModel(), null))
        assertEquals("sensor.co2_fossil_fuel_percentage", EnergyPercent.fossilID(listOf("sensor.a", "sensor.co2_fossil_fuel_percentage")))
    }

    @Test fun gridNeutralityAndGauge() {
        val response = jsonOf("g1" to listOf(jsonOf("change" to 1.5), jsonOf("change" to 0.5)), "g2" to listOf(jsonOf("sum" to 3)))
        assertEquals(2.0, GridNeutrality.sum(listOf("g1", "g2", "none"), response))
        val net = GridNeutrality.net(3.0, 1.0)
        assertTrue(net.isImport)
        assertEquals(2.0 / 3.0, net.gauge, 1e-9)
        assertEquals(-1.0, GridNeutrality.net(0.0, 2.0).gauge, 1e-9)
        assertEquals(0.001, GridNeutrality.net(0.0, 0.0).range)
        assertEquals(270.0, SemiGauge.markerAngle(0.0, 260.0), 1e-9)
        assertTrue(SemiGauge.markerAngle(1.0, 260.0) < 360 && SemiGauge.markerAngle(-5.0, 260.0) > 180)
    }

    @Test fun distributionShowsOnlyWhatIsSetUp() {
        val l = EnergyDistribution.layout(model())
        assertEquals(listOf(tr("Grid"), tr("Home"), tr("Solar"), tr("Battery")), l.nodes.map { it.title })
        assertEquals(listOf(true, true, true, false), l.flows.map { it.active }) // no battery output yet
        assertEquals(EnergyDistribution.Pt(0.5, 0.14), EnergyDistribution.SUN)
        // straight between nodes on the same height, bowed otherwise
        assertEquals(EnergyDistribution.Pt(0.5, 0.5), EnergyDistribution.control(EnergyDistribution.GRID, EnergyDistribution.HOME))
        assertEquals(EnergyDistribution.Pt(0.85, 0.14), EnergyDistribution.control(EnergyDistribution.SUN, EnergyDistribution.HOME))
        assertEquals(kWhText(12.34, "L"), kWhText(12.34, "L"))
    }
}
