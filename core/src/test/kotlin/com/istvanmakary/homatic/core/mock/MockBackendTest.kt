package com.istvanmakary.homatic.core.mock

import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.HAError
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.support.Fixtures
import com.istvanmakary.homatic.core.support.connectedStore
import com.istvanmakary.homatic.core.support.pinnedNow
import com.istvanmakary.homatic.core.support.state
import com.istvanmakary.homatic.core.support.waitUntil
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.File
import java.time.ZoneId
import kotlin.math.abs

/**
 * The demo data generators must match @homatic/testing's mock (homatic-sdk `test/fixtures/mock-parity.json`), so web
 * stories and the app show the same numbers. The SDK works in UTC; so does this test. (Port of `MockParityTests.swift`.)
 */
class MockParityTest {
    private val fixture: JSON? = File(Fixtures.dir.parentFile.parentFile, "homatic-sdk/test/fixtures/mock-parity.json")
        .takeIf { it.exists() }?.let { parseJson(it.readText()) }
    private val utc = ZoneId.of("UTC")

    @Test fun generatorsMatchTheSDK() {
        assumeTrue(fixture != null, "homatic-sdk checkout next to ios-app")
        val f = fixture!!
        for (s in f["seed"].array.orEmpty()) assertEquals(s["value"].double, MockBackend.seed(s["id"].string!!), "seed ${s["id"].string}")
        for (s in f["wave"].array.orEmpty()) {
            assertEquals(s["value"].double!!, MockBackend.wave(s["id"].string!!, s["base"].double!!, s["t"].double!!), "wave $s")
        }
        for (s in f["energyRate"].array.orEmpty()) {
            val v = MockBackend.energyRate(s["id"].string!!, s["t"].double!!, utc)
            assertTrue(abs((v ?: Double.NaN) - s["value"].double!!) < 1e-9, "energyRate $s")
        }
        // Hourly solar statistics: each bucket's change is the rounded hourly rate.
        val st = f["solarStatistics"]
        val start = st["start"].double!!
        val changes = (0 until 24).map { h -> Math.round((MockBackend.energyRate(st["id"].string!!, start + h * 3600.0, utc) ?: 0.0) * 100) / 100.0 }
        assertEquals(st["change"].array.orEmpty().mapNotNull { it.double }, changes)
    }
}

/** What the mock answers, command by command (the part of `MockBackend.swift` the iOS tests exercise only indirectly). */
class MockBackendTest {
    private fun cmd(mock: MockBackend, vararg p: Pair<String, Any?>) = runBlocking { mock.command(jsonOf(*p)) }

    @Test fun seedAndWaveAreDeterministic() {
        assertEquals(MockBackend.seed("sensor.a"), MockBackend.seed("sensor.a"))
        assertTrue(MockBackend.seed("sensor.a") in 0.0..1.0)
        assertEquals(MockBackend.wave("sensor.a", 20.0, 1000.0), MockBackend.wave("sensor.a", 20.0, 1000.0))
    }

    @Test fun missingTimestampsDefaultToAnHourAgo() {
        val s = MockBackend(states = mapOf("sensor.t" to state("1"))).states["sensor.t"]!!
        assertEquals(pinnedNow.epochSecond - 3600.0, s["lc"].double)
        assertEquals(s["lc"].double, s["lu"].double)
    }

    @Test fun registriesAndConfig() {
        val mock = MockBackend(dashboards = mapOf("lovelace" to jsonOf("title" to "Otthon"), "energia" to jsonOf("title" to "E")),
            registry = listOf(jsonOf("ei" to "sensor.t")), areas = listOf(jsonOf("area_id" to "a", "name" to "A")))
        assertEquals("Otthon", cmd(mock, "type" to "lovelace/config")["title"].string)
        assertEquals("E", cmd(mock, "type" to "lovelace/config", "url_path" to "energia")["title"].string)
        assertThrows<HAError.ConfigNotFound> { cmd(mock, "type" to "lovelace/config", "url_path" to "nope") }
        // the default dashboard is not in the list; the others are humanized by path
        assertEquals(listOf("energia"), cmd(mock, "type" to "lovelace/dashboards/list").array!!.map { it["url_path"].string })
        assertEquals("Energia", cmd(mock, "type" to "lovelace/dashboards/list").array!![0]["title"].string)
        assertEquals(1, cmd(mock, "type" to "config/entity_registry/list_for_display")["entities"].array!!.size)
        assertEquals(1, cmd(mock, "type" to "config/area_registry/list").array!!.size)
        assertEquals(0, cmd(mock, "type" to "config/device_registry/list").array!!.size)
        assertTrue(cmd(mock, "type" to "unknown/thing") is JsonNull)
        assertThrows<HAError.Server> { cmd(mock, "type" to "supervisor/api") }
    }

