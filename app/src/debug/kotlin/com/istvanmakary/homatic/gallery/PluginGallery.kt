package com.istvanmakary.homatic.gallery

import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.host.PluginHost
import com.istvanmakary.homatic.plugins.registry.RegistryEntry
import com.istvanmakary.homatic.plugins.runtime.PluginRuntime
import kotlinx.coroutines.delay

/**
 * The iOS `PluginStories` catalog's setup (HANative/Gallery/PluginStories.swift): which signed fixture registry the mock
 * serves is in the story's `kind.registry`; what each story installs, swaps and requests is here, by story id. The
 * SDK 0.2 primitive stories run unsigned story plugins (`runForTests`) whose component bodies are the iOS ones verbatim.
 */
object PluginGallery {
    private val helloConfig: JSON = jsonOf("type" to "custom:homatic-hello-card", "name" to "Homatic",
        "sensor" to "sensor.nappali_homerseklet", "light" to "light.nappali")

    private const val PREFIX = "kozossegi-bovitmeny-"

    private val defaultPerms: JSON = jsonOf("entities" to mapOf("fromConfig" to true))

    /** Manifest permissions / mount types of the primitive stories that differ from the default. */
    private class Spec(val perms: JSON = defaultPerms, val rowTypes: List<String> = emptyList(), val featureTypes: List<String> = emptyList())

    private val specs = mapOf(
        "story-data" to Spec(jsonOf("entities" to mapOf("fromConfig" to true, "configKeys" to listOf("entity", "weather", "calendar"),
            "sensitiveDomains" to listOf("calendar")), "history" to true)),
        "story-childrow" to Spec(rowTypes = listOf("custom:story-childrow-row")),
        "story-template" to Spec(jsonOf("entities" to mapOf("fromConfig" to true), "templates" to true)),
        "story-live" to Spec(jsonOf("entities" to mapOf("fromConfig" to true, "sensitiveDomains" to listOf("camera")))),
        "story-radar" to Spec(jsonOf("entities" to mapOf("fromConfig" to true), "weatherRadar" to true)),
        "story-mount" to Spec(rowTypes = listOf("custom:story-row"), featureTypes = listOf("custom:story-feature")),
    )

    private fun manifest(id: String, spec: Spec = Spec()): JSON = jsonOf(
        "id" to id, "name" to id, "version" to "1.0.0", "description" to "Story plugin", "author" to mapOf("name" to "Homatic"),
        "license" to "MIT", "source" to "https://homatic.app", "cardTypes" to listOf("custom:$id-card"), "sdk" to "^0.2.0",
        "permissions" to spec.perms, "rowTypes" to spec.rowTypes, "featureTypes" to spec.featureTypes,
    )

    private fun bundle(body: String) = """
        (function () {
          var h = __homatic.modules["react"].createElement;
          var R = __homatic.modules["react"];
          var sdk = __homatic.modules["@homatic/sdk"];
          __homatic.define(function Card() { $body });
        })();
    """.trimIndent()

    /** A consent request for permissions the signed fixtures don't have (history, domains, calendar, SDK 0.2 profiles). */
    private fun consentPreview(host: PluginHost) {
        val entry = jsonOf("id" to "story-sdk02", "version" to "1.0.0", "name" to "Otthon áttekintés", "description" to "Story plugin",
            "author" to mapOf("name" to "Homatic"), "license" to "MIT", "source" to "https://homatic.app",
            "cardTypes" to listOf("custom:story-sdk02-card"), "sdk" to "^0.2.0",
            "path" to "plugins/story-sdk02/1.0.0/plugin.tgz", "sha256" to "a".repeat(64), "size" to 1, "kid" to "story", "sig" to "story",
            "permissions" to mapOf("entities" to mapOf("fromConfig" to true, "sensitiveDomains" to listOf("calendar"),
                "domains" to listOf(mapOf("domain" to "sensor", "deviceClass" to "temperature"))),
                "history" to true, "services" to listOf("alarmo.arm"), "integrations" to listOf("alarmo")))
        val e = RegistryEntry(entry) ?: return
        host.requestConsent(e, listOf(jsonOf("type" to "custom:story-sdk02-card", "entity" to "sensor.nappali_homerseklet")))
    }

