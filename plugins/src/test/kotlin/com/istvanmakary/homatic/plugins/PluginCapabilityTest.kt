package com.istvanmakary.homatic.plugins

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.capabilities.IntegrationProfile
import com.istvanmakary.homatic.plugins.capabilities.IntegrationProfiles
import com.istvanmakary.homatic.plugins.capabilities.PayloadShape
import com.istvanmakary.homatic.plugins.capabilities.PluginCapabilities
import com.istvanmakary.homatic.plugins.capabilities.PluginManifest
import com.istvanmakary.homatic.plugins.capabilities.SemVer
import com.istvanmakary.homatic.plugins.host.PluginRest
import com.istvanmakary.homatic.plugins.install.PluginPermissions
import com.istvanmakary.homatic.plugins.install.PluginPermissions.Item
import com.istvanmakary.homatic.plugins.runtime.PluginError
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.net.InetSocketAddress

/** Default-deny capabilities, permissions, integration profiles, the REST boundary (iOS `PluginCapabilityTests` + its SDK 0.2.x extensions). */
class PluginCapabilityTest {
    @BeforeEach fun setUp() = preparePluginTest()

    private fun manifest(perms: JSON) = PluginManifest(jsonOf("id" to "tt", "name" to "T", "version" to "1.0.0", "description" to "d", "author" to mapOf("name" to "a"),
        "license" to "MIT", "source" to "https://x.y", "cardTypes" to listOf("custom:t-card"), "sdk" to "^0.2.0", "permissions" to perms))

    private val hello = jsonOf("entities" to mapOf("fromConfig" to true, "configKeys" to listOf("sensor", "light")), "services" to listOf("light.toggle"), "storage" to 4096)
    private val config = jsonOf("type" to "custom:t-card", "sensor" to "sensor.t", "light" to "light.a", "other" to "light.b", "name" to "lock.front")

    @Test fun entitiesComeOnlyFromDeclaredKeys() {
        val c = PluginCapabilities(manifest(hello), config)
        assertEquals(setOf("sensor.t", "light.a"), c.entities)
        assertFalse(c.canRead("light.b")) // entity-shaped, but not at a declared key
    }

    @Test fun defaultKeys() {
        val c = PluginCapabilities(manifest(jsonOf("entities" to mapOf("fromConfig" to true))),
            jsonOf("entity" to "light.a", "entities" to listOf("sensor.x", mapOf("entity" to "switch.y")), "row" to mapOf("entity" to "fan.z"), "x" to "light.no"))
        assertEquals(setOf("light.a", "sensor.x", "switch.y", "fan.z"), c.entities)
    }

    @Test fun services() {
        val c = PluginCapabilities(manifest(hello), config)
        assertTrue(c.checkService(jsonOf("domain" to "light", "service" to "toggle", "data" to mapOf("entity_id" to "light.a"))).isSuccess, "allowed call denied")
        val denied = listOf(
            jsonOf("domain" to "light", "service" to "turn_off", "data" to mapOf("entity_id" to "light.a")), // not in the manifest
            jsonOf("domain" to "light", "service" to "toggle", "data" to mapOf("entity_id" to "light.b")), // target not allowed
            jsonOf("domain" to "light", "service" to "toggle", "data" to mapOf("entity_id" to listOf("light.a", "light.b"))),
            jsonOf("domain" to "light", "service" to "toggle", "data" to emptyMap<String, Any>()), // no target (would hit all)
            jsonOf("domain" to "light", "service" to "toggle", "data" to mapOf("entity_id" to "all")),
            jsonOf("domain" to "light", "service" to "toggle", "data" to mapOf("entity_id" to "light.a", "area_id" to "kitchen")),
            jsonOf("domain" to "light", "service" to "toggle", "target" to mapOf("device_id" to "abc"), "data" to mapOf("entity_id" to "light.a")),
            jsonOf("domain" to "light", "service" to "toggle", "data" to mapOf("entity_id" to "light.a", "brightness" to "{{ states('lock.front') }}")),
        )
        for (d in denied) {
            val e = c.checkService(d).exceptionOrNull() as? PluginError
            assertNotNull(e, "allowed: $d")
            assertEquals("EDENIED", e!!.code, "$d")
        }
    }