    @Test fun serviceCallsMutateStateAndEmitDiffs() = runBlocking {
        val mock = MockBackend(states = mapOf(
            "cover.c" to state("closed", mapOf("current_position" to 0)), "climate.k" to state("off"),
            "alarm_control_panel.a" to state("disarmed"), "input_select.s" to state("a"), "media_player.m" to state("paused"),
        ))
        val events = mutableListOf<JSON>()
        mock.subscribe(jsonOf("type" to "subscribe_entities")) { events += it }
        assertEquals(5, events[0]["a"].obj!!.size)
        suspend fun call(domain: String, service: String, id: String, data: Map<String, Any?> = emptyMap()) =
            mock.command(jsonOf("type" to "call_service", "domain" to domain, "service" to service, "service_data" to data, "target" to jsonOf("entity_id" to id)))
        call("cover", "set_cover_position", "cover.c", mapOf("position" to 40))
        call("climate", "set_hvac_mode", "climate.k", mapOf("hvac_mode" to "cool"))
        call("alarm_control_panel", "alarm_arm_home", "alarm_control_panel.a")
        call("input_select", "select_option", "input_select.s", mapOf("option" to "b"))
        call("media_player", "media_play_pause", "media_player.m")
        val st = mock.states
        assertEquals("open", st["cover.c"]["s"].string)
        assertEquals(40.0, st["cover.c"]["a"]["current_position"].double)
        assertEquals("cool", st["climate.k"]["s"].string)
        assertEquals("armed_home", st["alarm_control_panel.a"]["s"].string)
        assertEquals("b", st["input_select.s"]["s"].string)
        assertEquals("playing", st["media_player.m"]["s"].string)
        // each change went out as a "c" diff with lu (+ lc when the state changed)
        val diff = events[1]["c"]["cover.c"]["+"]
        assertEquals("open", diff["s"].string)
        assertEquals(pinnedNow.epochSecond.toDouble(), diff["lc"].double)
        assertEquals(40.0, diff["a"]["current_position"].double)
        assertEquals(
            listOf("cover.set_cover_position cover.c position=40", "climate.set_hvac_mode climate.k hvac_mode=cool", "alarm_control_panel.alarm_arm_home alarm_control_panel.a",
                "input_select.select_option input_select.s option=b", "media_player.media_play_pause media_player.m"),
            mock.calls,
        )
    }

    @Test fun anUnchangedCallEmitsNothing() = runBlocking {
        val mock = MockBackend(states = mapOf("light.l" to state("on", mapOf("brightness" to 100))))
        var n = 0
        mock.subscribe(jsonOf("type" to "subscribe_entities")) { n++ }
        mock.command(jsonOf("type" to "call_service", "domain" to "light", "service" to "turn_on", "target" to jsonOf("entity_id" to "light.l"), "service_data" to jsonOf("brightness" to 100.0)))
        assertEquals(1, n) // only the initial full state: 100 == 100.0
    }

    @Test fun serviceBehaviours() = runBlocking {
        val mock = MockBackend(states = mapOf("light.l" to state("off")))
        mock.serviceBehavior = MockBackend.ServiceBehavior.ServerError("nope")
        val msg = jsonOf("type" to "call_service", "domain" to "light", "service" to "turn_on", "target" to jsonOf("entity_id" to "light.l"), "service_data" to emptyMap<String, Any>())
        val e = assertThrows<HAError.Server> { runBlocking { mock.command(msg) } }
        assertEquals("nope", e.message)
        assertEquals(listOf("light.turn_on light.l (error)"), mock.calls)
        assertEquals("off", mock.states["light.l"]["s"].string)
        mock.serviceBehavior = MockBackend.ServiceBehavior.Instant
        mock.command(msg)
        assertEquals("on", mock.states["light.l"]["s"].string)
    }

