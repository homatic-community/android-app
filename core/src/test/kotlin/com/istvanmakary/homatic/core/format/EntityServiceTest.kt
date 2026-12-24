package com.istvanmakary.homatic.core.format

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.EntityModel
import com.istvanmakary.homatic.core.EntityService
import com.istvanmakary.homatic.core.EntityService.Call
import com.istvanmakary.homatic.core.support.entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class EntityModelTest {
    @Test fun derivedProperties() {
        val e = entity("sensor.temp", "21.5", mapOf("friendly_name" to "Nappali", "unit_of_measurement" to "°C",
            "device_class" to "temperature", "icon" to "mdi:thermometer"))
        assertEquals("sensor", e.domain)
        assertEquals("Nappali", e.name)
        assertEquals("°C", e.unit)
        assertEquals("temperature", e.deviceClass)
        assertEquals("mdi:thermometer", e.icon)
        assertEquals(21.5, e.numericState)
        assertFalse(e.isUnavailable)
        assertTrue(entity("light.x", "unknown").isUnavailable)
        assertTrue(EntityModel("light.x").value.isUnavailable) // default state
        assertEquals("light.x", EntityModel("light.x").value.name)
    }

    @Test fun snapshotKeepsOnlyFormattingAttributes() {
        val e = entity("sensor.p", "5", mapOf("device_class" to "power", "unit_of_measurement" to "W", "state_class" to "measurement",
            "friendly_name" to "P", "icon" to "mdi:flash"), precision = 1)
        val s: Entity = e.snapshot("7")
        assertEquals("7", s.state)
        assertEquals(e.id, s.id)
        assertEquals(1, s.displayPrecision)
        assertEquals(setOf("device_class", "unit_of_measurement", "state_class"), s.attributes.keys)
        assertEquals("5", e.state) // original untouched
    }
}

class EntityServiceTest {
    @ParameterizedTest
    @CsvSource(
        "lock,locked,lock,unlock", "lock,unlocked,lock,lock",
        "cover,open,cover,toggle", "button,unknown,button,press",
        "input_button,unknown,input_button,press", "scene,x,scene,turn_on",
        "script,off,script,turn_on", "light,on,light,toggle", "media_player,on,media_player,toggle",
        "sensor,1,homeassistant,toggle",
    )
    fun toggle(domain: String, state: String, expDomain: String, expService: String) {
        assertEquals(Call(expDomain, expService), EntityService.toggle(domain, state))
    }

    @Test fun turnOnOff() {
        assertEquals(Call("lock", "unlock"), EntityService.turnOn("lock"))
        assertEquals(Call("cover", "open_cover"), EntityService.turnOn("cover"))
        assertEquals(Call("climate", "turn_on"), EntityService.turnOn("climate"))
        assertEquals(Call("button", "press"), EntityService.turnOn("button"))
        assertNull(EntityService.turnOn("sensor"))
        assertEquals(Call("lock", "lock"), EntityService.turnOff("lock"))
        assertEquals(Call("cover", "close_cover"), EntityService.turnOff("cover"))
        assertEquals(Call("light", "turn_off"), EntityService.turnOff("light"))
        assertNull(EntityService.turnOff("scene"))
        assertNull(EntityService.turnOff("button"))
    }

    @Test fun sensitiveCalls() {
        assertTrue(EntityService.isSensitive(Call("lock", "unlock"), "locked"))
        assertTrue(EntityService.isSensitive(Call("lock", "open"), null))
        assertFalse(EntityService.isSensitive(Call("lock", "lock"), "unlocked"))
        assertTrue(EntityService.isSensitive(Call("cover", "open_cover"), "closed"))
        assertFalse(EntityService.isSensitive(Call("cover", "close_cover"), "open"))
        // a toggle opens unless the cover is already open / opening
        assertTrue(EntityService.isSensitive(Call("cover", "toggle"), "closed"))
        assertFalse(EntityService.isSensitive(Call("cover", "toggle"), "open"))
        assertFalse(EntityService.isSensitive(Call("cover", "toggle"), "opening"))
        assertFalse(EntityService.isSensitive(Call("light", "toggle"), "off"))
    }
}

class EntityActivityTest : HuTest() {
    private val now = pinned()
    private fun pinned() = com.istvanmakary.homatic.core.support.pinnedNow

    @Test fun lightWithBrightness() = hu {
        val s = EntityActivityState.of(entity("light.l", "on", mapOf("brightness" to 128)), now)
        assertEquals("50%", s.stateText)
        assertTrue(s.active)
        assertEquals("mdi:lightbulb", s.symbol)
        assertEquals(128 / 255.0, s.progress!!, 1e-9)
        assertNull(s.endDate)
        assertNull(s.detail)
    }

    @Test fun detailAndProgress() = hu {
        val s = EntityActivityState.of(entity("media_player.m", "playing", mapOf("media_title" to "Song", "current_position" to 150)), now)
        assertEquals("Song", s.detail)
        assertEquals(1.0, s.progress) // clamped
        assertEquals("Lejátszás · Song", s.stateText)
        // a detail equal to the state is no detail
        assertNull(EntityActivityState.of(entity("sensor.s", "washing", mapOf("status" to "washing")), now).detail)
        assertEquals(0.4, EntityActivityState.of(entity("sensor.b", "40", mapOf("unit_of_measurement" to "%")), now).progress!!, 1e-9)
    }

    @Test fun endDate() = hu {
        assertEquals(now.plusSeconds(1800), EntityActivityState.of(entity("sensor.w", "run", mapOf("remaining_time" to 30)), now).endDate)
        assertEquals(now.plusSeconds(5025), EntityActivityState.of(entity("sensor.w", "run", mapOf("remaining" to "1:23:45")), now).endDate)
        assertEquals(now.plusSeconds(23 * 3600 + 45 * 60), EntityActivityState.of(entity("sensor.w", "run", mapOf("remaining" to "23:45")), now).endDate)
        assertNull(EntityActivityState.of(entity("sensor.w", "run", mapOf("remaining_time" to 0)), now).endDate)
        assertNull(EntityActivityState.of(entity("sensor.w", "run", mapOf("remaining" to "abc")), now).endDate)
        assertEquals(now.plusSeconds(300), EntityActivityState.of(entity("sensor.w", "run", mapOf("remaining" to "5")), now).endDate) // a bare number is minutes
        assertEquals(java.time.Instant.parse("2026-12-01T10:00:00Z"),
            EntityActivityState.of(entity("sensor.w", "run", mapOf("finishes_at" to "2026-12-01T10:00:00Z")), now).endDate)
        val ts = mapOf("device_class" to "timestamp")
        assertEquals(java.time.Instant.parse("2026-12-01T12:00:00Z"), EntityActivityState.of(entity("sensor.t", "2026-12-01T12:00:00Z", ts), now).endDate)
        assertNull(EntityActivityState.of(entity("sensor.t", "2026-12-01T08:00:00Z", ts), now).endDate) // in the past
    }
}