    @Test fun targetMergesIntoData() {
        val c = PluginCapabilities(manifest(hello), config)
        val call = c.checkService(jsonOf("domain" to "light", "service" to "toggle", "target" to mapOf("entity_id" to "light.a"))).getOrThrow()
        assertTrue(jsonEquals(json(listOf("light.a")), call.data["entity_id"]))
    }

    @Test fun sensitiveDomainsNeedExplicitConsent() {
        val cfg = jsonOf("entity" to "lock.front", "entities" to listOf("cover.garage", "cover.blind", "light.a"))
        val classes = mapOf("cover.garage" to "garage", "cover.blind" to "shade")
        val plain = PluginCapabilities(manifest(jsonOf("entities" to mapOf("fromConfig" to true))), cfg, { classes[it] })
        assertEquals(setOf("cover.blind", "light.a"), plain.entities)
        val asked = PluginCapabilities(manifest(jsonOf("entities" to mapOf("fromConfig" to true, "sensitiveDomains" to listOf("lock", "cover")))), cfg, { classes[it] })
        assertEquals(setOf("lock.front", "cover.garage", "cover.blind", "light.a"), asked.entities)
        assertEquals(setOf("lock.front", "cover.garage"), asked.sensitive)
    }

    @Test fun servicesFromConfigNeverGrantDangerousOnes() {
        val m = manifest(jsonOf("entities" to mapOf("fromConfig" to true), "servicesFromConfig" to mapOf("keys" to listOf("tap_action.service", "buttons[].service"))))
        val cfg = jsonOf("entity" to "light.a", "tap_action" to mapOf("service" to "light.turn_on"),
            "buttons" to listOf(mapOf("service" to "shell_command.wipe"), mapOf("service" to "homeassistant.restart"), mapOf("service" to "script.turn_on"),
                mapOf("service" to "notify.mobile"), mapOf("service" to "lock.unlock"), mapOf("service" to "switch.toggle")))
        assertEquals(setOf("light.turn_on", "switch.toggle"), PluginCapabilities(m, cfg).services)
    }

    @Test fun manifestCantGrantNeverGranted() {
        val c = PluginCapabilities(manifest(jsonOf("services" to listOf("homeassistant.restart", "shell_command.x", "light.toggle"))), JsonObject(emptyMap()))
        assertEquals(setOf("light.toggle"), c.services)
    }

    @Test fun semver() {
        val v = SemVer("0.1.3")!!
        assertTrue(v.satisfies("^0.1.0") && !v.satisfies("^0.2.0") && v.satisfies(">=0.1.0 <0.3.0") && !v.satisfies("~0.1.4"))
        assertTrue(SemVer("1.4.0")!!.satisfies("^1.2.0") && !SemVer("2.0.0")!!.satisfies("^1.2.0"))
        assertFalse(v.satisfies("garbage"))
    }

    @Test fun permissionSubsets() {
        val granted = jsonOf("entities" to mapOf("fromConfig" to true), "services" to listOf("light.toggle"), "storage" to 4096, "integrations" to listOf("homatic_hello"))
        val profiles = mapOf("homatic_hello" to 1)
        assertTrue(PluginPermissions.isSubset(jsonOf("entities" to mapOf("fromConfig" to true), "services" to listOf("light.toggle"), "storage" to 1024), granted, profiles))
        assertFalse(PluginPermissions.isSubset(jsonOf("services" to listOf("light.toggle", "light.turn_off")), granted, profiles))
        assertFalse(PluginPermissions.isSubset(jsonOf("storage" to 8192), granted, profiles))
        assertFalse(PluginPermissions.isSubset(jsonOf("integrations" to listOf("homatic_hello")), granted, emptyMap()))
    }

    // MARK: - SDK 0.2 / 0.2.1 / 0.2.2 permissions

