package com.istvanmakary.homatic.core.exposure

import com.istvanmakary.homatic.core.HAJson
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.support.entity
import com.istvanmakary.homatic.core.support.pinnedNow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.time.Duration

/** Port of WidgetStatesTests.swift (widget items and the state cache file). */
class WidgetItemTest {
    @Test fun stateRoundTripsThroughEntity() {
        val e = entity("sensor.t", "21", mapOf("unit_of_measurement" to "°C", "friendly_name" to "T"), precision = 1)
            .copy(lastChanged = pinnedNow)
        val s = WidgetEntityState(e, pinnedNow)
        val back = HAJson.decodeFromString(WidgetEntityState.serializer(), HAJson.encodeToString(WidgetEntityState.serializer(), s))
        assertEquals(s, back)
        val m = back.entity
        assertTrue(m.state == "21" && m.exists && m.displayPrecision == 1 && m.lastUpdated == pinnedNow)
        assertEquals("21,0 °C", Format.stateText(m))
    }

    @Test fun itemTakesLiveNameAndIcon() {
        val catalog = EntityCatalog.Item("light.x", "Régi név", "mdi:lightbulb-off")
        val state = WidgetEntityState(entity("light.x", "on", mapOf("friendly_name" to "Új név")))
        val item = WidgetItem.of(catalog, state)
        assertEquals("Új név", item.name)
        assertEquals("mdi:lightbulb", item.icon)
        assertTrue(item.isOn && !item.isUnavailable && !item.isAction && !item.isGuarded)
    }

    @Test fun disabledItemHasNoState() {
        val catalog = EntityCatalog.Item("light.x", "N", "mdi:lightbulb-off")
        val item = WidgetItem.of(catalog, WidgetEntityState(entity("light.x", "on")), enabled = false)
        assertTrue(item.state == null && item.name == "N" && !item.isOn && item.isUnavailable)
        assertEquals("Not turned on", item.valueText)
        assertEquals("Not turned on", item.switchSecondary)
    }

    private fun item(id: String, s: String, a: Map<String, Any?> = emptyMap()) =
        WidgetItem(id, "", "", WidgetEntityState(entity(id, s, a)))

    @Test fun semantics() {
        assertTrue(item("climate.c", "heat", mapOf("hvac_action" to "idle")).isOn) // on = not off, whatever it is doing
        assertFalse(item("climate.c", "off").isOn)
        assertTrue(item("lock.l", "unlocked").isOn && item("lock.l", "unlocked").isGuarded)
        assertTrue(item("scene.s", "x").isAction)
        assertTrue(WidgetDomains.toggles.containsAll(WidgetDomains.guarded))
        assertTrue(WidgetDomains.actions.intersect(WidgetDomains.toggles).isEmpty())
    }

    @Test fun switchSecondaryAndFraction() {
        assertEquals("Tap to run", item("scene.s", "2026-11-30T20:00:00+00:00").switchSecondary)
        assertEquals("–", WidgetItem("light.x", "", "", null).switchSecondary)
        assertEquals(0.48, item("sensor.h", "48", mapOf("unit_of_measurement" to "%")).fraction)
        assertEquals(0.7, item("cover.c", "open", mapOf("current_position" to 70)).fraction)
        assertNull(item("sensor.t", "21", mapOf("unit_of_measurement" to "°C")).fraction)
    }
}

class WidgetStateCacheTest {
    private fun cache() = WidgetStateCache(File.createTempFile("widget-states", ".json").also { it.delete() })

    @Test fun onlyRequestedEntitiesAreStored() {
        val c = cache()
        c.request(listOf("light.a"), pinnedNow)
        c.store(listOf(WidgetEntityState(entity("light.a", "on")), WidgetEntityState(entity("light.b", "on"))))
        assertEquals(setOf("light.a"), c.tracked())
        assertEquals(setOf("light.a"), c.load().keys)
        c.optimistic("light.a", "off")
        c.optimistic("light.b", "off") // untracked: ignored
        assertEquals("off", c.load()["light.a"]?.state)
        assertNull(c.load()["light.b"])
        c.clear()
        assertTrue(c.load().isEmpty())
    }

    @Test fun entitiesNoWidgetWantsAnymoreAreDropped() {
        val c = cache()
        c.request(listOf("light.a", "light.old"), pinnedNow.minus(Duration.ofDays(4)))
        c.store(listOf(WidgetEntityState(entity("light.a", "on")), WidgetEntityState(entity("light.old", "on"))))
        c.request(listOf("light.a"), pinnedNow) // light.old wasn't asked for in 4 days
        assertEquals(setOf("light.a"), c.tracked())
        assertEquals(setOf("light.a"), c.load().keys)
    }

    @Test fun optimisticStates() {
        assertEquals("unlocking", WidgetStateCache.optimisticState("lock", true))
        assertEquals("closing", WidgetStateCache.optimisticState("cover", false))
        assertNull(WidgetStateCache.optimisticState("climate", true))
        assertEquals("off", WidgetStateCache.optimisticState("light", false))
    }
}

class WidgetLayoutTest {
    @Test fun sizeClasses() {
        assertEquals(WidgetSize.Small, WidgetSize.of(110f, 110f))
        assertEquals(WidgetSize.Small, WidgetSize.of(160f, 300f))
        assertEquals(WidgetSize.Medium, WidgetSize.of(250f, 110f))
        assertEquals(WidgetSize.Large, WidgetSize.of(250f, 250f))
    }

    @Test fun capacities() {
        assertEquals(listOf(1, 4, 8), WidgetSize.entries.map { WidgetCapacity.shown(WidgetKind.Switches, it) })
        assertEquals(listOf(2, 4, 8), WidgetSize.entries.map { WidgetCapacity.shown(WidgetKind.States, it) })
        assertEquals(1, WidgetCapacity.maxPicked(WidgetKind.State))
        assertEquals(8, WidgetCapacity.maxPicked(WidgetKind.Switches))
        assertTrue("sensor" !in WidgetCapacity.domains(WidgetKind.Switches)!!)
        assertNull(WidgetCapacity.domains(WidgetKind.State))
    }
}
