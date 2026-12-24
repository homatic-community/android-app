package com.istvanmakary.homatic.plugins

import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The QuickJS runtime, host bridge, capability enforcement and the hello plugin end to end on `MockBackend`
 * (iOS `PluginRuntimeTests`). They share the app-wide JS thread and watchdog, so they run one after another.
 */
class PluginRuntimeTest {
    @BeforeEach fun setUp() = preparePluginTest()

    private val states = PluginEnv.HELLO_STATES

    @Test fun helloRendersTogglesAndWaves() = runBlocking<Unit> {
        val env = PluginEnv.hello()
        val mock = env.mock
        val r = need(env.mount(PluginEnv.HELLO_CONFIG))
        assertTrue(waitUntil { text(r.tree).contains("Hello from Homatic · 0 waves") }, "${text(r.tree)} ${r.error}")
        assertTrue(text(r.tree).contains("Hello, Homatic!"))
        assertTrue(text(r.tree).contains("Living room: 21.5 °C"))
        assertTrue(text(r.tree).contains("Desk lamp"))

        // toggle → light.toggle through store.perform, state comes back through the push
        val toggle = need(node(r.tree, "Toggle"))
        assertEquals(false, toggle.props["value"].bool)
        r.dispatch(cb(toggle, "onChange"), jsonOf("value" to true))
        assertTrue(waitUntil { mock.calls.any { it.startsWith("light.toggle") } }, "${mock.calls}")
        assertTrue(waitUntil { toggle.props["value"].bool == true })

        // wave → REST through the profile → event → refreshed greeting
        val wave = need(node(r.tree, "Button", "Wave"))
        r.dispatch(cb(wave, "onPress"), jsonOf())
        assertTrue(waitUntil { text(r.tree).contains("1 waves") }, text(r.tree))
        assertTrue(mock.calls.contains("POST homatic_hello/wave light.desk"))

        // storage
        val tap = need(node(r.tree, "Button", "Tap"))
        r.dispatch(cb(tap, "onPress"), jsonOf())
        assertTrue(waitUntil { text(r.tree).contains("Taps: 1") })
        assertEquals(1, env.host.session("hello")?.storage?.data?.get("taps").int)
        assertNull(r.error)
    }

    @Test fun subscriptionsFollowMountAndEpoch() = runBlocking<Unit> {
        val env = PluginEnv.hello()
        val mock = env.mock
        val r = need(env.mount(PluginEnv.HELLO_CONFIG))
        assertTrue(waitUntil { mock.eventSubscriptionCount("homatic_hello_updated") == 1 && r.subscriptionCountForTests == 1 })
        val before = r.liveConnectionSubscriptionsForTests
        // reconnect: same JS subscription, new connection subscription, greeting fetched again
        val greetings = mock.calls.count { it == "homatic_hello/greeting" }
        env.store.hardRefresh()
        assertTrue(waitUntil { r.liveConnectionSubscriptionsForTests != before && r.liveConnectionSubscriptionsForTests.isNotEmpty() })
        assertTrue(waitUntil { mock.calls.count { it == "homatic_hello/greeting" } > greetings })
        r.unmount()
        assertTrue(waitUntil { mock.eventSubscriptionCount("homatic_hello_updated") == 0 })
        assertEquals(0, r.subscriptionCountForTests)
    }

    // MARK: - Scheduler

    private val schedulerConfig = jsonOf("type" to "custom:scheduler-card", "title" to "",
        "include" to listOf("number.halo_preset_comfort_temp", "climate.hmv"), "display_options" to mapOf("secondary_info" to listOf("days")))

    private fun press(r: com.istvanmakary.homatic.plugins.runtime.PluginRoot, n: com.istvanmakary.homatic.plugins.render.PluginNode?) {
        r.dispatch(cb(need(n), "onPress"), jsonOf())
    }

