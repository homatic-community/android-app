package com.istvanmakary.homatic.core.store

import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.HAError
import com.istvanmakary.homatic.core.LogbookEntry
import com.istvanmakary.homatic.core.StatPoint
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.support.connectedStore
import com.istvanmakary.homatic.core.support.pinnedNow
import com.istvanmakary.homatic.core.support.state
import com.istvanmakary.homatic.core.support.waitUntil
import com.istvanmakary.homatic.core.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant

/** Port of `StoreTests.swift` `StoreConnectionTests`. */
class StoreConnectionTest {
    @Test fun connectLoadsStatesRegistryAndDashboards() = runBlocking {
        val mock = MockBackend(
            states = mapOf("light.l" to state("on", mapOf("friendly_name" to "Lámpa", "brightness" to 200)), "sensor.t" to state("21.456")),
            dashboards = mapOf("lovelace" to jsonOf("views" to emptyList<Any>()), "energia" to jsonOf("views" to emptyList<Any>()),
                "rejtett" to jsonOf("views" to emptyList<Any>()), "zz" to jsonOf("views" to emptyList<Any>())),
            sidebar = jsonOf("panelOrder" to listOf("zz", "energia", "lovelace"), "hiddenPanels" to listOf("rejtett")),
            registry = listOf(jsonOf("ei" to "sensor.t", "dp" to 1), jsonOf("ei" to "light.l", "hb" to true)),
        )
        val store = connectedStore(mock)
        assertEquals(1, store.epoch.value)
        assertEquals(listOf("light.l", "sensor.t"), store.entityIDs.value)
        val l = store.entity("light.l").value
        assertTrue(l.exists && l.state == "on" && l.name == "Lámpa")
        assertEquals(200.0, l.attributes["brightness"].double)
        assertEquals(1, store.entity("sensor.t").value.displayPrecision)
        assertTrue(store.isSecondary("light.l"))
        assertFalse(store.isSecondary("sensor.t"))
        // sidebar order; hidden last; the default dashboard (not in the list) is added as "_default"
        assertEquals(listOf("zz", "energia", "_default", "rejtett"), store.dashboards.value.map { it.id })
        assertFalse(store.dashboards.value.last().showInSidebar)
    }

    @Test fun missingDefaultDashboardIsAdded() = runBlocking {
        val store = connectedStore(MockBackend(dashboards = mapOf("a" to jsonOf("views" to emptyList<Any>()))))
        assertEquals("_default", store.dashboards.value.first().id)
        assertEquals(tr("Overview"), store.dashboards.value.first().title)
    }

    @Test fun entityModelsAreStableAndPlaceholdersDontExist() = runBlocking {
        val mock = MockBackend(states = mapOf("light.l" to state("off")))
        val store = connectedStore(mock)
        val before = store.entity("light.l")
        mock.replaceStates(mapOf("light.l" to state("on", mapOf("brightness" to 10)), "switch.new" to state("on")))
        assertTrue(waitUntil { store.entityIDs.value == listOf("light.l", "switch.new") })
        assertSame(before, store.entity("light.l")) // same object: views keep observing it
        assertEquals("on", before.value.state)
        assertNull(store.existingEntity("switch.nope"))
        assertEquals("unavailable", store.entity("switch.nope").value.state) // placeholder
        assertNull(store.existingEntity("switch.nope"))
    }

    @Test fun removedEntitiesBecomeUnavailable() = runBlocking {
        val mock = MockBackend(states = mapOf("light.a" to state("on"), "light.b" to state("on")))
        val store = connectedStore(mock)
        mock.replaceStates(mapOf("light.a" to state("on")))
        assertTrue(waitUntil { store.entityIDs.value == listOf("light.a") })
        assertEquals("unavailable", store.entity("light.b").value.state)
        assertNull(store.existingEntity("light.b"))
    }

    @Test fun attributeDiffsAddAndRemove() = runBlocking {
        val mock = MockBackend(states = mapOf("light.l" to state("on", mapOf("brightness" to 200, "color_mode" to "hs"))))
        val store = connectedStore(mock)
        store.callService("light", "turn_off", "light.l")
        assertTrue(waitUntil { store.entity("light.l").value.state == "off" })
        assertNull(store.entity("light.l").value.attributes["brightness"]) // "-" diff
        assertEquals("hs", store.entity("light.l").value.attributes["color_mode"].string)
        // back on at the last brightness (mock behaves like HA)
        store.toggle(store.entity("light.l").value)
        assertTrue(waitUntil { store.entity("light.l").value.state == "on" })
        assertEquals(200.0, store.entity("light.l").value.attributes["brightness"].double)
    }

