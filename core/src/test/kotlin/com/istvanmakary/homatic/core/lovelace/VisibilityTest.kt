package com.istvanmakary.homatic.core.lovelace

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.support.entity
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VisibilityTest {
    private val entities = mapOf(
        "light.l" to entity("light.l", "on"),
        "sensor.t" to entity("sensor.t", "21.5"),
        "person.p" to entity("person.p", "home"),
    )

    private fun check(c: JSON, width: Double = 400.0) = Visibility.check(c, width) { entities[it] }

    @Test fun stateConditions() {
        assertTrue(check(jsonOf("condition" to "state", "entity" to "light.l", "state" to "on")))
        assertFalse(check(jsonOf("condition" to "state", "entity" to "light.l", "state" to "off")))
        assertTrue(check(jsonOf("condition" to "state", "entity" to "light.l", "state" to listOf("off", "on"))))
        assertTrue(check(jsonOf("condition" to "state", "entity" to "light.l", "state_not" to "off")))
        assertFalse(check(jsonOf("condition" to "state", "entity" to "light.l", "state_not" to listOf("on", "unavailable"))))
        assertTrue(check(jsonOf("entity" to "person.p", "state" to "home"))) // legacy: no `condition`
        assertTrue(check(jsonOf("condition" to "state", "entity" to "light.l"))) // nothing to compare
        assertTrue(check(jsonOf("condition" to "state"))) // no entity
        assertFalse(check(jsonOf("condition" to "state", "entity" to "light.missing", "state" to "on")))
    }

    @Test fun numericConditions() {
        assertTrue(check(jsonOf("condition" to "numeric_state", "entity" to "sensor.t", "above" to 20)))
        assertFalse(check(jsonOf("condition" to "numeric_state", "entity" to "sensor.t", "above" to 21.5))) // strict
        assertTrue(check(jsonOf("condition" to "numeric_state", "entity" to "sensor.t", "above" to 20, "below" to 22)))
        assertFalse(check(jsonOf("condition" to "numeric_state", "entity" to "sensor.t", "below" to "21")))
        assertFalse(check(jsonOf("condition" to "numeric_state", "entity" to "light.l", "above" to 0))) // not a number
    }

    @Test fun compositeConditions() {
        val on = jsonOf("condition" to "state", "entity" to "light.l", "state" to "on")
        val off = jsonOf("condition" to "state", "entity" to "light.l", "state" to "off")
        assertTrue(check(jsonOf("condition" to "and", "conditions" to listOf(on, on))))
        assertFalse(check(jsonOf("condition" to "and", "conditions" to listOf(on, off))))
        assertTrue(check(jsonOf("condition" to "or", "conditions" to listOf(off, on))))
        assertFalse(check(jsonOf("condition" to "or", "conditions" to listOf(off))))
        assertTrue(check(jsonOf("condition" to "not", "conditions" to listOf(on, off))))
        assertFalse(check(jsonOf("condition" to "not", "conditions" to listOf(on))))
        assertTrue(check(jsonOf("condition" to "user", "users" to listOf("x")))) // unsupported: shown
    }

    @Test fun screenConditions() {
        assertTrue(Visibility.mediaQuery("(min-width: 768px)", 800.0))
        assertFalse(Visibility.mediaQuery("(min-width: 768px)", 400.0))
        assertTrue(Visibility.mediaQuery("(min-width: 0px) and (max-width: 767px)", 400.0))
        assertFalse(Visibility.mediaQuery("(min-width: 0px) and (max-width: 767px)", 1024.0))
        assertTrue(Visibility.mediaQuery("", 1.0))
        assertTrue(check(jsonOf("condition" to "screen", "media_query" to "(max-width: 500px)"), 390.0))
    }

    @Test fun cardShown() {
        val hidden = jsonOf("condition" to "state", "entity" to "light.l", "state" to "off")
        val lookup = { id: String -> entities[id] }
        assertTrue(Visibility.isVisible(null, 400.0, lookup))
        assertFalse(Visibility.isShown(jsonOf("type" to "tile", "visibility" to listOf(hidden)), 400.0, lookup))
        assertTrue(Visibility.isShown(jsonOf("type" to "tile"), 400.0, lookup))
        assertFalse(Visibility.isShown(jsonOf("type" to "conditional", "conditions" to listOf(hidden)), 400.0, lookup))
        // only conditional cards use `conditions`
        assertTrue(Visibility.isShown(jsonOf("type" to "tile", "conditions" to listOf(hidden)), 400.0, lookup))
    }
}