    @Test fun domainGrantsAndCalendarSensitivity() {
        val p = jsonOf("entities" to mapOf("fromConfig" to true, "domains" to listOf(mapOf("domain" to "sensor", "deviceClass" to "battery"), mapOf("domain" to "lock")),
            "configKeys" to listOf("entity")), "history" to true)
        val classes = mapOf("sensor.phone" to "battery", "sensor.temp" to "temperature")
        val c = PluginCapabilities(manifest(p), jsonOf("entity" to "calendar.family"), { classes[it] }, listOf("sensor.phone", "sensor.temp", "lock.front"))
        assertTrue(c.canRead("sensor.phone") && !c.canRead("sensor.temp"))
        assertFalse(c.canRead("lock.front")) // sensitive domains can't be granted by domain
        assertFalse(c.canRead("calendar.family")) // calendar is sensitive now: dropped from the config scan
        assertTrue(c.history)
        assertTrue(Item.History in PluginPermissions.items(p) && Item.Domain("sensor", "battery") in PluginPermissions.items(p))
        assertFalse(Item.Domain("lock", null) in PluginPermissions.items(p))
        val withCal = PluginCapabilities(manifest(jsonOf("entities" to mapOf("fromConfig" to true, "sensitiveDomains" to listOf("calendar")))), jsonOf("entity" to "calendar.family"))
        assertTrue(withCal.canRead("calendar.family") && "calendar.family" in withCal.sensitive)
        // History is a new permission: an update asking for it needs consent.
        assertFalse(PluginPermissions.isSubset(p, jsonOf("entities" to p["entities"]), emptyMap()))
    }

    @Test fun weatherRadarPermission() {
        val p = jsonOf("entities" to mapOf("fromConfig" to true), "weatherRadar" to true)
        assertTrue(PluginCapabilities(manifest(p), JsonObject(emptyMap())).weatherRadar)
        assertFalse(PluginCapabilities(manifest(jsonOf("entities" to mapOf("fromConfig" to true))), JsonObject(emptyMap())).weatherRadar)
        assertTrue(Item.WeatherRadar in PluginPermissions.items(p))
        // Turning it on in an update is new: re-consent.
        assertFalse(PluginPermissions.isSubset(p, jsonOf("entities" to mapOf("fromConfig" to true)), emptyMap()))
    }

    @Test fun configKeyGrammar() {
        for (ok in listOf("entity", "groupEntity", "weather-entity", "*.entity", "*[]", "layout.*.modules[].entity", "a.b.c.d.e.f.g.h", "tap_action.target.entity_id")) {
            assertTrue(PluginCapabilities.isConfigKeyPath(ok), ok)
        }
        for (bad in listOf("a.b.c.d.e.f.g.h.i", "-a", "a..b", "a[0]", "entity\n", "a.b[]x", "", "a.", "k".repeat(41), "a b")) {
            assertFalse(PluginCapabilities.isConfigKeyPath(bad), bad)
        }
        val p = jsonOf("entities" to mapOf("fromConfig" to true, "configKeys" to listOf("layout.*.modules[].entity", "weather-entity", "groupEntity", "a.b.c.d.e.f.g.h.i")))
        val deep = mapOf("b" to mapOf("c" to mapOf("d" to mapOf("e" to mapOf("f" to mapOf("g" to mapOf("h" to mapOf("i" to "light.deep"))))))))
        val config = jsonOf("layout" to mapOf("row1" to mapOf("modules" to listOf(mapOf("entity" to "light.a"), mapOf("entity" to "sensor.b")))), "weather-entity" to "weather.home",
            "groupEntity" to "light.g", "a" to deep, "entity" to "light.default")
        val c = PluginCapabilities(manifest(p), config)
        assertTrue(c.canRead("light.a") && c.canRead("sensor.b") && c.canRead("weather.home") && c.canRead("light.g"))
        assertFalse(c.canRead("light.deep")) // 9 levels: not a valid path
        assertFalse(c.canRead("light.default")) // the manifest's list replaces the default paths
        // at most 32 entity paths and 24 service paths
        val many = (0 until 33).map { "k$it" }
        val cfg = (0 until 33).associate { "k$it" to "light.l$it" }
        val capped = PluginCapabilities(manifest(jsonOf("entities" to mapOf("fromConfig" to true, "configKeys" to many))), json(cfg))
        assertTrue(capped.canRead("light.l31") && !capped.canRead("light.l32"))
        val svcKeys = (0 until 25).map { "s$it-x.service" }
        val svcCfg = LinkedHashMap<String, Any?>(mapOf("entity" to "light.a"))
        for (i in 0 until 25) svcCfg["s$i-x"] = mapOf("service" to "light.svc_$i")
        svcCfg["s0-x"] = mapOf("service" to "homeassistant.restart")
        val svc = PluginCapabilities(manifest(jsonOf("entities" to mapOf("fromConfig" to true), "servicesFromConfig" to mapOf("keys" to svcKeys))), json(svcCfg))
        assertTrue("light.svc_23" in svc.services && "light.svc_24" !in svc.services)
        assertFalse("homeassistant.restart" in svc.services) // still never granted from config
        assertEquals(listOf<Item>(Item.EntitiesFromConfig(listOf("ok"))),
            PluginPermissions.items(jsonOf("entities" to mapOf("fromConfig" to true, "configKeys" to listOf("ok", "bad..key")))))
    }

