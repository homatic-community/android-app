package com.istvanmakary.homatic.core.lovelace

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.support.entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

class DashboardStrategyTest {
    private val ents = listOf(
        entity("person.a", "home", mapOf("latitude" to 47.0, "longitude" to 19.0, "source" to "device_tracker.a")),
        entity("device_tracker.a", "home", mapOf("latitude" to 47.0, "longitude" to 19.0)),
        entity("zone.home", "0", mapOf("latitude" to 47.1, "longitude" to 19.1)),
        entity("sensor.x", "1", mapOf("latitude" to 1.0, "longitude" to 2.0)),
        entity("sensor.nogps", "1"),
    ).associateBy { it.id }
    private val ids = ents.keys.sorted()
    private fun resolve(c: JSON) = runBlocking { DashboardStrategy.resolve(c, ids, { ents.getValue(it) }, { it == "sensor.x" }) }

    @Test fun mapStrategyLeavesTrackedDevicesToThePerson() {
        val out = resolve(jsonOf("strategy" to jsonOf("type" to "map")))
        val view = out["views"].array!!.single()
        assertEquals("panel", view["type"].string)
        assertEquals(listOf("person.a", "zone.home"), view["cards"].array!!.single()["entities"].array!!.map { it.string })
    }

    @Test fun fullScreenMapIsAPanelViewsMapCard() {
        val map = jsonOf("type" to "map")
        assertSame(map, Grid.fullScreenMap(jsonOf("type" to "panel", "cards" to listOf(map))))
        assertEquals(null, Grid.fullScreenMap(jsonOf("type" to "masonry", "cards" to listOf(map))))
        assertEquals(null, Grid.fullScreenMap(jsonOf("type" to "panel", "cards" to listOf(jsonOf("type" to "tile")))))
        assertEquals(null, Grid.fullScreenMap(jsonOf("type" to "panel")))
        // A map that comes from the map strategy is one.
        assertEquals("map", Grid.fullScreenMap(resolve(jsonOf("strategy" to jsonOf("type" to "map")))["views"].array!!.single())?.get("type").string)
    }

    @Test fun configsWithoutStrategyOrWithViewsPass() {
        val plain = jsonOf("views" to emptyList<String>())
        assertSame(plain, resolve(plain))
        val both = jsonOf("strategy" to jsonOf("type" to "original-states"), "views" to emptyList<String>())
        assertSame(both, resolve(both))
    }

    @Test fun originalStatesIsGeneratedFromTheDefaultInput() {
        val input = jsonOf("states" to mapOf("light.a" to mapOf("s" to "on", "a" to mapOf("friendly_name" to "A"))), "titles" to mapOf("light" to "Light"))
        val out = runBlocking { DashboardStrategy.resolve(jsonOf("strategy" to jsonOf("type" to "original-states")), ids, { ents.getValue(it) }, { false }, defaultInput = { input }) }
        val card = out["views"].array!!.single()["cards"].array!!.single()
        assertEquals("Light", card["title"].string)
        assertEquals(listOf("light.a"), card["entities"].array!!.map { it.string })
    }

    /** The `areas` / `home` strategies come back generated from their input: an overview, then the areas as subviews. */
    @Test fun areaStrategiesAreGenerated() {
        val input = jsonOf(
            "states" to mapOf("light.a" to mapOf("s" to "on", "a" to mapOf("friendly_name" to "A", "supported_color_modes" to listOf("onoff")))),
            "entities" to listOf(mapOf("ei" to "light.a", "ai" to "nappali")),
            "areas" to listOf(mapOf("area_id" to "nappali", "name" to "Nappali")),
        )
        for (type in listOf("areas", "home")) {
            var asked: Pair<String?, Boolean>? = null
            val out = runBlocking {
                DashboardStrategy.resolve(jsonOf("strategy" to jsonOf("type" to type)), ids, { ents.getValue(it) }, { false },
                    areaInput = { strategy, predictions -> asked = strategy["type"].string to predictions; input })
            }
            assertEquals(type to (type == "home"), asked)
            val views = out["views"].array!!
            assertEquals(null, views.first()["subview"])
            val area = views.single { it["path"].string == "areas-nappali" }
            assertEquals(true, area["subview"].bool)
            val tiles = area["sections"].array!!.flatMap { it["cards"].array!! }.filter { it["type"].string == "tile" }
            assertTrue(tiles.any { it["entity"].string == "light.a" }, type)
        }
    }

    /** A dashboard load that fails on the connection waits for it instead of showing an error. */
    @Test fun connectionErrorsAreRetried() {
        assertTrue(DashboardStrategy.isConnectionError(com.istvanmakary.homatic.core.HAError.NotConnected()))
        assertTrue(DashboardStrategy.isConnectionError(com.istvanmakary.homatic.core.HAError.Timeout()))
        assertTrue(DashboardStrategy.isConnectionError(java.net.SocketException("Connection reset")))
        assertFalse(DashboardStrategy.isConnectionError(com.istvanmakary.homatic.core.HAError.ConfigNotFound()))
        assertFalse(DashboardStrategy.isConnectionError(DashboardStrategy.Unsupported("x")))
    }

    @Test fun personInitialsAndPlainAspectRatio() {
        assertEquals("KI", com.istvanmakary.homatic.core.cards.PictureCardsLogic.initials("Kovács István"))
        assertEquals("L", com.istvanmakary.homatic.core.cards.PictureCardsLogic.initials("lilla"))
        assertEquals("AM", com.istvanmakary.homatic.core.cards.PictureCardsLogic.initials("Anna Mária Béla"))
        // The generated people grid's `aspect_ratio: "1"` is square.
        assertEquals(1.0, com.istvanmakary.homatic.core.cards.TileLogic.aspectRatio("1"))
        assertEquals(1.0, com.istvanmakary.homatic.core.cards.PictureCardsLogic.ratio(jsonOf("aspect_ratio" to "1")))
    }

    @Test fun otherStrategiesThrow() {
        val e = assertThrows(DashboardStrategy.Unsupported::class.java) { resolve(jsonOf("strategy" to jsonOf("type" to "iframe"))) }
        assertEquals("iframe", e.type)
        assertEquals("This dashboard is generated by the “iframe” strategy, which the app doesn't support yet.", e.message)
    }
}
