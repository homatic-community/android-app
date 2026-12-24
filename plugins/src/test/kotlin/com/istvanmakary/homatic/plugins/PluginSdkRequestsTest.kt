package com.istvanmakary.homatic.plugins

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.capabilities.IntegrationProfiles
import com.istvanmakary.homatic.plugins.render.PluginConfigPath
import com.istvanmakary.homatic.plugins.runtime.downsample
import com.istvanmakary.homatic.plugins.runtime.forecastItem
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** SDK 0.2 request kinds (history, statistics, logbook, forecast, calendar, action, areas) against `MockBackend` (iOS `PluginDataRequestTests`). */
class PluginDataRequestTest {
    @BeforeEach fun setUp() = preparePluginTest()

    private val dataStates = mapOf(
        "sensor.temp" to state("21.5", mapOf("friendly_name" to "Living room", "unit_of_measurement" to "°C")),
        "light.desk" to state("off", mapOf("friendly_name" to "Desk lamp")),
        "lock.front" to state("locked", mapOf("friendly_name" to "Front door")),
        "weather.home" to state("sunny", mapOf("friendly_name" to "Home", "temperature" to 8)),
        "calendar.family" to state("off", mapOf("friendly_name" to "Family")),
    )

    private val dataBody = """
        var c = sdk.useConfig(), st = R.useState('-'), run = sdk.useAction();
        var hi = sdk.useHistory(c.entity, { start: Date.UTC(2026, 11, 1, 3, 0), end: Date.UTC(2026, 11, 1, 9, 0), maxPoints: 10 });
        var no = sdk.useHistory('lock.front', { hours: 1 });
        var sts = sdk.useStatistics(c.entity, { period: 'hour', hours: 3 });
        var lb = sdk.useLogbook(c.entity, { hours: 24 });
        var cal = sdk.useCalendarEvents('calendar.family', { days: 7 });
        var fc = sdk.useForecast('weather.home', 'daily');
        var ar = sdk.useAreas();
        var code = function (p) { return p.then(function () { return 'ok'; }, function (e) { return e.code; }); };
        R.useEffect(function () {
          Promise.all([
            code(run({ action: 'url', url_path: 'https://x.y' })),
            code(run({ action: 'toggle' }, 'light.desk')),
            code(run({ action: 'toggle' }, 'lock.front')),
            code(run({ action: 'navigate', navigation_path: 'https://evil' })),
            code(run({ action: 'perform-action', perform_action: 'light.toggle', target: { entity_id: 'light.desk' } })),
          ]).then(function (r) { st[1](r.join(',')); });
        }, []);
        var n = function (s) { return s.error ? s.error.code : s.data ? (Array.isArray(s.data) ? s.data.length : Object.keys(s.data).map(function (k) { return s.data[k].length; }).join('+')) : '-'; };
        return h(sdk.Text, null, ['h=' + n(hi), 'no=' + n(no), 's=' + n(sts), 'l=' + n(lb), 'c=' + n(cal),
          'f=' + (fc.error ? fc.error.code : fc.forecast ? fc.forecast.length : '-'), 'a=' + (ar.data ? ar.data.areas.length : ar.error ? ar.error.code : '-'), st[0]].join(' '));
    """.trimIndent()

    @Test fun dataRequestsFollowPermissions() = runBlocking<Unit> {
        val env = PluginEnv.create(MockBackend(states = dataStates), scenario = null)
        need(env.run("datahooks", dataBody, perms = jsonOf("entities" to mapOf("fromConfig" to true, "configKeys" to listOf("entity", "calendar", "weather", "light"),
            "sensitiveDomains" to listOf("calendar")), "services" to listOf("light.toggle"), "history" to true)))
        val r = need(env.mount(jsonOf("type" to "custom:datahooks-card", "entity" to "sensor.temp", "calendar" to "calendar.family",
            "weather" to "weather.home", "light" to "light.desk")))
        val dashboard = TestDashboard(env.store)
        r.dashboard = dashboard
        assertTrue(waitUntil(8_000) { val t = text(r.tree); t.contains("h=") && !t.contains("=-") && !t.endsWith(" -") }, "${text(r.tree)} ${r.error}")
        val t = text(r.tree)
        assertTrue(t.contains("h=10 "), t) // downsampled to maxPoints
        assertTrue(t.contains("no=EDENIED"), t) // lock not readable
        assertTrue(t.contains("c=4 "), t) // the mock week
        assertTrue(t.contains("f=7 "), t) // first forecast right after subscribing
        assertTrue(t.endsWith("EDENIED,ok,EDENIED,EINVALID,ok"), t)
        assertTrue(waitUntil { env.mock.calls.count { it.startsWith("light.toggle") } == 2 }, "${env.mock.calls}")
        assertEquals(1, r.subscriptionCountForTests)
    }

