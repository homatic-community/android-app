package com.istvanmakary.homatic.plugins

import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.lovelace.Actions
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.host.PluginHost
import com.istvanmakary.homatic.plugins.install.PluginMount
import com.istvanmakary.homatic.plugins.registry.RegistryChannel
import com.istvanmakary.homatic.plugins.render.PluginNode
import com.istvanmakary.homatic.plugins.render.PluginTree
import com.istvanmakary.homatic.plugins.runtime.PluginDashboard
import com.istvanmakary.homatic.plugins.runtime.PluginRoot
import com.istvanmakary.homatic.plugins.runtime.PluginRuntime
import com.istvanmakary.homatic.plugins.runtime.PluginSession
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.nio.file.Files
import java.time.Instant

/** The iOS test scheme's pinned clock (`HA_NOW`) and the registry clock the plugin tests use. */
val pinnedNow: Instant = Instant.parse("2026-12-01T09:41:00Z")
val registryNow: Instant = Instant.parse("2026-12-01T09:00:00Z")

/** Shared assets straight from the sibling iOS checkout (`homatic.fixtures` / `homatic.pluginResources`, set by Gradle). */
object Fixtures {
    val dir = File(System.getProperty("homatic.fixtures") ?: error("homatic.fixtures not set"))
    val plugins = File(dir, "plugins")
    val resources = File(System.getProperty("homatic.pluginResources") ?: error("homatic.pluginResources not set"))
    fun json(path: String): JSON = parseJson(File(plugins, path).readText())
    fun bytes(path: String): ByteArray = File(plugins, path).readBytes()
}

/** What every plugin test starts from: fixed clock, the debug channels' keys, no hung plugins left over. */
fun preparePluginTest() {
    Clock.pinned = pinnedNow
    RegistryChannel.debugChannels = true
    PluginRuntime.shared.resetForTests()
    // the iOS test scheme runs in an English UI with a 24-hour clock
    PluginRoot.localeProvider = { "en" to true }
}

/** Polls until [condition] holds or [timeoutMs] runs out; returns whether it held (iOS `waitUntil`). */
suspend fun waitUntil(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
    val end = System.nanoTime() + timeoutMs * 1_000_000
    while (!condition()) {
        if (System.nanoTime() > end) return false
        delay(5)
    }
    return true
}

/** A compressed `subscribe_entities` state. */
fun state(s: String, a: Map<String, Any?> = emptyMap()): JSON = JsonObject(mapOf("s" to JsonPrimitive(s), "a" to json(a)))

/** An offline store on `mock`, connected (iOS `connectedStore`). */
suspend fun connectedStore(mock: MockBackend): HAStore {
    val connection = HAConnection(Credentials(localURL = "http://mock.local".toHttpUrl(), auth = Credentials.Auth.LongLived("mock")))
    connection.mock = mock
    val store = HAStore(connection)
    store.start()
    waitUntil { store.epoch.value > 0 }
    return store
}

/** The dashboard a test card sits on: runs plugin actions through `Actions.resolve` like the app (toggles and service calls only). */
class TestDashboard(private val store: HAStore) : PluginDashboard {
    val performed = java.util.concurrent.CopyOnWriteArrayList<String>()

    override fun perform(action: JSON, defaultAction: String, entityID: String?, source: String?) {
        val r = Actions.resolve(action, defaultAction, entityID, source = source, existing = { store.existingEntity(it) })
        performed += r.plan::class.simpleName.orEmpty()
        when (val plan = r.plan) {
            is Actions.Plan.Toggle -> store.toggle(store.entity(plan.entityID).value, source)
            is Actions.Plan.CallService -> store.perform(plan.domain, plan.service, null, plan.data, source, plan.label)
            else -> {}
        }
    }
}

/** A store, its mock and its plugin host in a throwaway directory (what iOS reaches as `store.plugins`). */
class PluginEnv(val mock: MockBackend, val store: HAStore, val host: PluginHost, val dir: File) {
    suspend fun preinstall(vararg ids: String) = host.preinstall(ids.toList())