    @Test fun personNameByUserID() = runBlocking {
        val store = connectedStore(MockBackend(states = mapOf(
            "person.anna" to state("home", mapOf("friendly_name" to "Anna", "user_id" to "u1")),
            "person.bela" to state("home", mapOf("user_id" to "u2")),
        )))
        assertEquals("Anna", store.personName("u1"))
        assertEquals("person.bela", store.personName("u2"))
        assertNull(store.personName("nobody"))
    }

    @Test fun currentUserIsTheOneBehindThePersonWithAPicture() = runBlocking {
        val store = connectedStore(MockBackend(states = mapOf(
            "person.anna" to state("home", mapOf("user_id" to "u1", "entity_picture" to "/api/image/serve/x/512x512")),
        )))
        assertEquals("u1", store.user.value.id)
        assertTrue(store.user.value.isAdmin && store.user.value.isOwner)
        assertTrue(store.userPicture()!!.startsWith("file://")) // server-relative pictures become the offline placeholder
        assertEquals("mock", connectedStore(MockBackend()).user.value.id)
    }

    @Test fun dashboardConfig() = runBlocking {
        val store = connectedStore(MockBackend(dashboards = mapOf("lovelace" to jsonOf("title" to "Otthon"), "x" to jsonOf("title" to "X"))))
        assertEquals("Otthon", store.dashboardConfig(null)["title"].string)
        assertEquals("X", store.dashboardConfig("x")["title"].string)
        // No stored config (`config_not_found`): the frontend's generated default dashboard.
        assertEquals("original-states", store.dashboardConfig("nope")["strategy"]["type"].string)
        Unit
    }

    @Test fun defaultDashboardIsGeneratedFromTheServer() = runBlocking {
        val store = connectedStore(MockBackend(
            states = mapOf("light.nappali" to state("on", mapOf("friendly_name" to "Nappali")), "light.kert" to state("off", mapOf("friendly_name" to "Kert"))),
            registry = listOf(jsonOf("ei" to "light.nappali", "ai" to "nappali")),
            areas = listOf(jsonOf("area_id" to "nappali", "name" to "Nappali")),
        ))
        val raw = store.dashboardConfig(null)
        val cards = com.istvanmakary.homatic.core.lovelace.DashboardStrategy.resolve(raw, store.entityIDs.value, { store.entity(it).value },
            store::isSecondary, store::defaultDashboardInput)["views"][0]["cards"].array.orEmpty()
        assertEquals(jsonOf("type" to "entities", "entities" to listOf("light.nappali"), "title" to "Nappali"), cards.first())
        // The mock's titles (`frontend/get_translations`) name the domain section; its energy prefs have a grid source.
        assertTrue(jsonOf("type" to "entities", "entities" to listOf("light.kert"), "title" to "Light") in cards)
        assertTrue(cards.any { it["type"].string == "energy-distribution" })
    }

    @Test fun hardRefreshResubscribesAndBumpsTheEpoch() = runBlocking {
        val mock = MockBackend(states = mapOf("light.l" to state("on")))
        val store = connectedStore(mock)
        store.hardRefresh()
        assertEquals(2, store.epoch.value)
        // the old subscription died with the old socket: a service call still reaches the (new) one
        store.callService("light", "turn_off", "light.l")
        assertTrue(waitUntil { store.entity("light.l").value.state == "off" })
    }

    @Test fun lovelaceUpdatedBumpsTheConfigVersion() = runBlocking {
        val mock = MockBackend()
        val store = connectedStore(mock)
        mock.fire("lovelace_updated", jsonOf("url_path" to "energia"))
        mock.fire("lovelace_updated", jsonOf("url_path" to null))
        assertEquals(mapOf("energia" to 1, "lovelace" to 1), store.configVersions.value)
    }
}

/** Port of `StoreActionTests`. */
class StoreActionTest {
    @Test fun toggleUsesTheDomainService() = runBlocking {
        val mock = MockBackend(states = mapOf("lock.z" to state("locked"), "cover.c" to state("closed"), "scene.s" to state("x"), "input_boolean.b" to state("off")))
        val store = connectedStore(mock)
        for (id in listOf("lock.z", "cover.c", "scene.s", "input_boolean.b")) store.toggle(store.entity(id).value)
        assertTrue(waitUntil { mock.calls.size == 4 })
        assertEquals(setOf("lock.unlock lock.z", "cover.toggle cover.c", "scene.turn_on scene.s", "input_boolean.toggle input_boolean.b"), mock.calls.toSet())
    }