    @Test fun dataRequestsNeedTheirFlags() = runBlocking<Unit> {
        val env = PluginEnv.create(MockBackend(states = dataStates), scenario = null)
        // No `history`, calendar not a granted sensitive domain (the config scan drops it), no services.
        need(env.run("noflags", dataBody, perms = jsonOf("entities" to mapOf("fromConfig" to true, "configKeys" to listOf("entity", "calendar", "weather", "light")))))
        val r = need(env.mount(jsonOf("type" to "custom:noflags-card", "entity" to "sensor.temp", "calendar" to "calendar.family", "weather" to "weather.home", "light" to "light.desk")))
        r.dashboard = TestDashboard(env.store)
        assertTrue(waitUntil(8_000) { text(r.tree).contains("c=EDENIED") && !text(r.tree).endsWith(" -") }, "${text(r.tree)} ${r.error}")
        val t = text(r.tree)
        assertTrue(t.contains("h=EDENIED") && t.contains("s=EDENIED") && t.contains("l=EDENIED"), t)
        assertTrue(t.endsWith("EDENIED,EDENIED,EDENIED,EINVALID,EDENIED"), t)
        assertFalse(env.mock.calls.any { it.startsWith("light.toggle") })
    }

    @Test fun downsampleKeepsFirstAndLast() {
        val pts = (0 until 100).toList()
        val d = downsample(pts, 10)
        assertEquals(10, d.size)
        assertEquals(0, d.first())
        assertEquals(99, d.last())
        assertEquals(pts, downsample(pts, 100))
    }

    @Test fun forecastItemsAreTypedAndCapped() {
        val extra = (0 until 20).associate { "x%02d".format(it) to it }
        val f = forecastItem(json(mapOf("datetime" to "2026-12-01T10:00:00Z", "condition" to "sunny‮", "temperature" to "8.5", "humidity" to 40, "is_daytime" to true,
            "weird-key" to 1, "nested" to mapOf("a" to 1), "note" to "hi") + extra))
        val o = (f as JsonObject)
        assertEquals("sunny", o["condition"].string)
        assertEquals(8.5, (o["temperature"] as kotlinx.serialization.json.JsonPrimitive).content.toDouble())
        assertNull(o["weird-key"])
        assertNull(o["nested"])
        // 16 extra scalar fields at most: note + 15 of x00…x19
        assertEquals(16, o.keys.count { it == "note" || it.startsWith("x") })
    }
}

/** SDK 0.2.1 host additions against `MockBackend`: useTemplate, useUserMatch, useServiceResponse, useLayout, config paths (iOS `PluginSDK021Tests`). */
class PluginSdk021Test {
    @BeforeEach fun setUp() = preparePluginTest()

    private val states = PluginEnv.HELLO_STATES

    private val templateConfig = jsonOf("type" to "custom:tpl-card", "entity" to "sensor.temp", "name" to "{{ states('sensor.temp') }} fok", "plain" to "Szia",
        "over" to "{{ 1 }}" + "x".repeat(4090), "num" to 5, "states" to mapOf("Not home" to "Távol"))