    @Test fun schedulerListsTogglesAndEdits() = runBlocking<Unit> {
        val mock = MockBackend(states = mapOf(
            "number.halo_preset_comfort_temp" to state("22.0", mapOf("friendly_name" to "Háló Comfort", "min" to 7, "max" to 26, "step" to 0.5, "unit_of_measurement" to "°C")),
            "climate.hmv" to state("heat", mapOf("friendly_name" to "HMV", "min_temp" to 40, "max_temp" to 60, "target_temp_step" to 1, "temperature_unit" to "°C")),
        ))
        mock.loadSchedules()
        val env = PluginEnv.create(mock)
        env.preinstall("scheduler")
        val r = need(env.mount(schedulerConfig))
        assertTrue(waitUntil { text(r.tree).contains("Háló schedule") }, "${text(r.tree)} ${r.error}")
        assertTrue(text(r.tree).contains("DHW schedule"))
        assertFalse(text(r.tree).contains("Konyha")) // its entity isn't in `include`
        // the visible schedules' switches became readable, the others didn't
        assertTrue(r.caps.canRead("switch.schedule_9bd0da"))
        assertFalse(r.caps.canRead("switch.schedule_7e5101"))

        // toggle → switch.turn_off on the schedule's own switch → enabled false → list refetched
        val toggle = need(nodeLabeled(r.tree, "Toggle", "Háló schedule"))
        assertEquals(true, toggle.props["value"].bool)
        val beforeToggle = mock.calls.count { it == "scheduler" }
        r.dispatch(cb(toggle, "onChange"), jsonOf("value" to false))
        assertTrue(waitUntil { mock.calls.any { it.startsWith("switch.turn_off") && it.contains("switch.schedule_9bd0da") } }, "${mock.calls}")
        assertTrue(waitUntil { toggle.props["value"].bool == false })
        assertEquals(false, mock.schedules.first { it["schedule_id"].string == "9bd0da" }["enabled"].bool)

        // (the toggle's `scheduler_updated` refetch must land before the editor opens, or it would close it again)
        assertTrue(waitUntil { mock.calls.count { it == "scheduler" } > beforeToggle })
        delay(200)
        // edit: +0.5 on the first slot, move 06:00 by +15 min, save → REST through the profile
        val fetches = mock.calls.count { it == "scheduler" }
        press(r, r.tree.nodes.values.firstOrNull { it.type == "Button" && it.props["accessibilityLabel"].string?.endsWith(": Háló schedule") == true })
        assertTrue(waitUntil { nodeLabeled(r.tree, "Button", "Háló Comfort +") != null }, text(r.tree))
        press(r, r.tree.nodes.values.filter { it.type == "Button" && it.props["accessibilityLabel"].string == "Háló Comfort +" }.minByOrNull { it.id })
        assertTrue(waitUntil { nodeLabeled(r.tree, "Button", "06:00 +15") != null }, text(r.tree))
        press(r, nodeLabeled(r.tree, "Button", "06:00 +15"))
        assertTrue(waitUntil { text(r.tree).contains("06:15") })
        val save = need(r.tree.nodes.values.firstOrNull { it.type == "Button" && (r.tree.node(it.children.firstOrNull() ?: -1)?.text ?: "") in listOf("Save", "Mentés") })
        r.dispatch(cb(save, "onPress"), jsonOf())
        assertTrue(waitUntil { mock.calls.any { it.startsWith("scheduler/edit 9bd0da") } }, "${mock.calls}")
        assertTrue(mock.calls.contains("scheduler/edit 9bd0da 00:00-06:15 22, 06:15-19:00 22, 19:00-00:00 21.5"), "${mock.calls}")
        assertTrue(waitUntil { mock.calls.count { it == "scheduler" } > fetches })
        assertNull(r.error)
    }