    @Test fun serverErrorBecomesASnackbar() = runBlocking {
        val mock = MockBackend(states = mapOf("light.l" to state("off", mapOf("friendly_name" to "Nappali"))))
        mock.serviceBehavior = MockBackend.ServiceBehavior.ServerError("Nem sikerült")
        val store = connectedStore(mock)
        store.toggle(store.entity("light.l").value)
        assertTrue(waitUntil { store.toast.value != null })
        assertEquals("Nappali", store.toast.value?.title)
        assertEquals("Nem sikerült", store.toast.value?.message)
        assertEquals("off", store.entity("light.l").value.state)
        store.dismissToast()
        assertNull(store.toast.value)
    }

    @Test fun labelFallsBackToTheService() = runBlocking {
        val mock = MockBackend()
        mock.serviceBehavior = MockBackend.ServiceBehavior.ServerError("x")
        val store = connectedStore(mock)
        store.perform("script", "turn_on", data = mapOf("entity_id" to JsonPrimitive("script.missing")))
        assertTrue(waitUntil { store.toast.value != null })
        assertEquals("script.turn_on", store.toast.value?.title)
    }

    @Test fun slowCallShowsASpinnerUntilItEnds() = runBlocking {
        val mock = MockBackend(states = mapOf("light.l" to state("off")))
        mock.serviceBehavior = MockBackend.ServiceBehavior.Delay(1500)
        val store = connectedStore(mock)
        store.toggle(store.entity("light.l").value, source = "card-1")
        assertTrue(store.slow.value.isEmpty()) // not yet: under 300 ms
        assertTrue(waitUntil { "card-1" in store.slow.value })
        assertTrue(waitUntil { store.entity("light.l").value.state == "on" })
        assertTrue(waitUntil { store.slow.value.isEmpty() })
        assertNull(store.toast.value)
    }

    @Test fun fastCallNeverSpins() = runBlocking {
        val mock = MockBackend(states = mapOf("light.l" to state("off")))
        val store = connectedStore(mock)
        store.toggle(store.entity("light.l").value)
        assertTrue(waitUntil { store.entity("light.l").value.state == "on" })
        delay(400)
        assertTrue(store.slow.value.isEmpty())
    }

    @Test fun overlappingCallsKeepTheSpinnerUntilTheLastEnds() = runBlocking {
        val mock = MockBackend(states = mapOf("light.l" to state("off")))
        mock.serviceBehavior = MockBackend.ServiceBehavior.Delay(1000)
        val store = connectedStore(mock)
        store.toggle(store.entity("light.l").value, source = "s")
        delay(500)
        store.toggle(store.entity("light.l").value, source = "s")
        assertTrue(waitUntil { "s" in store.slow.value })
        assertTrue(waitUntil { mock.calls.size == 1 })
        assertTrue("s" in store.slow.value) // the second one is still running
        assertTrue(waitUntil { mock.calls.size == 2 && store.slow.value.isEmpty() })
    }

    @Test fun anActionFailureCallsTheHapticHook() = runBlocking {
        val mock = MockBackend()
        mock.serviceBehavior = MockBackend.ServiceBehavior.ServerError("x")
        val store = connectedStore(mock)
        var failed = 0
        store.onActionFailed = { failed++ }
        store.perform("light", "turn_on", "light.x")
        assertTrue(waitUntil { failed == 1 })
    }
}

/** Port of `StoreDataTests` plus the template / logbook model tests, at the store / connection level. */
class StoreDataTest {
    @Test fun historyParsesMinimalRows() = runBlocking {
        val t0 = pinnedNow.minusSeconds(3600).epochSecond.toDouble()
        val mock = MockBackend(
            states = mapOf("sensor.t" to state("20")),
            history = mapOf("sensor.t" to listOf(jsonOf("s" to "19", "lu" to t0), jsonOf("s" to "20", "lu" to t0 + 600))),
        )
        val store = connectedStore(mock)
        val h = store.history(listOf("sensor.t"), 2.0)
        assertEquals(listOf("19", "20"), h["sensor.t"]?.map { it.second })
        assertEquals(Instant.ofEpochSecond(t0.toLong()), h["sensor.t"]?.first()?.first)
    }

    @Test fun historyWithAttributesAndGeneratedHistory() = runBlocking {
        val mock = MockBackend(states = mapOf("climate.h" to state("heat", mapOf("current_temperature" to 21.0)), "sensor.t" to state("20")))
        val store = connectedStore(mock)
        val end = Clock.now()
        val rows = store.historyWithAttributes("climate.h", end.minusSeconds(86_400), end)
        assertTrue(rows.isNotEmpty() && rows.all { it.third["hvac_action"] != null })
        val plain = store.history(listOf("sensor.t", "sensor.unknown"), end.minusSeconds(3 * 3600), end)
        assertTrue(plain["sensor.t"]!!.size > 5)
        assertNull(plain["sensor.unknown"])
    }