    private val templateBody = """
        var t = [sdk.useTemplate('name'), sdk.useTemplate('plain'), sdk.useTemplate('states["Not home"]'), sdk.useTemplate('over'),
                 sdk.useTemplate('num'), sdk.useTemplate('missing')];
        return h(sdk.Text, null, t.map(function (x) { return x.error ? x.error.code : x.result === undefined ? '-' : x.result; }).join('|'));
    """.trimIndent()

    private fun withType(c: JSON, type: String): JSON = JsonObject((c as JsonObject) + ("type" to json(type)))

    @Test fun templatesComeFromTheConfigOnly() = runBlocking<Unit> {
        val env = PluginEnv.create(MockBackend(states = states), scenario = null)
        need(env.run("tpl", templateBody, perms = jsonOf("entities" to mapOf("fromConfig" to true), "templates" to true)))
        val r = need(env.mount(templateConfig))
        val want = "21.5 fok|Szia|Távol|EINVALID|EINVALID|EINVALID"
        assertTrue(waitUntil { text(r.tree) == want }, "${text(r.tree)} ${r.error}")
        // three live subscriptions; only the Jinja one goes to HA
        assertEquals(3, r.subscriptionCountForTests)
        assertEquals(1, r.liveConnectionSubscriptionsForTests.size)
        // the user edits the card: the template follows the new text at the same path
        r.update(JsonObject((templateConfig as JsonObject) + ("name" to json("{{ states('light.desk') }}!"))))
        assertTrue(waitUntil { text(r.tree).startsWith("off!|") }, text(r.tree))
        r.unmount()
        assertTrue(waitUntil { r.subscriptionCountForTests == 0 })
    }

    @Test fun templatesNeedTheirFlag() = runBlocking<Unit> {
        val env = PluginEnv.create(MockBackend(states = states), scenario = null)
        need(env.run("notpl", templateBody, perms = jsonOf("entities" to mapOf("fromConfig" to true))))
        val r = need(env.mount(withType(templateConfig, "custom:notpl-card")))
        assertTrue(waitUntil { text(r.tree) == "EDENIED|EDENIED|EDENIED|EDENIED|EDENIED|EDENIED" }, "${text(r.tree)} ${r.error}")
        assertEquals(0, r.subscriptionCountForTests)
    }

    @Test fun userMatchNamesOnlyTheConfigEntry() = runBlocking<Unit> {
        // MockBackend's user: name "Demo", id "mock", admin
        val env = PluginEnv.create(MockBackend(states = states), scenario = null)
        need(env.run("who", """
            var u = [sdk.useUserMatch('users'), sdk.useUserMatch('byUser'), sdk.useUserMatch('one'), sdk.useUserMatch('bad'), sdk.useUserMatch('nope')];
            return h(sdk.Text, null, u.map(function (x) {
              return x.error ? x.error.code : x.data ? (x.data.match === null ? 'null' : x.data.match) + ':' + x.data.isAdmin : '-';
            }).join('|'));
        """.trimIndent(), perms = jsonOf("entities" to mapOf("fromConfig" to true))))
        val r = need(env.mount(jsonOf("type" to "custom:who-card", "users" to listOf("Anna", "Demo"), "byUser" to mapOf("mock" to mapOf("card" to 1), "Béla" to mapOf("card" to 2)),
            "one" to "Béla", "bad" to 5)))
        assertTrue(waitUntil { text(r.tree) == "Demo:true|mock:true|null:true|EINVALID|EINVALID" }, "${text(r.tree)} ${r.error}")
    }