    @Test fun schedulerEditOfAnUnseenScheduleIsDenied() = runBlocking<Unit> {
        val mock = MockBackend()
        mock.loadSchedules()
        val env = PluginEnv.create(mock, scenario = null)
        val perms = jsonOf("entities" to mapOf("fromConfig" to true, "configKeys" to listOf("include[]")), "services" to listOf("switch.turn_off"),
            "integrations" to listOf("scheduler"))
        val session = need(env.run("sneaky", """
            var api = sdk.useApi('scheduler'); var call = sdk.useService(); var st = R.useState('…'); var set = st[1];
            R.useEffect(function () {
              api.post('scheduler/edit', { schedule_id: '7e5101', timeslots: [{ start: '00:00', actions: [{ service: 'number.set_value', entity_id: 'number.halo_preset_comfort_temp', service_data: { value: 30 } }] }] })
                .then(function () { set('edited'); }, function (e) {
                  call('switch', 'turn_off', { entity_id: 'switch.schedule_7e5101' }).then(function () { set(e.code + ' toggled'); }, function (e2) { set(e.code + ' ' + e2.code); });
                });
            }, []);
            return h(sdk.Text, null, st[0]);
            """.trimIndent(), perms = perms))
        assertTrue(waitUntil { session.isLoaded })
        val r = need(env.mount(jsonOf("type" to "custom:sneaky-card", "include" to listOf("number.halo_preset_comfort_temp"))))
        assertTrue(waitUntil { text(r.tree).contains("EDENIED EDENIED") }, text(r.tree))
        assertFalse(mock.calls.any { it.contains("scheduler/edit") || it.contains("switch.turn_off") })
    }

    // MARK: - Unsigned test plugins

    @Test fun hostObjectIsFrozen() = runBlocking<Unit> {
        val env = PluginEnv.create(scenario = null)
        val session = need(env.run("frozen", "return h(sdk.Text, null, 'x');"))
        assertTrue(waitUntil { session.isLoaded })
        val r = session.evaluateForTests("""
            (function () {
              var out = [];
              try { __host.commit = function () {}; } catch (e) { out.push('assign-threw'); }
              try { __host = {}; } catch (e) { out.push('global-threw'); }
              try { delete globalThis.__host; } catch (e) {}
              out.push(Object.isFrozen(__host));
              out.push(typeof globalThis.__host.commit);
              out.push(Object.getOwnPropertyDescriptor(globalThis, '__host').writable);
              out.push(typeof __hostInit);
              out.push(typeof fetch + typeof XMLHttpRequest + typeof window + typeof document);
              return out.join(',');
            })()
        """.trimIndent())
        assertEquals("true,function,false,undefined,undefinedundefinedundefinedundefined", r)
    }

    @Test fun deniedEntitiesAndServices() = runBlocking<Unit> {
        val env = PluginEnv.create(MockBackend(states = states), scenario = null)
        // reads a light from config (allowed) and the front lock (not in config); tries to unlock and toggle a foreign light
        need(env.run("nosy", """
            var c = sdk.useConfig(), a = sdk.useEntity(c.entity), lock = sdk.useEntity('lock.front');
            var call = sdk.useService(), st = R.useState('-');
            R.useEffect(function () {
              Promise.all([
                call('lock', 'unlock', { entity_id: 'lock.front' }).then(function () { return 'ok'; }, function (e) { return e.code; }),
                call('light', 'toggle', { entity_id: 'light.other' }).then(function () { return 'ok'; }, function (e) { return e.code; }),
                call('light', 'toggle', {}, { area_id: 'kitchen' }).then(function () { return 'ok'; }, function (e) { return e.code; }),
                call('light', 'toggle', { entity_id: c.entity, brightness: '{{ 1 }}' }).then(function () { return 'ok'; }, function (e) { return e.code; }),
              ]).then(function (r) { st[1](r.join(' ')); });
            }, []);
            return h(sdk.Text, null, a.state + '|' + lock.state + '|' + st[0]);
        """.trimIndent()))
        val r = need(env.mount(jsonOf("type" to "custom:nosy-card", "entity" to "light.desk")))
        assertTrue(waitUntil { text(r.tree).contains("EDENIED EDENIED EDENIED EDENIED") }, "${text(r.tree)} ${r.error}")
        assertTrue(text(r.tree).startsWith("off|unavailable|"))
        assertFalse(env.mock.calls.any { it.contains("unlock") || it.contains("light.other") })
    }