    /** The `templates` consent line (SDK 0.2.1) next to the entities it reads. */
    private fun templateConsentPreview(host: PluginHost) {
        val entry = jsonOf("id" to "story-tpl", "version" to "1.0.0", "name" to "Sablon sor", "description" to "Story plugin",
            "author" to mapOf("name" to "Homatic"), "license" to "MIT", "source" to "https://homatic.app",
            "cardTypes" to listOf("custom:story-tpl-card"), "sdk" to "^0.2.0",
            "path" to "plugins/story-tpl/1.0.0/plugin.tgz", "sha256" to "a".repeat(64), "size" to 1, "kid" to "story", "sig" to "story",
            "permissions" to mapOf("entities" to mapOf("fromConfig" to true), "templates" to true, "services" to listOf("light.toggle")))
        val e = RegistryEntry(entry) ?: return
        host.requestConsent(e, listOf(jsonOf("type" to "custom:story-tpl-card", "entity" to "light.nappali",
            "secondary" to "{{ states('sensor.nappali_homerseklet') }} °C")))
    }

    /** The `entities.prefixes` (SDK 0.2.3) and `entities.devices` (SDK 0.2.4) consent lines. */
    private fun deviceConsentPreview(host: PluginHost) {
        val entry = jsonOf("id" to "story-dev", "version" to "1.0.0", "name" to "Nyomtató", "description" to "Story plugin",
            "author" to mapOf("name" to "Homatic"), "license" to "MIT", "source" to "https://homatic.app",
            "cardTypes" to listOf("custom:story-dev-card"), "sdk" to "^0.2.4",
            "path" to "plugins/story-dev/1.0.0/plugin.tgz", "sha256" to "a".repeat(64), "size" to 1, "kid" to "story", "sig" to "story",
            "permissions" to mapOf("entities" to mapOf("prefixes" to mapOf("keys" to listOf("prefix"), "domains" to listOf("sensor", "switch")),
                "devices" to mapOf("keys" to listOf("printer"), "domains" to listOf("sensor", "button", "image"))),
                "services" to listOf("button.press", "bambu_lab.skip_objects")))
        val e = RegistryEntry(entry) ?: return
        host.requestConsent(e, listOf(jsonOf("type" to "custom:story-dev-card", "prefix" to "nappali", "printer" to "printer-device")))
    }

    /** Runs a story's setup on its connected store (installs, registry swaps, consent requests): iOS `Story.prepare`. */
    suspend fun prepare(story: Story, store: HAStore, host: PluginHost) {
        val mock = store.connection.mock as? MockBackend ?: return
        host.registry.now = { Clock.now() }
        if (story.kindType == "view") {
            if (mock.pluginsPreinstall != null) host.preinstallFixturePlugins()
            return
        }
        if (story.kindType != "plugin") return
        val key = story.id.removePrefix(PREFIX)
        val hello = "custom:homatic-hello-card"
        val helloDashboard = jsonOf("views" to listOf(mapOf("cards" to listOf(helloConfig))))
        when (key) {
            "hello-kartya" -> host.preinstall(listOf("hello"))
            "telepites-gomb", "lejart-lista", "ismeretlen-kartya" -> host.refresh(force = true)
            "serult-csomag" -> {
                host.refresh(force = true)
                (host.status(hello) as? PluginHost.CardStatus.Available)?.let { runCatching { host.install(it.entry, silent = false) } }
            }
            "visszavonva" -> {
                host.preinstall(listOf("hello"))
                mock.pluginRegistry = MockBackend.pluginRegistry("revoked")
                host.refresh(force = true)
            }
            "konfiguracios-hiba" -> host.runForTests(manifest("story-broken"), bundle("throw new Error('Set \\\"entity\\\" in the card config.');"))
            "lefagyott-bovitmeny" -> host.runForTests(manifest("story-hang"), bundle("for (;;) {}"))
            "hozzajarulas-sablonok" -> templateConsentPreview(host)
            "hozzajarulas-sdk-0-2-jogok" -> consentPreview(host)
            "hozzajarulas-eszkoz-es-elotag" -> deviceConsentPreview(host)
            "hozzajarulas-uj" -> {
                host.refresh(force = true)
                host.detect(helloDashboard)
            }
            "hozzajarulas-bovulo-frissites" -> {
                host.preinstall(listOf("hello"))
                mock.pluginRegistry = MockBackend.pluginRegistry("update")
                host.refresh(force = true)
                host.detect(helloDashboard)
            }
            "telepites-felugroban" -> {
                host.refresh(force = true)
                // The pop-up is up by now; the placeholder's Install button asks for consent over it.
                delay(700)
                (host.status(hello) as? PluginHost.CardStatus.Available)?.let { host.requestConsent(it.entry, listOf(helloConfig)) }
            }
            "beallitasok-telepitve" -> host.preinstall(listOf("hello"))
            // An entities card + a tile around the plugin's row / feature types (the story's own config is the stack).
            "entitassor-es-csempe-funkcio" -> host.runForTests(manifest("story-mount", specs.getValue("story-mount")), bundle(bodies.getValue("story-mount")))
            else -> {
                // SDK 0.2 primitive stories: `custom:<id>-card`.
                val id = story.config["type"].string?.removePrefix("custom:")?.removeSuffix("-card") ?: return
                val body = bodies[id] ?: return
                host.runForTests(manifest(id, specs[id] ?: Spec()), bundle(body))
            }
        }
    }

