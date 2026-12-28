package com.istvanmakary.homatic.core.cards

import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.support.entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.Locale

class PowerLogicTest {
    private val prefs = PowerPrefs.parse(jsonOf(
        "energy_sources" to listOf(
            jsonOf("type" to "grid", "stat_energy_from" to "sensor.gi", "stat_rate" to "sensor.grid_w"),
            jsonOf("type" to "solar", "stat_energy_from" to "sensor.s", "stat_rate" to "sensor.solar_w"),
            jsonOf("type" to "battery", "power_config" to jsonOf("stat_rate_to_home" to "sensor.b_out", "stat_rate_from_solar" to "sensor.b_in")),
            jsonOf("type" to "gas", "stat_energy_from" to "sensor.gas"),
        ),
        "device_consumption" to listOf(
            jsonOf("stat_consumption" to "sensor.wm", "stat_rate" to "sensor.wm_w", "name" to "Mosógép"),
            jsonOf("stat_consumption" to "sensor.wm_motor", "stat_rate" to "sensor.wm_motor_w", "included_in_stat" to "sensor.wm"),
        ),
    ))

    @Test fun parsesRatesPerDirectionBatteryAndTopLevelDevices() {
        assertEquals(listOf("sensor.grid_w"), prefs.grid)
        assertEquals(listOf("sensor.solar_w"), prefs.solar)
        assertEquals(listOf("sensor.b_out"), prefs.batteryOut)
        assertEquals(listOf("sensor.b_in"), prefs.batteryIn)
        assertEquals(listOf("sensor.wm_w" to "Mosógép"), prefs.devices)
    }

    @Test fun wattsScaleAndText() {
        assertEquals(2340.0, PowerPrefs.watts(2.34, "kW"))
        assertNull(PowerPrefs.watts(null, "W"))
        assertEquals("820 W", PowerPrefs.text(820.0, Locale.ROOT))
        assertEquals("2.34 kW", PowerPrefs.text(2340.0, Locale.ROOT))
        assertEquals("12.5 kW", PowerPrefs.text(12_500.0, Locale.ROOT))
    }

    @Test fun solarFeedsHomeThenBatteryThenGrid() {
        val w = mapOf("sensor.grid_w" to -1500.0, "sensor.solar_w" to 3600.0, "sensor.b_out" to 0.0, "sensor.b_in" to 500.0)
        val f = PowerFlows.of(prefs) { w[it] }
        assertEquals(1500.0, f.toGrid); assertEquals(500.0, f.toBattery)
        assertEquals(1500.0, f.solarToGrid); assertEquals(500.0, f.solarToBattery); assertEquals(1600.0, f.solarToHome)
        assertEquals(1600.0, f.home)
    }

    @Test fun gridImportCoversHomeAndGraphAddsUntracked() {
        val w = mapOf("sensor.grid_w" to 1240.0, "sensor.solar_w" to 860.0, "sensor.wm_w" to 1850.0)
        val f = PowerFlows.of(prefs) { w[it] }
        assertEquals(2100.0, f.home)
        val g = PowerSankey.graph(prefs, f, "Otthon", 20, { w[it] }) { id, n -> n ?: id }
        assertEquals(listOf("solar", "grid"), g.layers[0].map { it.id })
        assertEquals(listOf("sensor.wm_w", "untracked"), g.layers[2].map { it.id })
        assertEquals(250.0, g.layers[2][1].value)
        val l = PowerSankey.layout(g, 300.0, 200.0, 16.0, 10.0, 6.0)
        // One scale for all layers: the home is as wide as its two sources together minus their gap.
        assertEquals(l.nodes.getValue("solar").w + l.nodes.getValue("grid").w, l.nodes.getValue("home").w, 1e-6)
    }

    @Test fun graphBucketsSplitSignsAndUsageIsTheSignedSum() {
        val rows = mapOf(
            "sensor.grid_w" to listOf(Triple(0L, 300L, -0.5)), "sensor.solar_w" to listOf(Triple(0L, 300L, 2000.0)),
        )
        val b = PowerSourcesGraph.buckets(prefs, rows) { if (it == "sensor.grid_w") "kW" else "W" }
        val row = b.single().second
        assertEquals(150L, b.single().first)
        assertEquals(-500.0, row[PowerSourcesGraph.Series.GRID_OUT])
        assertEquals(2000.0, row[PowerSourcesGraph.Series.SOLAR])
        assertEquals(1500.0, row[PowerSourcesGraph.Series.USAGE])
    }

    @Test fun alertStatesAndColours() {
        assertEquals(true, AlertLogic.isActive(entity("lock.x", "jammed")))
        assertEquals(false, AlertLogic.isActive(entity("cover.x", "closed")))
        assertEquals(true, AlertLogic.isActive(entity("alarm_control_panel.x", "triggered")))
        assertNull(AlertLogic.color("none", entity("binary_sensor.x", "on")))
    }
}