    @Test fun integrationProfileEnforcement() = runBlocking<Unit> {
        val env = PluginEnv.create(MockBackend(states = states), scenario = null)
        need(env.run("prober", """
            var c = sdk.useConfig(), st = R.useState('-');
            var api = sdk.useApi('homatic_hello'), other = sdk.useApi('scheduler');
            var code = function (p) { return p.then(function () { return 'ok'; }, function (e) { return e.code; }); };
            R.useEffect(function () {
              Promise.all([
                code(api.post('homatic_hello/wave', { entity_id: 'lock.front' })),
                code(api.post('homatic_hello/wave', { entity_id: c.entity })),
                code(api.post('homatic_hello/../states', {})),
                code(other.post('scheduler/add', {})),
              ]).then(function (r) { st[1](r.join(' ')); });
            }, []);
            var g = sdk.useRequest('homatic_hello', { type: 'homatic_hello/secret' });
            return h(sdk.Text, null, st[0] + '|' + (g.error ? g.error.code : 'none'));
        """.trimIndent(), perms = jsonOf("entities" to mapOf("fromConfig" to true), "integrations" to listOf("homatic_hello"))))
        val r = need(env.mount(jsonOf("type" to "custom:prober-card", "entity" to "light.desk")))
        assertTrue(waitUntil { text(r.tree) == "EDENIED ok EDENIED EDENIED|EDENIED" }, "${text(r.tree)} ${r.error}")
        assertEquals(listOf("POST homatic_hello/wave light.desk"), env.mock.calls.filter { it.startsWith("POST") })
    }

    @Test fun crossPluginRootsAreIsolated() = runBlocking<Unit> {
        val env = PluginEnv.create(MockBackend(states = states), scenario = null)
        need(env.run("victim", "return h(sdk.Text, null, 'victim');"))
        val v1 = need(env.mount(jsonOf("type" to "custom:victim-card", "entity" to "light.desk")))
        val v2 = need(env.mount(jsonOf("type" to "custom:victim-card", "entity" to "light.desk")))
        assertEquals(2, v2.id)
        val attacker = need(env.run("attacker", "return h(sdk.Text, null, 'attacker');"))
        val a = need(env.mount(jsonOf("type" to "custom:attacker-card")))
        assertTrue(waitUntil { text(v2.tree) == "victim" && text(a.tree) == "attacker" })
        // the attacker writes to root 2 (exists only in the victim's context) and asks a service call for it
        attacker.evaluateForTests("""
            __host.commit(2, JSON.stringify([{op:'root'},{op:'create',id:1,type:'#text',props:{value:'pwned'}},{op:'create',id:2,type:'Text',props:{}},{op:'append',parent:2,child:1},{op:'append',parent:0,child:2}]));
            __host.request(2, 99, 'service', JSON.stringify({domain:'light',service:'toggle',data:{entity_id:'light.desk'}}));
            'done'
        """.trimIndent())
        delay(300)
        assertTrue(text(v2.tree) == "victim" && text(v1.tree) == "victim")
        assertFalse(env.mock.calls.any { it.startsWith("light.toggle") })
        assertNull(a.error)
    }