    @Test fun serviceResponsesFollowTheServiceRules() = runBlocking<Unit> {
        val env = PluginEnv.create(MockBackend(states = states + ("todo.shopping" to state("2", mapOf("friendly_name" to "Shopping")))), scenario = null)
        need(env.run("resp", """
            var call = sdk.useServiceResponse(), st = R.useState('-');
            var code = function (p) { return p.then(function (r) { return 'ok' + (r['todo.shopping'] ? r['todo.shopping'].items.length : ''); }, function (e) { return e.code; }); };
            R.useEffect(function () {
              Promise.all([
                code(call('todo', 'get_items', {}, { entity_id: 'todo.shopping' })),
                code(call('todo', 'get_items', {}, { entity_id: 'lock.front' })),
                code(call('todo', 'get_items', { entity_id: 'lock.front' })),
                code(call('light', 'toggle', {}, { entity_id: 'light.desk' })),
                code(call('todo', 'remove_completed_items', {}, { entity_id: 'todo.shopping' })),
                code(call('todo', 'get_items', {}, { area_id: 'kitchen' })),
              ]).then(function (r) { st[1](r.join(',')); });
            }, []);
            return h(sdk.Text, null, st[0]);
        """.trimIndent(), perms = jsonOf("entities" to mapOf("fromConfig" to true, "configKeys" to listOf("entity", "light")), "services" to listOf("todo.get_items", "light.toggle"))))
        val r = need(env.mount(jsonOf("type" to "custom:resp-card", "entity" to "todo.shopping", "light" to "light.desk")))
        assertTrue(waitUntil { text(r.tree).contains(",") }, "${text(r.tree)} ${r.error}")
        // the list; unreadable targets; a service without response data; an ungranted service; an area target
        assertEquals("ok4,EDENIED,EDENIED,EINVALID,EDENIED,EDENIED", text(r.tree))
        assertEquals(listOf("todo.get_items todo.shopping"), env.mock.calls.filter { it.startsWith("todo.get_items") })
    }

    @Test fun layoutReachesJSAndFollowsChanges() = runBlocking<Unit> {
        val env = PluginEnv.create(MockBackend(states = states), scenario = null)
        need(env.run("lay", """
            var l = sdk.useLayout();
            return h(sdk.Text, null, l.width + 'x' + l.viewportWidth + 'x' + l.viewportHeight);
        """.trimIndent(), perms = jsonOf("entities" to mapOf("fromConfig" to true))))
        val r = need(env.mount(jsonOf("type" to "custom:lay-card")))
        assertTrue(waitUntil { text(r.tree).contains("x") }, "${text(r.tree)} ${r.error}")
        r.setLayout(width = 300.4, viewport = 800.0 to 600.0)
        assertTrue(waitUntil { text(r.tree) == "300x800x600" }, text(r.tree))
        // rotation: only the window changes
        r.setLayout(viewport = 600.0 to 800.0)
        assertTrue(waitUntil { text(r.tree) == "300x600x800" }, text(r.tree))
    }
}

class PluginConfigPathTest {
    private val cfg = jsonOf("states" to mapOf("Not home" to "Távol", "home" to mapOf("type" to "tile", "entity" to "person.a")),
        "title-card" to mapOf("cards" to listOf(mapOf("type" to "markdown"))),
        "entities" to listOf("light.a", mapOf("entity" to "sensor.b", "name" to "B"), mapOf("type" to "custom:x-row"), mapOf("name" to "nothing"), "Not an id"))

    @Test fun quotedKeys() {
        assertEquals("Távol", PluginConfigPath.resolve(cfg, "states[\"Not home\"]").string)
        assertEquals("markdown", PluginConfigPath.card(cfg, "[\"title-card\"].cards[0]")["type"].string)
        assertEquals("person.a", PluginConfigPath.card(cfg, "states[\"home\"]")["entity"].string)
        assertNull(PluginConfigPath.resolve(cfg, "states[\"Not home\"].x"))
        assertNull(PluginConfigPath.resolve(cfg, "states[\"\"]"))
        assertNull(PluginConfigPath.resolve(cfg, "states[\"a\\\"b\"]"))
        assertNull(PluginConfigPath.resolve(cfg, "states['home']"))
        assertNull(PluginConfigPath.resolve(cfg, "[\"__proto__\"]"))
        assertNull(PluginConfigPath.resolve(cfg, "states[\"home\"]\n"))
        assertNull(PluginConfigPath.resolve(jsonOf("a" to 1), "a" + ".b".repeat(128))) // over 256
    }

