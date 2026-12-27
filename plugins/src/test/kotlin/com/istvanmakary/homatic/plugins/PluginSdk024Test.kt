package com.istvanmakary.homatic.plugins

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.plugins.capabilities.PluginCapabilities
import com.istvanmakary.homatic.plugins.capabilities.PluginManifest
import com.istvanmakary.homatic.plugins.install.PluginPermissions
import com.istvanmakary.homatic.plugins.render.PluginConfigPath
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * SDK 0.2.3 / 0.2.4 host additions (iOS `PluginSDK024Tests`): `entities.prefixes`, `ChildCard overrides`,
 * `entities.devices` + the `device` request (`useDevice`) and `device_id` service targets for granted devices.
 */
class PluginSdk024Test {
    @BeforeEach fun setUp() = preparePluginTest()

    private fun manifest(perms: JSON) = PluginManifest(jsonOf("id" to "tt", "name" to "T", "version" to "1.0.0", "description" to "d", "author" to mapOf("name" to "a"),
        "license" to "MIT", "source" to "https://x.y", "cardTypes" to listOf("custom:t-card"), "sdk" to "^0.2.0", "permissions" to perms))

    @Test fun prefixGrantsBuildIdsFromTheConfig() {
        val p = jsonOf("entities" to mapOf("fromConfig" to true, "prefixes" to mapOf("keys" to listOf("prefix", "packs[].prefix"), "domains" to listOf("sensor", "switch", "lock"))))
        val all = listOf("sensor.jk_bms_total_voltage", "switch.jk_bms_charging", "number.jk_bms_x", "sensor.jk_bmsx_other", "lock.jk_bms_door",
            "sensor.pack2_cell_1", "sensor.jk_bms_", "sensor.jkb_one")
        val c = PluginCapabilities(manifest(p), jsonOf("prefix" to "jk_bms", "packs" to listOf(mapOf("prefix" to "sensor.pack2"), mapOf("prefix" to "jkb"))), allEntities = all)
        assertEquals(setOf("sensor.jk_bms_total_voltage", "switch.jk_bms_charging", "sensor.pack2_cell_1"), c.entities)
        assertEquals(listOf("sensor.jk_bms_", "sensor.pack2_", "switch.jk_bms_"), c.prefixGrants)
        assertEquals("sensor" to "cell_v_", PluginCapabilities.parsePrefix("sensor.cell_v_"))
        assertEquals(null, PluginCapabilities.parsePrefix("abc"))
        assertTrue(PluginPermissions.Item.Prefixes(listOf("prefix", "packs[].prefix"), listOf("sensor", "switch")) in PluginPermissions.items(p))
    }

    @Test fun deviceGrantsReadOnlyTheNamedDevicesListedDomains() {
        val p = jsonOf("entities" to mapOf("devices" to mapOf("keys" to listOf("printer"), "domains" to listOf("sensor", "button", "camera"))),
            "services" to listOf("bambu_lab.skip_objects", "button.press"))
        val devices = mapOf("sensor.p1s_progress" to "dev1", "button.p1s_stop" to "dev1", "light.p1s_light" to "dev1", "camera.p1s_cam" to "dev1", "sensor.other" to "dev2")
        val c = PluginCapabilities(manifest(p), jsonOf("printer" to "dev1"), allEntities = devices.keys) { devices[it] }
        assertEquals(setOf("sensor.p1s_progress", "button.p1s_stop"), c.entities) // not light (domain), not camera (sensitive), not dev2
        assertEquals(setOf("dev1"), c.grantedDevices)
        assertTrue(PluginPermissions.Item.Devices(listOf("printer"), listOf("button", "sensor")) in PluginPermissions.items(p))
        assertFalse(PluginPermissions.isSubset(p, jsonOf("services" to listOf("bambu_lab.skip_objects", "button.press")), emptyMap()))

        // device_id: only the granted device, in data or target; no entity target needed then.
        assertTrue(c.checkService(jsonOf("domain" to "bambu_lab", "service" to "skip_objects", "data" to mapOf("device_id" to "dev1", "objects" to "1,2"))).isSuccess)
        assertTrue(c.checkService(jsonOf("domain" to "bambu_lab", "service" to "skip_objects", "data" to mapOf("objects" to "1"), "target" to mapOf("device_id" to "dev1"))).isSuccess)
        assertTrue(c.checkService(jsonOf("domain" to "bambu_lab", "service" to "skip_objects", "data" to mapOf("device_id" to "dev2", "objects" to "1"))).isFailure)
        assertTrue(c.checkService(jsonOf("domain" to "bambu_lab", "service" to "skip_objects", "data" to mapOf("device_id" to "dev1", "area_id" to "kitchen"))).isFailure)
        // Without a devices grant a device target stays denied.
        val plain = PluginCapabilities(manifest(jsonOf("entities" to mapOf("fromConfig" to true), "services" to listOf("bambu_lab.skip_objects"))), jsonOf("printer" to "dev1"))
        assertTrue(plain.checkService(jsonOf("domain" to "bambu_lab", "service" to "skip_objects", "data" to mapOf("device_id" to "dev1"))).isFailure)
    }