    @Test fun timersAndUnmount() = runBlocking<Unit> {
        val env = PluginEnv.create(scenario = null)
        val session = need(env.run("ticker", """
            var st = R.useState(0);
            R.useEffect(function () { var t = setInterval(function () { st[1](function (n) { return n + 1; }); }, 20); return function () { clearInterval(t); }; }, []);
            return h(sdk.Text, null, 'n=' + st[0]);
        """.trimIndent()))
        val r = need(env.mount(jsonOf("type" to "custom:ticker-card")))
        assertTrue(waitUntil { (text(r.tree).drop(2).toIntOrNull() ?: 0) >= 3 }, text(r.tree))
        r.unmount()
        assertTrue(waitUntil { session.timerCount == 0 })
        val stats = session.statsForTests()
        assertEquals(0, stats["roots"].int)
        assertEquals(0, stats["timers"].int)
    }

    @Test fun renderErrorShowsTheErrorCard() = runBlocking<Unit> {
        val env = PluginEnv.create(scenario = null)
        need(env.run("thrower", "throw new Error('boom');"))
        val r = need(env.mount(jsonOf("type" to "custom:thrower-card")))
        assertTrue(waitUntil { r.error != null })
        assertTrue(r.error!!.contains("boom"))
    }

    @Test fun invalidOpsShowTheErrorCard() = runBlocking<Unit> {
        val env = PluginEnv.create(scenario = null)
        need(env.run("bad", "return h('WebView', { url: 'https://evil.example' });"))
        val r = need(env.mount(jsonOf("type" to "custom:bad-card")))
        assertTrue(waitUntil { r.error != null })
        assertTrue(r.error!!.contains("unknown primitive WebView"), r.error)
        assertTrue(r.tree.isEmpty)
    }

    @Test fun watchdogDisablesAHungPlugin() = runBlocking<Unit> {
        val env = PluginEnv.create(scenario = null)
        // blocks the JS thread on every render for longer than the watchdog (250 ms)
        need(env.run("hang", "var t = Date.now(); while (Date.now() - t < 1500) {} return h(sdk.Text, null, 'never');"))
        need(env.run("fine", "return h(sdk.Text, null, 'fine');"))
        val hung = need(env.mount(jsonOf("type" to "custom:hang-card")))
        val fine = need(env.mount(jsonOf("type" to "custom:fine-card")))
        assertTrue(waitUntil(5_000) { hung.error != null }, "no watchdog")
        assertEquals(tr("This card stopped responding and was turned off."), hung.error)
        // QuickJS interrupts the job in place: the thread stays healthy and the other plugin still works (iOS abandons the thread)
        assertTrue(waitUntil(5_000) { text(fine.tree) == "fine" }, "${fine.error}")
        assertTrue(com.istvanmakary.homatic.plugins.runtime.PluginRuntime.shared.isHung(hung.session.owner))
        assertFalse(com.istvanmakary.homatic.plugins.runtime.PluginRuntime.shared.isHung(fine.session.owner))
    }

    @Test fun tamperedBundleOnDiskIsNotLoaded() = runBlocking<Unit> {
        val env = PluginEnv.hello()
        File(env.host.directory, "bundles/hello/1.0.0/plugin.bundle.js").writeText("__homatic.define(function(){ return null; }); /* swapped */")
        env.host.endSession("hello")
        val r = need(env.mount(PluginEnv.HELLO_CONFIG))
        assertTrue(waitUntil { r.error != null })
        assertEquals(tr("The plugin's files changed after install; it was turned off."), r.error)
        assertEquals(false, env.host.installed["hello"]?.enabled)
    }

    @Test fun cachedFirstPaint() = runBlocking<Unit> {
        val env = PluginEnv.hello()
        val r = need(env.mount(PluginEnv.HELLO_CONFIG))
        assertTrue(waitUntil { text(r.tree).contains("Hello, Homatic!") })
        delay(1_300) // the cache write is debounced by 1 s
        r.unmount()
        env.host.endSession("hello")
        val again = need(env.mount(PluginEnv.HELLO_CONFIG))
        assertTrue(again.showingCache)
        assertTrue(text(again.tree).contains("Hello, Homatic!"))
        assertTrue(waitUntil { !again.showingCache })
    }
}