    @Test fun lightComesBackOnAtItsLastBrightness() = runBlocking {
        val mock = MockBackend(states = mapOf("light.l" to state("on", mapOf("brightness" to 120))))
        suspend fun call(service: String, data: Map<String, Any?> = emptyMap()) =
            mock.command(jsonOf("type" to "call_service", "domain" to "light", "service" to service, "service_data" to data, "target" to jsonOf("entity_id" to "light.l")))
        call("turn_off")
        assertNull(mock.states["light.l"]["a"]["brightness"])
        call("turn_on")
        assertEquals(120.0, mock.states["light.l"]["a"]["brightness"].double)
        call("turn_on", mapOf("brightness_pct" to 40))
        assertEquals(102.0, mock.states["light.l"]["a"]["brightness"].double) // pct * 2.55, rounded
    }

    @Test fun todoAndCalendarAnswers() = runBlocking {
        val mock = MockBackend(states = mapOf("todo.t" to state("0"), "calendar.c" to state("off")))
        suspend fun call(domain: String, service: String, id: String, data: Map<String, Any?> = emptyMap(), response: Boolean = false) =
            mock.command(jsonOf("type" to "call_service", "domain" to domain, "service" to service, "service_data" to data,
                "target" to jsonOf("entity_id" to id), "return_response" to response))
        assertEquals(4, call("todo", "get_items", "todo.t", response = true)["response"]["todo.t"]["items"].array!!.size)
        call("todo", "add_item", "todo.t", mapOf("item" to "Sör"))
        assertEquals("4", mock.states["todo.t"]["s"].string) // open items
        call("todo", "update_item", "todo.t", mapOf("item" to "1", "status" to "completed"))
        assertEquals("3", mock.states["todo.t"]["s"].string)
        val events = call("calendar", "get_events", "calendar.c")["response"]["calendar.c"]["events"].array!!
        assertEquals(listOf("Edzés", "Szemétszállítás", "Anna születésnapja", "Fogorvos"), events.map { it["summary"].string })
    }

    @Test fun mediaPlayerGrouping() = runBlocking {
        val mock = MockBackend(states = mapOf("media_player.a" to state("playing"), "media_player.b" to state("playing"), "media_player.c" to state("playing")))
        suspend fun call(service: String, id: String, data: Map<String, Any?> = emptyMap()) =
            mock.command(jsonOf("type" to "call_service", "domain" to "media_player", "service" to service, "service_data" to data, "target" to jsonOf("entity_id" to id)))
        call("join", "media_player.a", mapOf("group_members" to listOf("media_player.b", "media_player.c")))
        fun members(id: String) = mock.states[id]["a"]["group_members"].array.orEmpty().map { it.string }
        assertEquals(listOf("media_player.a", "media_player.b", "media_player.c"), members("media_player.b"))
        call("unjoin", "media_player.b")
        assertEquals(emptyList<String?>(), members("media_player.b"))
        assertEquals(listOf("media_player.a", "media_player.c"), members("media_player.a"))
    }

    @Test fun eventsReachTheirSubscribersOnly() {
        val mock = MockBackend()
        val a = mutableListOf<JSON>(); val all = mutableListOf<JSON>()
        val ida = mock.subscribe(jsonOf("type" to "subscribe_events", "event_type" to "x")) { a += it }
        mock.subscribe(jsonOf("type" to "subscribe_events")) { all += it }
        mock.fire("x", jsonOf("k" to 1)); mock.fire("y", jsonOf("k" to 2))
        assertEquals(1, a.size); assertEquals(2, all.size)
        assertEquals("x", a[0]["event_type"].string)
        assertEquals(1, mock.eventSubscriptionCount("x"))
        mock.unsubscribe(ida)
        assertEquals(0, mock.eventSubscriptionCount("x"))
        mock.dropSubscriptions()
        mock.fire("y", jsonOf("k" to 3))
        assertEquals(2, all.size)
    }

    @Test fun templatesEvaluateTheBasics() {
        val mock = MockBackend(states = mapOf("sensor.t" to state("21", mapOf("unit" to "C")), "light.l" to state("on")))
        assertEquals("21 / C / True / False", mock.render("{{ states('sensor.t') }} / {{ state_attr('sensor.t', 'unit') }} / {{ is_state('light.l', 'on') }} / {{ is_state('light.l', 'off') }}").string)
        assertEquals("unknown", mock.render("{{ states('sensor.nope') }}").string)
        assertEquals("None", mock.render("{{ state_attr('sensor.t', 'x') }}").string)
        val unsupported = "{{ states.light | list }}"
        assertEquals(unsupported, mock.render(unsupported).string) // the raw text: visibly "not rendered"
        assertEquals("{% if x %}y{% endif %}", mock.render("{% if x %}y{% endif %}").string)
    }