    /** The card root for `config` of an installed plugin, visible; null when the type isn't installed. */
    fun mount(config: JSON): PluginRoot? {
        val p = (host.status(config["type"].string ?: "") as? PluginHost.CardStatus.Installed)?.plugin ?: return null
        return host.mount(config, p)?.also { it.setVisible(true) }
    }

    fun run(id: String, body: String, prelude: String = "", perms: JSON? = null): PluginSession? =
        host.runForTests(manifest(id, perms ?: DEFAULT_PERMS), bundle(body, prelude))

    companion object {
        val DEFAULT_PERMS: JSON = jsonOf("entities" to mapOf("fromConfig" to true), "services" to listOf("light.toggle"))

        fun manifest(id: String, perms: JSON = DEFAULT_PERMS): JSON = jsonOf(
            "id" to id, "name" to id, "version" to "1.0.0", "description" to "test", "author" to mapOf("name" to "t"), "license" to "MIT",
            "source" to "https://x.y", "cardTypes" to listOf("custom:$id-card"), "sdk" to "^0.2.0", "permissions" to perms,
        )

        /** A plugin bundle written by hand against the runtime globals; `body` is the component's body (`h`, `sdk` in scope). */
        fun bundle(body: String, prelude: String = "") = """
            (function () {
              var h = __homatic.modules["react"].createElement;
              var R = __homatic.modules["react"];
              var sdk = __homatic.modules["@homatic/sdk"];
              $prelude
              __homatic.define(function Card() { $body });
            })();
        """.trimIndent()

        /** `MockBackend` + store + host; `scenario`: a signed registry (`fixtures/plugins/registry/<scenario>`). */
        suspend fun create(mock: MockBackend = MockBackend(), scenario: String? = "v1"): PluginEnv {
            if (scenario != null) mock.pluginRegistry = MockBackend.pluginRegistry(scenario)
            val store = connectedStore(mock)
            val dir = Files.createTempDirectory("plugin-test").toFile()
            val host = PluginHost(store, "mock", File(dir, "data"), File(dir, "cache"))
            host.registry.now = { registryNow }
            return PluginEnv(mock, store, host, dir)
        }

        suspend fun hello(): PluginEnv = create(MockBackend(states = HELLO_STATES)).also { it.preinstall("hello") }

        val HELLO_CONFIG: JSON = jsonOf("type" to "custom:homatic-hello-card", "name" to "Homatic", "sensor" to "sensor.temp", "light" to "light.desk")
        val HELLO_STATES: Map<String, JSON> = mapOf(
            "sensor.temp" to state("21.5", mapOf("friendly_name" to "Living room", "unit_of_measurement" to "°C")),
            "light.desk" to state("off", mapOf("friendly_name" to "Desk lamp")),
            "lock.front" to state("locked", mapOf("friendly_name" to "Front door")),
        )
    }
}

/** The rendered text of a tree (iOS `text(_:)`): text nodes joined, with `|` between non-text siblings. */
fun text(t: PluginTree): String {
    fun walk(id: Int): String {
        val n = t.node(id) ?: return ""
        if (n.type == "#text") return n.text
        return n.children.joinToString(if (n.type == "Text" || n.type == "Button") "" else "|") { walk(it) }
    }
    return t.root.joinToString("|") { walk(it) }
}

fun node(t: PluginTree, type: String, text: String? = null): PluginNode? =
    t.nodes.values.firstOrNull { n -> n.type == type && (text == null || n.children.mapNotNull { t.node(it)?.text }.joinToString("") == text) }

fun nodeLabeled(t: PluginTree, type: String, label: String): PluginNode? =
    t.nodes.values.firstOrNull { it.type == type && it.props["accessibilityLabel"].string == label }

/** The callback id of a node's `onPress` / `onChange` prop. */
fun cb(n: PluginNode, prop: String): Int = n.props[prop]!!["\$cb"]!!.let { (it as JsonPrimitive).content.toInt() }

fun JSON?.isTrue() = this.bool == true

internal fun JSON?.arr() = this.array.orEmpty()

/** `#require`: the value, or a test failure. */
fun <T : Any> need(x: T?, message: String = "expected a value"): T = x ?: org.junit.jupiter.api.Assertions.fail(message)
