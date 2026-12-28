package com.istvanmakary.homatic.core.cards

import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.support.entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CardFallbackTest {
    private val known = setOf("climate.nappali", "light.nappali", "media_player.nappali", "switch.kavefozo", "sensor.nappali_homerseklet")

    @Test fun mainEntityFirstThenNestedInOrderWithNames() {
        val config = jsonOf("type" to "custom:room-card", "sensor" to "sensor.nappali_homerseklet", "entity" to "climate.nappali",
            "entities" to listOf(jsonOf("entity" to "light.nappali", "name" to "Mennyezeti"), "media_player.nappali"))
        val found = CardFallback.entities(config) { it in known }
        assertEquals(listOf("climate.nappali", "light.nappali", "media_player.nappali", "sensor.nappali_homerseklet"), found.map { it.first })
        assertEquals("Mennyezeti", found[1].second)
    }

    @Test fun skipsActionTargetsServicesAndUnknownIds() {
        val config = jsonOf("type" to "custom:x", "entities" to listOf(
            jsonOf("entity" to "light.nappali", "tap_action" to jsonOf("action" to "perform-action", "perform_action" to "switch.turn_on",
                "target" to jsonOf("entity_id" to "switch.kavefozo"))),
            "sensor.nincs_ilyen", "mdi:home", "light.turn_on",
        ))
        assertEquals(listOf("light.nappali"), CardFallback.entities(config) { it in known }.map { it.first })
    }

    @Test fun nativeCardByDomain() {
        fun type(id: String, state: String, attrs: Map<String, Any?> = emptyMap(), config: Map<String, Any?> = emptyMap()) =
            CardFallback.nativeCard(id, null, jsonOf(*config.entries.map { it.key to it.value }.toTypedArray()), entity(id, state, attrs))["type"].string
        assertEquals("thermostat", type("climate.x", "heat"))
        assertEquals("weather-forecast", type("weather.x", "sunny"))
        assertEquals("gauge", type("sensor.x", "48", mapOf("unit_of_measurement" to "%")))
        assertEquals("sensor", type("sensor.x", "1250", mapOf("unit_of_measurement" to "W")))
        assertEquals("gauge", type("sensor.x", "1250", mapOf("unit_of_measurement" to "W"), mapOf("max" to 3000)))
        assertEquals("tile", type("sensor.x", "on"))
        assertEquals("tile", type("vacuum.x", "docked"))
    }

    @Test fun planPicksCardEntitiesOrNone() {
        val e = { id: String -> if (id in known) entity(id, "on") else null }
        assertTrue(CardFallback.plan(jsonOf("type" to "custom:x", "entity" to "light.nappali", "other" to "climate.nappali"), e) is CardFallback.Plan.Card)
        assertTrue(CardFallback.plan(jsonOf("type" to "custom:x", "a" to "light.nappali", "b" to "climate.nappali"), e) is CardFallback.Plan.Entities)
        assertEquals(CardFallback.Plan.None, CardFallback.plan(jsonOf("type" to "custom:navbar-card", "routes" to listOf(jsonOf("url" to "/x"))), e))
    }

    @Test fun title() {
        assertEquals("Simple Thermostat", CardFallback.title("custom:simple-thermostat"))
        assertEquals("Navbar", CardFallback.title("custom:navbar-card"))
    }
}