    @Test fun templatesPermission() {
        val p = jsonOf("entities" to mapOf("fromConfig" to true), "templates" to true)
        assertTrue(PluginCapabilities(manifest(p), JsonObject(emptyMap())).templates)
        assertFalse(PluginCapabilities(manifest(jsonOf("entities" to mapOf("fromConfig" to true))), JsonObject(emptyMap())).templates)
        assertTrue(Item.Templates in PluginPermissions.items(p))
        // a new permission: an update asking for it needs consent
        assertFalse(PluginPermissions.isSubset(p, jsonOf("entities" to mapOf("fromConfig" to true)), emptyMap()))
    }

    @Test fun profileServiceConstraints() {
        val allowed = setOf("alarm_control_panel.home", "vacuum.robi", "light.a")
        fun check(name: String, data: Map<String, Any?>) = IntegrationProfiles.checkService(name, json(data).let { (it as JsonObject) }, allowed)
        assertNull(check("alarmo.arm", mapOf("entity_id" to listOf("alarm_control_panel.home"), "mode" to "away", "code" to "1234")))
        assertNotNull(check("alarmo.arm", mapOf("entity_id" to listOf("alarm_control_panel.home"), "mode" to "party")))
        assertNotNull(check("alarmo.arm", mapOf("entity_id" to listOf("light.a"))))
        assertNull(check("xiaomi_miio.vacuum_clean_zone", mapOf("entity_id" to "vacuum.robi", "zone" to listOf(listOf(1, 2, 3, 4)), "repeats" to 1)))
        assertNotNull(check("xiaomi_miio.vacuum_clean_zone", mapOf("entity_id" to "vacuum.robi", "zone" to listOf(listOf(1, 2, 3, 4)), "repeats" to 9)))
        assertNotNull(check("dreame_vacuum.vacuum_goto", mapOf("entity_id" to "vacuum.robi", "x" to 1.5, "y" to 2)))
        assertNull(check("light.toggle", mapOf("entity_id" to "light.a"))) // unconstrained
    }

    // MARK: - Integration profiles (iOS `IntegrationProfileTests`)

    private val helloProfile = IntegrationProfiles.hello

    @Test fun requestValidation() {
        val allowed = setOf("light.a")
        assertNull(helloProfile.ws["homatic_hello/greeting"]!!.request.validate(jsonOf(), allowed))
        assertEquals("EDENIED", helloProfile.ws["homatic_hello/greeting"]!!.request.validate(jsonOf("entity_id" to "light.a"), allowed)?.code)
        assertNull(helloProfile.ws["homatic_hello/secret"])
        val wave = helloProfile.restRule("POST", "homatic_hello/wave")!!
        assertNull(wave.body.validate(jsonOf("entity_id" to "light.a"), allowed))
        assertEquals("EDENIED", wave.body.validate(jsonOf("entity_id" to "lock.front"), allowed)?.code)
        assertEquals("EDENIED", wave.body.validate(jsonOf("entity_id" to "light.a", "extra" to 1), allowed)?.code)
        assertEquals("EINVALID", wave.body.validate(jsonOf(), allowed)?.code)
        assertNull(helloProfile.restRule("GET", "homatic_hello/wave"))
        assertEquals("EDENIED", PayloadShape.Str(50).validate(JsonPrimitive("{{ states('lock.x') }}"), emptySet())?.code)
    }