    @Test fun childCardOverridesReplaceOnlyTemplatedStrings() {
        val card = jsonOf("type" to "\${A}", "title" to "\${T}", "icon" to "mdi:plain", "tap_action" to mapOf("action" to "perform-action", "perform_action" to "\${S}"),
            "entities" to listOf(mapOf("entity" to "light.k", "name" to "\${N}"), "\${E}", mapOf("entity" to "\${L}"), "\${R}"))
        fun o(path: String, v: JSON) = jsonOf("path" to path, "json" to v.compact())
        val overrides = JsonArray(listOf(o("type", JsonPrimitive("glance")), o("title", JsonPrimitive(3)), o("entities[0].name", JsonPrimitive("Open")),
            o("entities[1]", JsonPrimitive("light.k")), o("entities[2].entity", JsonPrimitive("lock.door")), o("tap_action.perform_action", JsonPrimitive("lock.unlock")),
            o("icon", JsonPrimitive("mdi:x")), o("entities[3]", jsonOf("x" to listOf(mapOf("type" to "button", "tap_action" to mapOf("action" to "toggle"))))["x"]!!),
            o("nope", JsonPrimitive(1)), jsonOf("path" to "title", "json" to "{bad")))
        val out = PluginConfigPath.applyOverrides(card, overrides) { it == "light.k" }
        assertEquals(JsonPrimitive("glance"), out["type"])
        assertEquals(JsonPrimitive(3), out["title"])
        assertEquals(JsonPrimitive("mdi:plain"), out["icon"])
        assertEquals(jsonOf("x" to listOf(mapOf("entity" to "light.k", "name" to "Open"), "light.k", mapOf("entity" to "\${L}"), "\${R}"))["x"], out["entities"])
        assertEquals(JsonPrimitive("\${S}"), out["tap_action"]["perform_action"])
    }

    @Test fun useDeviceListsTheGrantedDevicesReadableEntities() = runBlocking<Unit> {
        val mock = MockBackend(
            states = mapOf("sensor.p1s_print_progress" to state("63"), "button.p1s_stop" to state("unknown"), "light.p1s_chamber_light" to state("on"), "sensor.ams_humidity" to state("23")),
            registry = listOf(
                jsonOf("ei" to "sensor.p1s_print_progress", "di" to "dev1", "tk" to "print_progress", "pl" to "bambu_lab"),
                jsonOf("ei" to "button.p1s_stop", "di" to "dev1", "tk" to "stop", "pl" to "bambu_lab"),
                jsonOf("ei" to "light.p1s_chamber_light", "di" to "dev1", "tk" to "chamber_light", "pl" to "bambu_lab"),
                jsonOf("ei" to "sensor.ams_humidity", "di" to "dev2", "tk" to "humidity", "pl" to "bambu_lab"),
            ),
        )
        mock.devices = listOf(jsonOf("id" to "dev1", "name" to "P1S", "name_by_user" to "Garage printer", "manufacturer" to "Bambu Lab", "model" to "P1S"), jsonOf("id" to "dev2", "name" to "AMS 1"))
        val env = PluginEnv.create(mock, scenario = null)
        need(env.run("bambu", """
            var d = sdk.useDevice('printer'), other = sdk.useDevice('title'), ams = sdk.useEntity('sensor.ams_humidity');
            var call = sdk.useService(), st = R.useState('-');
            R.useEffect(function () {
              Promise.all([
                call('bambu_lab', 'skip_objects', { device_id: 'dev1', objects: '1,2' }).then(function () { return 'ok'; }, function (e) { return e.code; }),
                call('bambu_lab', 'skip_objects', { device_id: 'dev2', objects: '1' }).then(function () { return 'ok'; }, function (e) { return e.code; }),
              ]).then(function (r) { st[1](r.join('+')); });
            }, []);
            var ents = d.data ? d.data.entities.map(function (e) { return e.translation_key; }).join('/') : (d.error ? d.error.code : '…');
            return h(sdk.Text, null, [d.data ? d.data.name + ':' + d.data.model : '-', ents, other.error ? other.error.code : '…', ams.state, st[0]].join('|'));
        """.trimIndent(), perms = jsonOf("entities" to mapOf("devices" to mapOf("keys" to listOf("printer"), "domains" to listOf("sensor", "button"))),
            "services" to listOf("bambu_lab.skip_objects"))))
        val r = need(env.mount(jsonOf("type" to "custom:bambu-card", "printer" to "dev1", "title" to "dev2")))
        val want = "Garage printer:P1S|stop/print_progress|EDENIED|unavailable|ok+EDENIED"
        assertTrue(waitUntil { text(r.tree) == want }, "${text(r.tree)} ${r.error ?: ""}")
        assertTrue(mock.calls.any { it.startsWith("bambu_lab.skip_objects") && "device_id=dev1" in it }, "${mock.calls}")
        assertFalse(mock.calls.any { "dev2" in it })
    }
}