    @Test fun rows() {
        assertEquals("light.a", PluginConfigPath.row(cfg, "entities[0]").string)
        assertEquals("B", PluginConfigPath.row(cfg, "entities[1]")["name"].string)
        assertEquals("custom:x-row", PluginConfigPath.row(cfg, "entities[2]")["type"].string)
        assertNull(PluginConfigPath.row(cfg, "entities[3]"))
        assertNull(PluginConfigPath.row(cfg, "entities[4]"))
        assertNull(PluginConfigPath.row(cfg, "entities"))
    }
}

/** SDK 0.2.2 host additions: the `frigate` profile (cameras behind readable camera entities only, granted event ids) (iOS `PluginSDK022Tests`). */
class PluginSdk022Test {
    @BeforeEach fun setUp() = preparePluginTest()

    private val frigateStates = mapOf(
        "camera.door" to state("streaming", mapOf("friendly_name" to "Front door", "camera_name" to "door", "client_id" to "frigate", "entity_picture" to "/api/camera_proxy/camera.door?token=x")),
        "camera.yard" to state("streaming", mapOf("friendly_name" to "Yard", "camera_name" to "yard", "client_id" to "frigate")),
    )

    private val frigateBody = """
        var mine = sdk.useRequest('frigate', { type: 'frigate/events/get', instance_id: 'frigate', cameras: ['door'], limit: 10 });
        var other = sdk.useRequest('frigate', { type: 'frigate/events/get', instance_id: 'frigate', cameras: ['yard'] });
        var wrongInstance = sdk.useRequest('frigate', { type: 'frigate/events/get', instance_id: 'nvr2', cameras: ['door'] });
        var retain = sdk.useRequest('frigate', mine.data ? { type: 'frigate/event/retain', instance_id: 'frigate', event_id: mine.data[0].id, retain: true } : null);
        var forged = sdk.useRequest('frigate', { type: 'frigate/event/retain', instance_id: 'frigate', event_id: '1.0-forged', retain: true });
        var ptz = sdk.useRequest('frigate', { type: 'frigate/ptz/info', instance_id: 'frigate', camera: 'door' });
        var c = function (r) { return r.error ? r.error.code : r.loading ? '…' : 'ok'; };
        var ids = mine.data ? mine.data.map(function (e) { return e.id + ':' + (e.thumbnail === undefined) + ':' + e.camera; }).join(',') : '-';
        return h(sdk.Text, null, [ids, c(other), c(wrongInstance), c(retain), c(forged), ptz.data ? ptz.data.presets.join('+') : c(ptz)].join('|'));
    """.trimIndent()

    @Test fun frigateProfileReachesOnlyTheCardsCameras() = runBlocking<Unit> {
        val env = PluginEnv.create(MockBackend(states = frigateStates), scenario = null)
        need(env.run("frig", frigateBody, perms = jsonOf("entities" to mapOf("fromConfig" to true, "sensitiveDomains" to listOf("camera")), "integrations" to listOf("frigate"))))
        val r = need(env.mount(jsonOf("type" to "custom:frig-card", "entity" to "camera.door")))
        val want = "1766400000.1-doora:true:door,1766396400.2-doorb:true:door|EDENIED|EDENIED|ok|EDENIED|gate+porch"
        assertTrue(waitUntil { text(r.tree) == want }, "${text(r.tree)} ${r.error}")
        assertEquals(setOf("1766400000.1-doora", "1766396400.2-doorb"), r.caps.grantedIDs["frigate"])
        assertTrue(env.mock.calls.contains("frigate/event/retain 1766400000.1-doora true"))
        assertEquals(setOf("frigate/door"), IntegrationProfiles.frigateCameras(env.store, r.caps.readable))
    }

    @Test fun frigateNeedsTheCameraGranted() = runBlocking<Unit> {
        val env = PluginEnv.create(MockBackend(states = frigateStates), scenario = null)
        // No sensitiveDomains: the camera isn't readable, so it isn't a Frigate camera of this card either.
        need(env.run("nocam", frigateBody, perms = jsonOf("entities" to mapOf("fromConfig" to true), "integrations" to listOf("frigate"))))
        val r = need(env.mount(jsonOf("type" to "custom:nocam-card", "entity" to "camera.door")))
        assertTrue(waitUntil { text(r.tree).startsWith("-|EDENIED|EDENIED|…|EDENIED|EDENIED") || text(r.tree).startsWith("-|EDENIED|EDENIED|ok|EDENIED|EDENIED") }, "${text(r.tree)} ${r.error}")
        assertNull(r.caps.grantedIDs["frigate"])
    }