    @Test fun responseFilterStripsEverythingElse() {
        val f = helloProfile.ws["homatic_hello/greeting"]!!.filter
        val out = f(jsonOf("text" to "hi", "count" to 3, "entities" to listOf(mapOf("entity_id" to "lock.front", "state" to "unlocked")), "token" to "secret"), setOf("light.a"))
        assertTrue(jsonEquals(jsonOf("text" to "hi", "count" to 3), out))
        assertTrue(jsonEquals(jsonOf("count" to 2), helloProfile.events["homatic_hello_updated"]!!(jsonOf("count" to 2, "entity_id" to "lock.front"), emptySet())))
    }

    @Test fun restPaths() {
        for (bad in listOf("../auth", "homatic_hello/../states", "homatic_hello/%2e%2e", "homatic_hello//wave", "homatic_hello/wave?x=1", "homatic_hello/wave#f",
            "/homatic_hello/wave", "Homatic/Wave", "")) assertFalse(PluginRest.isValidPath(bad), bad)
        assertTrue(PluginRest.isValidPath("homatic_hello/wave"))
    }

    /** iOS `restRefusesRedirects`: a 302 is never followed (the bearer token must not leave the server). */
    @Test fun restRefusesRedirects() = runBlocking<Unit> {
        var evilHits = 0
        val evil = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> evilHits++; ex.sendResponseHeaders(200, -1); ex.close() }
            start()
        }
        var authSeen: String? = null
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                authSeen = ex.requestHeaders.getFirst("Authorization")
                ex.responseHeaders.add("Location", "http://127.0.0.1:${evil.address.port}/steal")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            start()
        }
        try {
            val e = assertThrows<PluginRest.Error> {
                runBlocking { PluginRest.send("http://127.0.0.1:${server.address.port}/".toHttpUrl(), "homatic_hello/wave", "SECRET", jsonOf()) }
            }
            assertEquals(PluginRest.Failure.Redirect, e.failure)
            assertEquals("Bearer SECRET", authSeen)
            assertEquals(0, evilHits)
        } finally {
            server.stop(0)
            evil.stop(0)
        }
    }

    @Test fun restAgainstMockBackend() = runBlocking<Unit> {
        val mock = MockBackend()
        val store = connectedStore(mock)
        val r = PluginRest.post(store.connection, "homatic_hello/wave", jsonOf("entity_id" to "light.a"))
        assertTrue(jsonEquals(jsonOf("count" to 1), r))
        assertEquals("POST homatic_hello/wave light.a", mock.calls.last())
        val e = assertThrows<PluginRest.Error> { runBlocking { PluginRest.post(store.connection, "../x", jsonOf()) } }
        assertEquals(PluginRest.Failure.BadPath, e.failure)
    }

    // MARK: - Scheduler profile (iOS `SchedulerProfileTests`)

    private val scheduler = IntegrationProfiles.scheduler
    private val allowedSched = setOf("number.halo", "input_select.mode")

    private fun slot(start: String, stop: String, entity: String = "number.halo", service: String = "number.set_value",
                     data: Map<String, Any?> = mapOf("value" to 21.5), conditions: List<Map<String, Any?>> = emptyList()): Map<String, Any?> = mapOf(
        "start" to start, "stop" to stop, "conditions" to conditions, "condition_type" to if (conditions.isEmpty()) null else "and", "track_conditions" to false,
        "actions" to listOf(mapOf("service" to service, "entity_id" to entity, "service_data" to data)))

    private fun schedule(id: String, slots: List<Map<String, Any?>>, switchID: String? = null): Map<String, Any?> = mapOf(
        "schedule_id" to id, "entity_id" to (switchID ?: "switch.schedule_$id"), "name" to "S $id", "enabled" to true, "weekdays" to listOf("daily"),
        "timeslots" to slots, "repeat_type" to "repeat", "start_date" to null, "end_date" to null, "tags" to emptyList<String>(), "next_entries" to listOf(1, 0),
        "timestamps" to listOf("2026-12-04T00:00:00+01:00", "2026-12-04T06:00:00+01:00"), "secret" to "x")

    private val list: JSON = json(listOf(
        schedule("aa", listOf(slot("00:00:00", "06:00:00"), slot("06:00:00", "00:00:00"))),
        // a foreign action entity hides the whole schedule
        schedule("bb", listOf(slot("00:00:00", "06:00:00"), slot("06:00:00", "00:00:00", "lock.front", service = "lock.unlock", data = emptyMap()))),
        // so does a foreign condition entity
        schedule("cc", listOf(slot("00:00:00", "00:00:00", conditions = listOf(mapOf("entity_id" to "person.x", "value" to "home", "match_type" to "is"))))),
        // conditions on allowed entities are fine
        schedule("dd", listOf(slot("00:00:00", "00:00:00", conditions = listOf(mapOf("entity_id" to "input_select.mode", "attribute" to "state", "value" to "Auto", "match_type" to "is"))))),
        // nested service data can't be edited back: hidden
        schedule("ee", listOf(slot("00:00:00", "00:00:00", data = mapOf("value" to mapOf("x" to 1))))),
        // a service of another domain on an allowed entity: hidden
        schedule("ff", listOf(slot("00:00:00", "00:00:00", service = "homeassistant.turn_off", data = emptyMap()))),
    ))

    @Test fun listShowsOnlySchedulesWithinTheCardsEntities() {
        val out = scheduler.ws["scheduler"]!!.filter(list, allowedSched)
        assertEquals(listOf("aa", "dd"), out.array.orEmpty().mapNotNull { it["schedule_id"].string })
        val aa = out.array!!.first()
        assertNull(aa["secret"])
        assertEquals("switch.schedule_aa", aa["entity_id"].string)
        assertTrue(jsonEquals(jsonOf("value" to 21.5), aa["timeslots"][0]["actions"][0]["service_data"]))
        assertTrue(jsonEquals(json(listOf(1, 0)), aa["next_entries"]))
        assertTrue(scheduler.ws["scheduler/item"]!!.filter(list.array!![1], allowedSched) is JsonNull)
        assertTrue(jsonEquals(jsonOf(), scheduler.events["scheduler_updated"]!!(jsonOf("schedule_id" to "bb"), allowedSched)))
    }

    @Test fun grantsAreTheVisibleSchedulesSwitchesAndIDs() {
        val out = scheduler.ws["scheduler"]!!.filter(list, allowedSched)
        val g = scheduler.ws["scheduler"]!!.grants!!(out)
        assertEquals(setOf("switch.schedule_aa", "switch.schedule_dd"), g.entities)
        assertEquals(setOf("aa", "dd"), g.ids)
    }

    @Test fun editValidation() {
        val edit = scheduler.restRule("POST", "scheduler/edit")!!.body
        val ids = setOf("aa")
        val ok = jsonOf("schedule_id" to "aa", "name" to "Háló", "weekdays" to listOf("mon", "tue"), "repeat_type" to "repeat", "tags" to emptyList<String>(),
            "start_date" to "2026-12-01",
            "timeslots" to listOf(
                mapOf("start" to "00:00:00", "stop" to "06:15:00", "actions" to listOf(mapOf("service" to "number.set_value", "entity_id" to "number.halo", "service_data" to mapOf("value" to 22)))),
                mapOf("start" to "sunrise+00:30", "actions" to listOf(mapOf("service" to "number.set_value", "entity_id" to "number.halo", "service_data" to mapOf("value" to 21))),
                    "conditions" to listOf(mapOf("entity_id" to "input_select.mode", "attribute" to "state", "value" to "Auto", "match_type" to "is")),
                    "condition_type" to "and", "track_conditions" to false)))
        assertNull(edit.validate(ok, allowedSched, ids))

        fun with(change: (MutableMap<String, JSON>) -> Unit): JSON = JsonObject(ok.toMutableMap().also(change))
        fun action(a: Map<String, Any?>): JSON = with { it["timeslots"] = json(listOf(mapOf("start" to "00:00", "actions" to listOf(a)))) }
        assertEquals("EDENIED", edit.validate(ok, allowedSched, emptySet())?.code) // schedule the card never saw
        assertEquals("EDENIED", edit.validate(with { it["enabled"] = JsonPrimitive(true) }, allowedSched, ids)?.code)
        assertEquals("EINVALID", edit.validate(with { it["weekdays"] = json(listOf("someday")) }, allowedSched, ids)?.code)
        assertEquals("EDENIED", edit.validate(action(mapOf("service" to "lock.unlock", "entity_id" to "lock.front")), allowedSched, ids)?.code)
        assertEquals("EDENIED", edit.validate(action(mapOf("service" to "lock.unlock", "entity_id" to "number.halo")), allowedSched, ids)?.code)
        assertEquals("EDENIED", edit.validate(action(mapOf("service" to "homeassistant.turn_off", "entity_id" to "number.halo")), allowedSched, ids)?.code)
        assertEquals("EDENIED", edit.validate(action(mapOf("service" to "number.set_value", "entity_id" to "number.halo", "service_data" to mapOf("value" to "{{ states('lock.front') }}"))), allowedSched, ids)?.code)
        assertEquals("EINVALID", edit.validate(action(mapOf("service" to "number.set_value", "entity_id" to "number.halo", "service_data" to mapOf("value" to mapOf("nested" to 1)))), allowedSched, ids)?.code)
        assertNull(edit.validate(action(mapOf("service" to "number.set_value", "entity_id" to "number.halo", "service_data" to mapOf("area_id" to "x"))), allowedSched, ids)) // scalar data of the entity's own service
        assertEquals("EINVALID", edit.validate(with { it["timeslots"] = json(listOf(mapOf("start" to "25:00", "actions" to emptyList<Any>()))) }, allowedSched, ids)?.code)
        assertEquals("ELIMIT", edit.validate(with { it["timeslots"] = JsonArray(List(25) { json(mapOf("start" to "00:00", "actions" to emptyList<Any>())) }) }, allowedSched, ids)?.code)
        assertNull(scheduler.restRule("POST", "scheduler/add"))
        assertNull(scheduler.restRule("POST", "scheduler/remove"))
        assertEquals("EDENIED", scheduler.ws["scheduler/item"]!!.request.validate(jsonOf("schedule_id" to "zz"), allowedSched, ids)?.code)
    }

    @Test fun grantedSwitchesCanBeToggledOthersCant() {
        val m = PluginManifest(jsonOf("id" to "scheduler", "name" to "S", "version" to "0.1.0", "description" to "d", "author" to mapOf("name" to "a"), "license" to "MIT",
            "source" to "https://x.y", "cardTypes" to listOf("custom:scheduler-card"), "sdk" to "^0.2.0",
            "permissions" to mapOf("entities" to mapOf("fromConfig" to true, "configKeys" to listOf("include[]")), "services" to listOf("switch.turn_on", "switch.turn_off"),
                "integrations" to listOf("scheduler"))))
        val c = PluginCapabilities(m, jsonOf("type" to "custom:scheduler-card", "include" to listOf("number.halo", "light")))
        assertEquals(setOf("number.halo"), c.entities) // "light" (a domain) grants nothing
        val off = jsonOf("domain" to "switch", "service" to "turn_off", "data" to mapOf("entity_id" to "switch.schedule_aa"))
        assertTrue(c.checkService(off).isFailure, "switch allowed before any grant")
        val added = c.add(IntegrationProfile.Grants(entities = setOf("switch.schedule_aa", "lock.front"), ids = setOf("aa")), "scheduler")
        assertTrue(added)
        assertTrue(c.checkService(off).isSuccess, "granted switch denied")
        assertTrue(c.checkService(jsonOf("domain" to "switch", "service" to "turn_off", "data" to mapOf("entity_id" to "switch.schedule_bb"))).isFailure, "other switch allowed")
        assertFalse(c.canRead("lock.front")) // sensitive domains are never derived
        assertEquals(setOf("aa"), c.grantedIDs["scheduler"])
        assertFalse(c.add(IntegrationProfile.Grants(entities = setOf("switch.schedule_aa")), "scheduler"))
    }

}