    /**
     * Whether the story has settled: the JS thread idle, every card root of the plugin sessions committed (or failed), the
     * consent request there for the consent screens. The screenshot waits for it (plugin rendering is async).
     */
    fun settled(story: Story, host: PluginHost): Boolean {
        if (!PluginRuntime.shared.isIdle) return false
        if (host.installing.value.isNotEmpty()) return false
        for (s in host.sessions.values) for (r in s.roots.values) if (r.error == null && r.tree.isEmpty) return false
        val screen = story.kind["screen"].string ?: "card"
        if ((screen == "consent" || screen.startsWith("popup")) && host.consent.value == null) return false
        return true
    }

    private val bodies = mapOf(
        "story-layout" to """
            var T = sdk.Text, I = sdk.Icon;
            return h(sdk.VStack, { spacing: 10, fillWidth: true },
              h(sdk.ZStack, { align: 'topLeading', height: 64, fillWidth: true, background: '#3366ff', backgroundOpacity: 0.25, cornerRadius: 12 },
                h(T, { size: 34, weight: 'bold', monospacedDigit: true, padding: 8 }, '21:45'),
                h(I, { name: 'mdi:weather-night', size: 28, color: 'accent', offsetX: 220, offsetY: 16 })),
              h(sdk.HStack, { spacing: 8 },
                h(I, { name: 'phu:bulb-group', size: 22, color: 'warning' }),
                h(I, { name: 'fapro:unknown-glyph', size: 22 }),
                h(T, { alignment: 'trailing', fillWidth: true, borderColor: 'error', borderWidth: 2, cornerRadius: 8, padding: 6 }, 'Jobbra igazítva')),
              h(sdk.ScrollView, { axis: 'horizontal', spacing: 8 },
                ['Nappali', 'Konyha', 'Háló', 'Fürdő', 'Dolgozó', 'Kert'].map(function (n) {
                  return h(T, { key: n, padding: 8, background: 'accent', cornerRadius: 10 }, n);
                })));
""".trimIndent(),
        "story-controls" to """
            var dis = sdk.useEntity(sdk.useConfig().entity).state === 'on';
            var s = { disabled: dis };
            return h(sdk.VStack, { spacing: 12, fillWidth: true },
              h(sdk.Slider, Object.assign({ value: 0.6, onChange: function () {}, onEnd: function () {} }, s)),
              h(sdk.Slider, Object.assign({ value: 200, min: 0, max: 360, trackStyle: 'hue', thickness: 14, onChange: function () {} }, s)),
              h(sdk.Slider, Object.assign({ value: 3000, min: 2000, max: 6500, step: 100, trackStyle: 'colorTemperature', thickness: 14 }, s)),
              h(sdk.Picker, Object.assign({ value: 'heat', style: 'segmented', onChange: function () {},
                options: [{ value: 'off', label: 'Ki' }, { value: 'heat', label: 'Fűtés' }, { value: 'auto', label: 'Auto' }] }, s)),
              h(sdk.HStack, { spacing: 8 },
                h(sdk.DatePicker, Object.assign({ mode: 'time', value: '06:30', onChange: function () {} }, s)),
                h(sdk.Picker, Object.assign({ value: 'b', onChange: function () {},
                  options: [{ value: 'a', label: 'Csendes' }, { value: 'b', label: 'Normál', icon: 'mdi:fan' }] }, s))),
              h(sdk.TextField, Object.assign({ value: '', placeholder: 'Riasztó kód', keyboard: 'pin', onSubmit: function () {} }, s)),
              h(sdk.Swipe, Object.assign({ onSwipe: function () {}, onPress: function () {}, accessibilityLabel: 'Touchpad', height: 70,
                  fillWidth: true, background: 'secondary', cornerRadius: 14 }, s),
                h(sdk.Text, { style: 'caption', padding: 8 }, 'Húzd vagy koppints')),
              h(sdk.Pressable, Object.assign({ onTapLocation: function () {}, onLongPress: function () {}, accessibilityLabel: 'Alaprajz' }, s),
                h(sdk.Text, { padding: 8, borderColor: 'accent', borderWidth: 1, cornerRadius: 8 }, 'Koppintható terület')));
""".trimIndent(),
        "story-graphics" to """
            var ring = sdk.arcPath(50, 50, 40, -120, 120);
            var y = Array.from({ length: 48 }, function (_, i) { return Math.round(20 + 4 * Math.sin(i / 6)) + (i === 20 ? null : 0); });
            y[20] = null;
            var bars = Array.from({ length: 12 }, function (_, i) { return (i * 7) % 10 + 1; });
            return h(sdk.VStack, { spacing: 12, fillWidth: true },
              h(sdk.HStack, { spacing: 12 },
                h(sdk.Progress, { kind: 'circular', value: 0.72, color: 'success', thickness: 6, width: 56, height: 56 }),
                h(sdk.Path, { d: ring, viewBox: '0 0 100 100', stroke: 'accent', strokeWidth: 8, lineCap: 'round', trimEnd: 0.65, width: 70, height: 70 }),
                h(sdk.Path, { d: 'M5 50 C 30 5, 70 95, 95 50', viewBox: '0 0 100 100', stroke: 'warning', strokeWidth: 3, dash: [6, 4], width: 90, height: 60 })),
              h(sdk.Progress, { value: 0.45, thickness: 10, segments: [{ from: 0, to: 0.6, color: 'success' }, { from: 0.6, to: 0.85, color: 'warning' }, { from: 0.85, to: 1, color: 'error' }] }),
              h(sdk.Chart, { series: [{ y: y, name: 'Hőmérséklet' }, { y: y.map(function (v) { return v === null ? null : v - 3; }), kind: 'step', color: '#ff8800' }],
                thresholds: [{ value: 22, color: 'error', label: 'cél' }], smooth: true, height: 130 }),
              h(sdk.Chart, { kind: 'bar', series: [{ y: bars, color: 'accent' }], axes: 'x', height: 90 }),
              h(sdk.Chart, { kind: 'heatStrip', series: [{ y: bars.map(function (v) { return v / 10; }) }],
                thresholds: [{ value: 0, color: 'success' }, { value: 0.5, color: 'warning' }, { value: 0.8, color: 'error' }], height: 24 }));
""".trimIndent(),
        "story-data" to """
            var c = sdk.useConfig();
            var hist = sdk.useHistory(c.entity, { start: Date.parse('2026-12-01T00:00:00Z'), end: Date.parse('2026-12-01T09:00:00Z'), maxPoints: 120 });
            var fc = sdk.useForecast(c.weather, 'daily');
            var cal = sdk.useCalendarEvents(c.calendar, { days: 7 });
            var pts = hist.data ? hist.data[c.entity] : [];
            return h(sdk.VStack, { spacing: 10, fillWidth: true },
              h(sdk.Chart, { kind: 'area', xKind: 'time', series: [{ x: pts.map(function (p) { return p.t; }), y: pts.map(function (p) { return p.v === undefined ? null : p.v; }) }], height: 110 }),
              h(sdk.HStack, { spacing: 10 }, (fc.forecast || []).slice(0, 5).map(function (f, i) {
                return h(sdk.VStack, { key: i, align: 'center', spacing: 2 },
                  h(sdk.Icon, { name: 'mdi:weather-' + (f.condition === 'partlycloudy' ? 'partly-cloudy' : f.condition), size: 18 }),
                  h(sdk.Text, { style: 'caption', monospacedDigit: true }, Math.round(f.temperature) + '°'));
              })),
              (cal.data || []).slice(0, 3).map(function (e, i) {
                return h(sdk.Text, { key: 'e' + i, style: 'caption', lineLimit: 1 }, (e.allDay ? 'Egész nap' : e.start.slice(11, 16)) + ' · ' + e.summary);
              }),
              (hist.error || cal.error || fc.error) ? h(sdk.Text, { color: 'error' }, 'Hiba') : null);
""".trimIndent(),
        "story-child" to """
            return h(sdk.VStack, { spacing: 8 }, h(sdk.Text, { style: 'headline' }, 'Saját konfigból'), h(sdk.ChildCard, { configPath: 'cards[0]' }),
              h(sdk.ChildCard, { configPath: 'cards[5]' }));
""".trimIndent(),
        "story-pager" to """
            var dis = sdk.useEntity(sdk.useConfig().entity).state === 'on';
            var a = R.useState(1), b = R.useState(0), c = R.useState(0), d = R.useState(0);
            function page(n, i) {
              return h(sdk.VStack, { key: n, fillWidth: true, height: 50 + (i % 2) * 30, padding: 10, cornerRadius: 12,
                background: ['accent', 'success', 'warning', 'error'][i % 4], backgroundOpacity: 0.3 }, h(sdk.Text, { style: 'headline' }, n));
            }
            var names = ['Nappali', 'Konyha', 'Háló', 'Fürdő'];
            function pager(st, extra) {
              return h(sdk.Pager, Object.assign({ index: st[0], onIndexChange: function (e) { st[1](e.index); }, fillWidth: true, disabled: dis }, extra),
                names.map(page));
            }
            return h(sdk.VStack, { spacing: 12, fillWidth: true },
              h(sdk.Text, { style: 'caption' }, 'Egy oldal, a 2. oldalon'), pager(a, {}),
              h(sdk.Text, { style: 'caption' }, 'Körhinta: 2 oldal, 8 pt köz'), pager(b, { pagesVisible: 2, spacing: 8 }),
              h(sdk.Text, { style: 'caption' }, 'Függőleges'), pager(c, { axis: 'vertical' }),
              h(sdk.Text, { style: 'caption' }, 'Körbeér (loop)'), pager(d, { loop: true }));
""".trimIndent(),
        "story-fill" to """
            var dis = sdk.useEntity(sdk.useConfig().entity).state === 'on';
            return h(sdk.HStack, { spacing: 12, fillWidth: true, align: 'bottom' },
              h(sdk.VStack, { spacing: 10, fillWidth: true },
                h(sdk.Slider, { value: 0.35, thumb: false, disabled: dis, onChange: function () {} }),
                h(sdk.Slider, { value: 0.7, thumb: false, thickness: 44, color: 'warning', disabled: dis, onChange: function () {} }),
                h(sdk.Slider, { value: 3000, min: 2000, max: 6500, thumb: false, thickness: 44, trackStyle: 'colorTemperature', disabled: dis })),
              h(sdk.Slider, { value: 0.6, thumb: false, orientation: 'vertical', thickness: 72, height: 150, color: 'accent', disabled: dis,
                onChange: function () {} }));
""".trimIndent(),
        "story-childrow" to """
            var c = sdk.useConfig();
            if (c.type === 'custom:story-childrow-row') return h(sdk.HStack, { spacing: 8 }, h(sdk.Icon, { name: 'mdi:puzzle', color: 'accent' }), h(sdk.Text, null, c.label));
            return h(sdk.VStack, { spacing: 4, fillWidth: true }, h(sdk.Text, { style: 'headline' }, 'Sorok a saját konfigból'),
              h(sdk.ChildCard, { configPath: 'entities[0]', as: 'row' }), h(sdk.ChildCard, { configPath: 'entities[1]', as: 'row' }),
              h(sdk.ChildCard, { configPath: 'entities[2]', as: 'row' }), h(sdk.ChildCard, { configPath: 'states["Not home"]', as: 'row' }),
              h(sdk.ChildCard, { configPath: 'entities[9]', as: 'row' }));
""".trimIndent(),
        "story-dial" to """
            var v = R.useState(0.62), set = v[1], val = v[0];
            var onDrag = function (p) {
              var a = Math.atan2(p.y - 0.5, p.x - 0.5) * 180 / Math.PI + 90;
              if (a > 180) a -= 360;
              set(Math.max(0, Math.min(1, (a + 135) / 270)));
            };
            return h(sdk.HStack, { spacing: 16 },
              h(sdk.Pressable, { onDragLocation: onDrag, onPressStart: function () {}, onPressEnd: function () {}, accessibilityLabel: 'Tárcsa',
                  width: 120, height: 120 },
                h(sdk.ZStack, { width: 120, height: 120 },
                  h(sdk.Path, { d: sdk.arcPath(50, 50, 42, -135, 135), viewBox: '0 0 100 100', stroke: 'secondary', strokeWidth: 10, lineCap: 'round', width: 120, height: 120 }),
                  h(sdk.Path, { d: sdk.arcPath(50, 50, 42, -135, 135), viewBox: '0 0 100 100', stroke: 'accent', strokeWidth: 10, lineCap: 'round', trimEnd: val, width: 120, height: 120 }),
                  h(sdk.Text, { size: 24, weight: 'bold', monospacedDigit: true }, Math.round(val * 100) + '%'))),
              h(sdk.Text, { style: 'caption', color: 'secondary' }, 'Húzd körbe'));
""".trimIndent(),
        "story-template" to """
            var a = sdk.useTemplate('secondary'), b = sdk.useTemplate('plain'), c = sdk.useTemplate('nincs'), u = sdk.useUserMatch('users');
            var f = function (t) { return t.error ? t.error.code : t.result === undefined ? '…' : t.result; };
            return h(sdk.VStack, { spacing: 4, fillWidth: true },
              h(sdk.Text, { style: 'headline' }, f(a)), h(sdk.Text, null, f(b)), h(sdk.Text, { color: 'error' }, f(c)),
              h(sdk.Text, { style: 'caption' }, u.data ? 'Felhasználó: ' + u.data.match + (u.data.isAdmin ? ' (admin)' : '') : '…'));
""".trimIndent(),
        "story-image" to """
            return h(sdk.VStack, { spacing: 6 }, h(sdk.Image, { path: '/local/kert.jpg', contentMode: 'fill', height: 120, fillWidth: true, cornerRadius: 12 }),
              h(sdk.Image, { entity: 'camera.nincs_engedely', height: 40, width: 70 }));
""".trimIndent(),
        "story-live" to """
            return h(sdk.ZStack, { align: 'bottomLeading' },
              h(sdk.Image, { entity: sdk.useConfig().entity, live: true, contentMode: 'fill', fillWidth: true, height: 190, cornerRadius: 12, background: '#000000', backgroundOpacity: 1 }),
              h(sdk.Text, { size: 12, weight: 'semibold', color: '#ffffff', padding: 8 }, 'Bejárat'));
""".trimIndent(),
        "story-radar" to """
            return h(sdk.RadarMap, { zoom: 8, homeMarker: true, showZoom: true, showRecenter: true, showRange: true, fillWidth: true, height: 260, cornerRadius: 12,
              markers: [{ latitude: 47.53, longitude: 19.2, icon: 'mdi:car', color: 'warning', label: 'Autó' }] });
""".trimIndent(),
        "story-noradar" to """
            return h(sdk.RadarMap, { latitude: 47.5, longitude: 19.04, fillWidth: true, height: 120, cornerRadius: 12 });
""".trimIndent(),
        "story-mount" to """
            var c = sdk.useConfig(), e = sdk.useEntity(c.entity);
            return c.type === 'custom:story-row'
              ? h(sdk.HStack, { spacing: 8 }, h(sdk.Icon, { name: 'mdi:puzzle', color: 'accent' }), h(sdk.Text, null, c.label))
              : h(sdk.Progress, { value: (e.attributes.brightness || 0) / 255, color: 'on', thickness: 8 });
""".trimIndent(),
    )
}