    @Test fun statPointAndLogbookParsing() {
        val p = StatPoint.from(jsonOf("start" to 1_700_000_000_000, "end" to 1_700_003_600_000, "mean" to 2.5, "change" to 1, "junk" to "x"))!!
        assertEquals(Instant.ofEpochSecond(1_700_000_000), p.start)
        assertEquals(Instant.ofEpochSecond(1_700_003_600), p.end)
        assertTrue(p.mean == 2.5 && p.change == 1.0 && p.max == null && p["mean"] == 2.5)
        assertNull(StatPoint.from(jsonOf("mean" to 1)))
        assertEquals(Instant.ofEpochSecond(1), StatPoint.from(jsonOf("start" to 1000))?.end)

        val e = LogbookEntry.from(jsonOf("when" to 1_700_000_000, "entity_id" to "light.l", "state" to "on", "context_user_id" to "u1", "context_name" to "Reggel"))!!
        assertTrue(e.state == "on" && e.contextUserID == "u1" && e.contextName == "Reggel")
        assertEquals("A", LogbookEntry.from(jsonOf("when" to 1, "context_entity_id_name" to "A", "context_name" to "B"))?.contextName)
        assertNull(LogbookEntry.from(jsonOf("state" to "on")))
    }

    @Test fun statisticsAreGeneratedPerPeriod() = runBlocking {
        val mock = MockBackend(states = mapOf("sensor.t" to state("21", mapOf("unit_of_measurement" to "°C")),
            MockBackend.SOLAR to state("0", mapOf("unit_of_measurement" to "kWh", "state_class" to "total_increasing"))))
        val store = connectedStore(mock)
        val start = Instant.parse("2026-11-30T00:00:00Z")
        val s = store.statistics(listOf("sensor.t", MockBackend.SOLAR), start, Instant.parse("2026-12-01T00:00:00Z"), "hour", listOf("mean", "change", "sum"))
        assertTrue(s["sensor.t"]!!.size in 24..25)
        assertTrue(s["sensor.t"]!!.all { it.mean != null && it.min!! <= it.mean!! })
        val solar = s[MockBackend.SOLAR]!!
        assertTrue(solar.all { it.change != null } && solar.last()["sum"]!! >= solar.first()["sum"]!!)
        val days = store.statistics(listOf("sensor.t"), start, Instant.parse("2026-12-04T00:00:00Z"), "day", listOf("mean"))
        assertTrue(days["sensor.t"]!!.size in 3..5)
    }

    @Test fun templatesNeedNoSubscriptionForPlainText() = runBlocking {
        val store = connectedStore(MockBackend())
        val got = mutableListOf<String?>()
        store.connection.subscribe(jsonOf("type" to "render_template", "template" to "Szia")) { got += it["result"].string }
        assertEquals(listOf<String?>("Szia"), got)
    }

    @Test fun liveTemplateFollowsState() = runBlocking {
        val mock = MockBackend(states = mapOf("sensor.t" to state("21")))
        val store = connectedStore(mock)
        val got = mutableListOf<String?>()
        val id = store.connection.subscribe(jsonOf("type" to "render_template", "template" to "{{ states('sensor.t') }} fok")) { got += it["result"].string }
        assertEquals("21 fok", got.last())
        mock.replaceStates(mapOf("sensor.t" to state("22")))
        assertEquals("22 fok", got.last())
        store.connection.unsubscribe(id)
        mock.replaceStates(mapOf("sensor.t" to state("23")))
        assertEquals("22 fok", got.last()) // unsubscribed
    }

    @Test fun listedTemplateResult() = runBlocking {
        val mock = MockBackend(templates = mapOf("{{ x }}" to JsonPrimitive("kész"), "sensor.a|{{ entity }}" to JsonPrimitive("A")))
        val store = connectedStore(mock)
        val got = mutableListOf<String?>()
        store.connection.subscribe(jsonOf("type" to "render_template", "template" to "{{ x }}")) { got += it["result"].string }
        store.connection.subscribe(jsonOf("type" to "render_template", "template" to "{{ entity }}", "variables" to jsonOf("entity" to "sensor.a"))) { got += it["result"].string }
        assertEquals(listOf<String?>("kész", "A"), got)
    }

    @Test fun logbookLoadsNewestFirst() = runBlocking {
        val store = connectedStore(MockBackend(states = mapOf("light.l" to state("on"))))
        val entries = store.logbook("light.l", 48.0)
        assertTrue(entries.isNotEmpty())
        assertEquals(entries.map { it.`when` }.sortedDescending(), entries.map { it.`when` })
        assertTrue(entries.all { it.entityID == "light.l" })
    }
}