    @Test fun frigateEventsAreFilteredAndStripped() {
        val e = IntegrationProfiles.frigateEvent(jsonOf("id" to "1.0-a", "camera" to "door", "start_time" to 5, "label" to "person‮", "thumbnail" to "AAAA",
            "sub_label" to listOf("Anna", 0.9), "zones" to listOf("porch"), "has_clip" to true), setOf("door"))
        assertTrue(e!!["thumbnail"] == null && e["label"].string == "person" && e["has_snapshot"].let { it.toString() == "false" })
        assertTrue(jsonEquals(json(listOf("Anna", 0.9)), e["sub_label"]))
        assertNull(IntegrationProfiles.frigateEvent(jsonOf("id" to "1.0-a", "camera" to "yard", "start_time" to 5), setOf("door")))
        assertNull(IntegrationProfiles.frigateEvent(jsonOf("id" to "../x", "camera" to "door", "start_time" to 5), setOf("door")))
    }

    /** `Image live` / `frigateEvent` (SDK 0.2.2): the host decides which picture a node shows. */
    @Test fun imageSourcesFollowTheCardsGrants() = runBlocking<Unit> {
        val env = PluginEnv.create(MockBackend(states = frigateStates), scenario = null)
        need(env.run("img", "return h(sdk.Text, null, 'x');", perms = jsonOf("entities" to mapOf("fromConfig" to true, "sensitiveDomains" to listOf("camera")), "integrations" to listOf("frigate"))))
        val r = need(env.mount(jsonOf("type" to "custom:img-card", "entity" to "camera.door")))
        val store = env.store
        fun props(vararg p: Pair<String, Any?>): Map<String, JSON> = (jsonOf(*p) as JsonObject)
        // a readable camera: its picture, refreshed every 10 s while live
        val live = com.istvanmakary.homatic.plugins.host.PluginImageSource
        assertEquals("camera.door", live.liveCamera(props("entity" to "camera.door", "live" to true), r.caps, store))
        assertNull(live.liveCamera(props("entity" to "camera.yard", "live" to true), r.caps, store)) // not readable
        val src = live.source(props("entity" to "camera.door", "live" to true), r.caps, store)!!
        assertEquals(10.0, src.refreshSeconds)
        assertNull(live.source(props("entity" to "camera.yard"), r.caps, store))
        // a Frigate event only once the profile granted its id
        assertNull(live.source(props("frigateEvent" to "frigate/1.0-a"), r.caps, store))
        r.caps.add(com.istvanmakary.homatic.plugins.capabilities.IntegrationProfile.Grants(ids = setOf("1.0-a")), "frigate")
        assertEquals("/api/frigate/frigate/thumbnail/1.0-a", live.source(props("frigateEvent" to "frigate/1.0-a"), r.caps, store)!!.path)
        assertEquals("/api/frigate/frigate/snapshot/1.0-a", live.source(props("frigateEvent" to "frigate/1.0-a", "frigateMedia" to "snapshot"), r.caps, store)!!.path)
        assertNull(live.source(props("frigateEvent" to "frigate/1.0-a", "frigateMedia" to "clip"), r.caps, store)) // clips play, they have no still
        assertEquals("/api/frigate/frigate/notifications/1.0-a/clip.mp4", live.clipPath(live.frigate(props("frigateEvent" to "frigate/1.0-a", "frigateMedia" to "clip"), r.caps, store)!!))
        assertNull(live.frigate(props("frigateEvent" to "nvr2/1.0-a"), r.caps, store)) // not an instance of this card's cameras
        assertEquals("/local/x.png", live.source(props("path" to "/local/x.png"), r.caps, store)!!.path)
        assertNull(live.source(props("path" to "/local/../x.png"), r.caps, store))
    }
}