    @Test fun energyPrefsAndStatistics() {
        val mock = MockBackend()
        val prefs = cmd(mock, "type" to "energy/get_prefs")
        assertEquals(4, prefs["energy_sources"].array!!.size)
        assertEquals(3, prefs["device_consumption"].array!!.size)
        val rows = cmd(mock, "type" to "recorder/statistics_during_period", "start_time" to "2026-12-01T00:00:00Z", "end_time" to "2026-12-01T12:00:00Z",
            "statistic_ids" to listOf(MockBackend.SOLAR), "period" to "hour")[MockBackend.SOLAR].array!!
        assertTrue(rows.size in 12..13)
        assertTrue(rows.zipWithNext().all { (a, b) -> b["sum"].double!! >= a["sum"].double!! })
        assertEquals(JsonObject(emptyMap()), cmd(mock, "type" to "recorder/statistics_during_period", "statistic_ids" to listOf("x")))
    }

    @Test fun forecastShapes() {
        val daily = MockBackend.forecast("weather.h", "daily")
        assertEquals(7, daily.size)
        assertEquals(24, MockBackend.forecast("weather.h", "hourly").size)
        val twice = MockBackend.forecast("weather.h", "twice_daily")
        assertEquals(14, twice.size)
        assertEquals(true, twice[0]["is_daytime"].bool)
        assertEquals(false, twice[1]["is_daytime"].bool)
        assertNull(MockBackend.forecast("weather.h", "hourly")[0]["templow"])
        assertEquals(daily, MockBackend.forecast("weather.h", "daily"))
        val got = mutableListOf<JSON>()
        MockBackend().subscribe(jsonOf("type" to "weather/subscribe_forecast", "entity_id" to "weather.h", "forecast_type" to "hourly")) { got += it }
        assertEquals(24, got[0]["forecast"].array!!.size)
    }

    @Test fun schedulerEditsAndSwitches() = runBlocking {
        assumeTrue(File(Fixtures.dir, "scheduler/schedules.json").exists())
        val mock = MockBackend()
        mock.loadSchedules()
        assertTrue(mock.schedules.isNotEmpty())
        val sch = mock.schedules.first()
        val entity = sch["entity_id"].string!!
        assertEquals(entity.startsWith("switch."), mock.states.containsKey(entity))
        val events = mutableListOf<JSON>()
        mock.subscribe(jsonOf("type" to "subscribe_events", "event_type" to "scheduler_updated")) { events += it }
        mock.command(jsonOf("type" to "call_service", "domain" to "switch", "service" to "turn_off", "target" to jsonOf("entity_id" to entity), "service_data" to emptyMap<String, Any>()))
        assertEquals(false, mock.schedules.first()["enabled"].bool)
        assertEquals(1, events.size)
        mock.rest("POST", "scheduler/edit", jsonOf("schedule_id" to sch["schedule_id"].string, "name" to "Új"))
        assertEquals("Új", mock.schedules.first()["name"].string)
        assertNull(mock.schedules.first()["start_date"].let { if (it is JsonNull) null else it })
        assertThrows<HAError.Server> { mock.rest("POST", "scheduler/edit", jsonOf("schedule_id" to "nope")) }
        assertThrows<HAError.Server> { mock.rest("GET", "other", jsonOf()) }
        assertEquals(1, mock.rest("POST", "homatic_hello/wave", jsonOf())["count"].double!!.toInt())
    }

    @Test fun musicAssistantAnswers() {
        val mock = MockBackend()
        assertThrows<HAError.Server> { mock.maCommand("providers", emptyMap()) }
        mock.musicAssistant = MockBackend.MusicAssistantMock(
            library = mapOf("albums" to (1..5).map { jsonOf("item_id" to "$it", "favorite" to (it % 2 == 0), "provider_mappings" to listOf(jsonOf("provider_instance" to if (it < 3) "p1" else "p2"))) }),
            entityPlayerIDs = mapOf("media_player.a" to "ma1"),
        )
        assertEquals(5, mock.maCommand("music/albums/library_items", emptyMap()).array!!.size)
        assertEquals(2, mock.maCommand("music/albums/library_items", mapOf("favorite" to JsonPrimitive(true))).array!!.size)
        assertEquals(listOf("3", "4"), mock.maCommand("music/albums/library_items", mapOf("limit" to JsonPrimitive(2), "offset" to JsonPrimitive(2))).array!!.map { it["item_id"].string })
        assertEquals(2, mock.maCommand("music/albums/library_items", mapOf("provider" to JsonPrimitive("p1"))).array!!.size)
        assertEquals(0, mock.maCommand("nothing/here", emptyMap()).array!!.size)
        assertEquals("ma1", cmd(mock, "type" to "config/entity_registry/get_entries")["media_player.a"]["unique_id"].string)
        assertEquals("loaded", cmd(mock, "type" to "config_entries/get").array!![0]["state"].string)
    }

