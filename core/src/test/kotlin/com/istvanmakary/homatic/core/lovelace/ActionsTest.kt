package com.istvanmakary.homatic.core.lovelace

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.lovelace.Actions.Plan
import com.istvanmakary.homatic.core.support.entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ActionsKeyTest {
    @Test fun sourceKey() {
        assertEquals("light.x", Actions.sourceKey(jsonOf("type" to "button"), "light.x"))
        val svc = jsonOf("tap_action" to jsonOf("action" to "perform-action", "target" to jsonOf("entity_id" to listOf("script.a", "script.b"))))
        assertEquals("script.a", Actions.sourceKey(svc, null))
        val hold = jsonOf("hold_action" to jsonOf("action" to "call-service", "service_data" to jsonOf("entity_id" to "scene.s")))
        assertEquals("scene.s", Actions.sourceKey(hold, null))
        // no entity at all: a stable hash, independent of key order
        val a = jsonOf("type" to "button", "name" to "Go")
        val b = jsonOf("name" to "Go", "type" to "button")
        assertTrue(Actions.sourceKey(a, null).startsWith("card:"))
        assertEquals(Actions.sourceKey(a, null), Actions.sourceKey(b, null))
        assertNotEquals(Actions.sourceKey(a, null), Actions.sourceKey(jsonOf("type" to "button", "name" to "Stop"), null))
    }

    @Test fun stableHashIsFNV1aOfTheSortedJSON() {
        // FNV-1a 64 of `{"name":"Go","type":"button"}`
        var h = 0xcbf29ce484222325uL
        for (c in """{"name":"Go","type":"button"}""".toByteArray()) h = (h xor c.toUByte().toULong()) * 0x100000001b3uL
        assertEquals("card:" + h.toString(16), Actions.stableHash(jsonOf("type" to "button", "name" to "Go")))
    }

    @Test fun toggleable() {
        assertTrue(Actions.isToggleable("light"))
        assertTrue(Actions.isToggleable("lock"))
        assertFalse(Actions.isToggleable("sensor"))
        assertFalse(Actions.isToggleable("scene"))
    }

    @Test fun popupIndex() {
        val pop = { hash: String -> jsonOf("type" to "custom:bubble-card", "card_type" to "pop-up", "hash" to hash) }
        val popups = Actions.indexPopups(jsonOf("views" to listOf(jsonOf("cards" to listOf(
            jsonOf("type" to "vertical-stack", "cards" to listOf(pop("#konyha"))),
            jsonOf("type" to "custom:bubble-card", "card_type" to "button", "hash" to "#nope"),
            pop("#nappali").let { jsonOf("type" to "custom:bubble-card", "card_type" to "pop-up", "hash" to "#nappali", "cards" to emptyList<String>()) },
        )))))
        assertEquals(setOf("#konyha", "#nappali"), popups.keys)
    }
}

/** What a card action does (iOS `ActionsPerformTests`, which run it on a mock store): the plan the UI layer executes. */
class ActionsResolveTest {
    private val entities = mapOf("light.l" to entity("light.l", "off", mapOf("friendly_name" to "Lámpa")), "lock.z" to entity("lock.z", "locked"))

    private fun resolve(action: JSON?, default: String, entityID: String? = null, icon: String? = null) =
        Actions.resolve(action, default, entityID, icon) { entities[it] }

    @Test fun toggleDefault() {
        val r = resolve(null, "toggle", "light.l")
        assertEquals(Plan.Toggle("light.l"), r.plan)
        assertEquals("light.l", r.source)
        assertNull(r.confirmation)
    }

    @Test fun toggleOtherEntity() {
        assertEquals(Plan.Toggle("lock.z"), resolve(jsonOf("action" to "toggle", "entity" to "lock.z"), "more-info", "light.l").plan)
    }

    @Test fun moreInfoKeepsTheCardIconOnlyForItsOwnEntity() {
        assertEquals(Plan.MoreInfo("light.l", "mdi:lamp"), resolve(jsonOf("action" to "more-info"), "toggle", "light.l", "mdi:lamp").plan)
        assertEquals(Plan.MoreInfo("lock.z", null),
            resolve(jsonOf("action" to "more-info", "entity" to "lock.z"), "toggle", "light.l", "mdi:lamp").plan)
    }

    @Test fun navigate() {
        assertEquals(Plan.Popup("#konyha"), resolve(jsonOf("action" to "navigate", "navigation_path" to "#konyha"), "none").plan)
        assertEquals(Plan.Navigate("/lovelace/1"), resolve(jsonOf("action" to "navigate", "navigation_path" to "/lovelace/1"), "none").plan)
        assertEquals(Plan.None, resolve(jsonOf("action" to "navigate"), "none").plan)
    }

    @Test fun performActionMergesTargetIntoData() {
        val action = jsonOf("action" to "perform-action", "perform_action" to "light.turn_on",
            "data" to jsonOf("brightness_pct" to 50), "target" to jsonOf("entity_id" to "light.l"))
        val r = resolve(action, "none")
        assertEquals(Plan.CallService("light", "turn_on", jsonOf("brightness_pct" to 50, "entity_id" to "light.l"), "Lámpa"), r.plan)
        assertEquals("light.l", r.source)
    }

    @Test fun legacyCallService() {
        val r = resolve(jsonOf("action" to "call-service", "service" to "script.turn_on", "service_data" to jsonOf("entity_id" to "script.s")), "none")
        assertEquals(Plan.CallService("script", "turn_on", jsonOf("entity_id" to "script.s"), "script.turn_on"), r.plan)
        assertEquals("script.s", r.source)
    }

    @Test fun malformedServiceIsIgnored() {
        assertEquals(Plan.None, resolve(jsonOf("action" to "perform-action", "perform_action" to "nodot"), "none").plan)
        assertEquals(Plan.None, resolve(jsonOf("action" to "none"), "toggle", "light.l").plan)
    }

    @Test fun confirmationWaitsForTheUser() {
        val r = resolve(jsonOf("action" to "toggle", "confirmation" to jsonOf("text" to "Biztos?")), "none", "lock.z")
        assertEquals("Biztos?", r.confirmation)
        assertEquals(Plan.Toggle("lock.z"), r.plan)
    }

    @Test fun confirmationFalseOrMoreInfoRunsAtOnce() {
        assertNull(resolve(jsonOf("action" to "more-info", "confirmation" to true), "none", "light.l").confirmation)
        assertNull(resolve(jsonOf("action" to "toggle", "confirmation" to false), "none", "light.l").confirmation)
        // default text
        assertEquals("Are you sure?", resolve(jsonOf("action" to "toggle", "confirmation" to true), "none", "light.l").confirmation)
    }

    @Test fun urlAndDefaults() {
        assertEquals(Plan.OpenUrl("https://x.y"), resolve(jsonOf("action" to "url", "url_path" to "https://x.y"), "none").plan)
        assertEquals(Plan.None, resolve(null, "none").plan)
        assertEquals("none", resolve(null, "none").source)
    }
}