    @Test fun picturesArePlaceholders() {
        val mock = MockBackend()
        val plan = mock.placeholder("/local/alaprajz.png")
        val photo = mock.placeholder("/local/photo.jpg")
        val other = mock.placeholder("/api/camera_proxy/camera.x")
        assertTrue(plan != photo && photo != other)
        for (u in listOf(plan, photo, other)) {
            val f = File(u.removePrefix("file://"))
            assertTrue(f.exists() && f.length() > 100, u)
            assertEquals(listOf(0x89, 0x50, 0x4E, 0x47), f.readBytes().take(4).map { it.toInt() and 255 })
        }
        mock.liveCameras = setOf("camera.x")
        assertNotNull(mock.liveCameraFrame("camera.x"))
        assertNull(mock.liveCameraFrame("camera.y"))
    }

    // MARK: fixtures

    @Test fun demoFixtureLoadsAndConnects() = runBlocking {
        val mock = MockBackend.fromFile(File(Fixtures.dir, "demo.json"), Fixtures.dir)
        val store = connectedStore(mock)
        assertTrue(store.entityIDs.value.size >= 40)
        assertEquals(listOf("demo"), store.dashboards.value.filter { it.urlPath != null }.map { it.urlPath })
        assertTrue(store.dashboardConfig("demo")["views"].array!!.isNotEmpty())
        // timestamps moved to "now": nothing in the future, nothing older than the capture shift allows
        val lc = store.entity("light.nappali").value.lastChanged
        assertTrue(lc <= Clock.now() && lc > Clock.now().minusSeconds(86_400))
        // server-relative pictures can't load offline
        for (e in store.allEntities()) assertFalse(e.attributes["entity_picture"].string?.startsWith("/") == true, e.id)
        // the card templates resolve from the fixture's listed results
        val t = mock.templates.entries.first { it.value.string != null }
        assertEquals(t.value.string, mock.render(t.key).string)
    }

    @Test fun otthonFixtureLoadsHistoryAndSidebar() = runBlocking {
        val file = File(Fixtures.dir, "otthon-uj.json")
        assumeTrue(file.exists())
        val mock = MockBackend.fromText(file.readText(), Fixtures.dir)
        val store = connectedStore(mock)
        assertTrue(store.entityIDs.value.size > 100)
        assertTrue(store.dashboards.value.isNotEmpty())
        val (id, recorded) = mock.history.entries.first { it.value.isNotEmpty() }
        val end = Clock.now()
        val h = store.history(listOf(id), end.minusSeconds(48 * 3600), end)
        assertTrue(h[id]!!.isNotEmpty())
        assertTrue(h[id]!!.all { it.first <= end })
        assertTrue(recorded.all { it["lu"].double!! <= end.epochSecond })
    }

    @Test fun fixtureNamesAndPluginGallery() {
        assertTrue("demo" in MockBackend.fixtureNames())
        val gallery = File(Fixtures.dir, "plugin-gallery/hello.json")
        assumeTrue(gallery.exists())
        val saved = Clock.pinned
        try {
            val mock = MockBackend.fromFile(gallery, Fixtures.dir)
            assertEquals("2026-06-15T12:00:00Z", Clock.now().toString())
            assertEquals(File(Fixtures.dir, "plugin-gallery/registry"), mock.pluginRegistry)
            assertNotNull(mock.pluginsPreinstall)
        } finally { Clock.pinned = saved }
    }

    @Test fun fixtureLoaderTakesPlainText() {
        val mock = MockBackend.fromText("""{"captured_at": ${pinnedNow.epochSecond - 600}, "states": {"sensor.t": {"s": "5", "lc": ${pinnedNow.epochSecond - 600}, "a": {"entity_picture": "/x.png"}}}}""")
        val s = mock.states["sensor.t"]!!
        assertEquals(pinnedNow.epochSecond.toDouble(), s["lc"].double) // moved by now - captured_at
        assertTrue(s["a"]["entity_picture"].string!!.startsWith("file://"))
    }
}
