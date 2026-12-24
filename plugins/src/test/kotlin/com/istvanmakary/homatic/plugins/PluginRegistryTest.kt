package com.istvanmakary.homatic.plugins

import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.lovelace.DashboardCompatibility
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.capabilities.SemVer
import com.istvanmakary.homatic.plugins.host.PluginHost
import com.istvanmakary.homatic.plugins.install.PluginInstaller
import com.istvanmakary.homatic.plugins.install.TarGzReader
import com.istvanmakary.homatic.plugins.registry.Canonical
import com.istvanmakary.homatic.plugins.registry.Ed25519
import com.istvanmakary.homatic.plugins.registry.JdkEd25519
import com.istvanmakary.homatic.plugins.registry.PluginSignature
import com.istvanmakary.homatic.plugins.registry.PureEd25519
import com.istvanmakary.homatic.plugins.registry.RegistryChannel
import com.istvanmakary.homatic.plugins.registry.RegistryClient
import com.istvanmakary.homatic.plugins.registry.RegistryError
import com.istvanmakary.homatic.plugins.registry.RegistryIndex
import com.istvanmakary.homatic.plugins.registry.RegistryVerifier
import com.istvanmakary.homatic.plugins.registry.TrustedKeys
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.File
import java.util.Base64

/** The signed byte format and the registry / archive rules, against homatic-plugins' test vectors (iOS `PluginRegistryTests`). */
class PluginRegistryTest {
    @BeforeEach fun setUp() = preparePluginTest()

    private val now = registryNow

    @Test fun canonicalJSONMatchesNode() {
        for (c in Fixtures.json("signatures.json")["canonical"].array.orEmpty()) assertEquals(c["canonical"].string, Canonical.encode(c["value"]!!))
        assertThrows<Canonical.NotCanonicalizable> { Canonical.encode(jsonOf("a" to 1.5)) }
    }

    @Test fun signatureVectors() {
        val keys = TrustedKeys.keys(RegistryChannel.test)
        val sigs = Fixtures.json("signatures.json")["signatures"].array.orEmpty()
        assertEquals(4, sigs.size)
        for (s in sigs) {
            val p = s["payload"]!!
            val payload = PluginSignature.artifactPayload(p["id"].string!!, p["version"].string!!, p["sha256"].string!!, p["size"].int!!, p["kid"].string!!)
            assertEquals(s["canonical"].string, payload.decodeToString())
            val ok = keys[s["kid"].string!!]?.let { PluginSignature.verify(payload, s["signature"].string!!, it) } ?: false
            assertEquals(s["valid"].bool, ok, s["name"].string ?: "")
            // the pure-Kotlin verifier (devices without a platform Ed25519) agrees on every vector
            val sig = Base64.getDecoder().decode(s["signature"].string!!)
            keys[s["kid"].string!!]?.let { assertEquals(s["valid"].bool, PureEd25519.verify(it, payload, sig), "pure: ${s["name"].string}") }
        }
    }

    /** RFC 8032 §7.1 tests 1 and 2, plus tampering. */
    @Test fun pureEd25519MatchesTheRFCVectors() {
        fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val vectors = listOf(
            Triple("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a", "",
                "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"),
            Triple("3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c", "72",
                "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00"),
        )
        for ((pub, msg, sig) in vectors) {
            assertTrue(PureEd25519.verify(hex(pub), hex(msg), hex(sig)), "pure $pub")
            if (JdkEd25519.isAvailable) assertTrue(JdkEd25519.verify(hex(pub), hex(msg), hex(sig)), "jdk $pub")
        }
        val (pub, msg, sig) = vectors[1]
        val bad = hex(sig).also { it[10] = (it[10].toInt() xor 1).toByte() }
        assertFalse(PureEd25519.verify(hex(pub), hex(msg), bad))
        assertFalse(PureEd25519.verify(hex(pub), hex("73"), hex(sig)))
        assertFalse(PureEd25519.verify(hex(pub), hex(msg), hex(sig).copyOf(63)))
        // S >= L is rejected (malleability)
        val s = hex(sig).also { for (i in 32 until 64) it[i] = 0xFF.toByte() }
        assertFalse(PureEd25519.verify(hex(pub), hex(msg), s))
        assertTrue(Ed25519.verifier === JdkEd25519 || Ed25519.verifier === PureEd25519)
    }

    @Test fun indexScenarios() {
        fun verify(dir: String, min: Int? = null): RegistryIndex =
            RegistryVerifier.verifyIndex(Fixtures.bytes("registry/$dir/index.json"), Fixtures.bytes("registry/$dir/index.json.sig"), RegistryChannel.test, now, min)
        assertEquals(2, verify("v1").sequence)
        assertEquals(listOf("1.0.0", "1.1.0"), verify("update").plugins["hello"]?.map { it.version.toString() })
        assertEquals(listOf("1.0.0", "1.1.0"), verify("revoked").revoked.map { it.version })
        assertThrows<RegistryError.Rollback> { verify("rollback", 2) }
        assertThrows<RegistryError.Expired> { verify("expired") }
        assertThrows<RegistryError.UnknownKid> { verify("unknown-kid") }
        assertThrows<RegistryError.BadSignature> { verify("bad-signature") }
        // a key verifies only its own channel
        assertThrows<RegistryError.UnknownKid> {
            RegistryVerifier.verifyIndex(Fixtures.bytes("registry/v1/index.json"), Fixtures.bytes("registry/v1/index.json.sig"), RegistryChannel.prod, now, null)
        }
    }

    @Test fun artifactChecks() {
        val idx = RegistryVerifier.verifyIndex(Fixtures.bytes("registry/v1/index.json"), Fixtures.bytes("registry/v1/index.json.sig"), RegistryChannel.test, now, null)
        val e = idx.plugins["hello"]!![0]
        val files = PluginInstaller.verify(Fixtures.bytes("registry/v1/" + e.path), e, RegistryChannel.test)
        assertEquals(listOf("manifest.json", "plugin.bundle.js"), files.keys.sorted())
        assertThrows<PluginInstaller.Failure.ShaMismatch> { PluginInstaller.verify(Fixtures.bytes("registry/tampered-artifact/" + e.path), e, RegistryChannel.test) }
        assertThrows<PluginInstaller.Failure.SizeMismatch> { PluginInstaller.verify(Fixtures.bytes("registry/update/plugins/hello/1.1.0/plugin.tgz"), e, RegistryChannel.test) }
    }

    @Test fun archiveVectors() {
        for (c in Fixtures.json("archives/cases.json")["cases"].array.orEmpty()) {
            val file = c["file"].string!!
            val expect = c["expect"].string!!
            val d = Fixtures.bytes("archives/$file")
            try {
                TarGzReader.read(d)
                assertEquals("ok", expect, "$file was accepted")
            } catch (e: TarGzReader.Error) {
                assertEquals(expect, e.failure.name, "$file: ${e.failure}")
            }
        }
    }

    @Test fun releaseBuildsTrustOnlyProdKeys() {
        assertTrue(TrustedKeys.prod.all { it.channel == RegistryChannel.prod && it.kid.startsWith("prod-") })
        // the prod channel never accepts staging / test keys, even in a debug build
        assertEquals(TrustedKeys.prod.map { it.kid }.toSet(), TrustedKeys.keys(RegistryChannel.prod).keys)
        assertNull(TrustedKeys.keys(RegistryChannel.prod)["test-d42ad4fd441d"])
        assertTrue(!com.istvanmakary.homatic.plugins.capabilities.IntegrationProfiles.hello.debugOnly &&
            com.istvanmakary.homatic.plugins.capabilities.IntegrationProfiles.all["homatic_hello"] != null)
        // a release build (debugChannels off) trusts the prod keys only
        RegistryChannel.debugChannels = false
        try {
            assertTrue(TrustedKeys.keys(RegistryChannel.test).isEmpty() && TrustedKeys.keys(RegistryChannel.staging).isEmpty())
            assertEquals(listOf(RegistryChannel.prod), RegistryChannel.available)
        } finally { RegistryChannel.debugChannels = true }
    }
}

/** Install, update, consent and revocation against the mock registry (iOS `PluginInstallTests`). */
class PluginInstallTest {
    @BeforeEach fun setUp() = preparePluginTest()

    private suspend fun store(scenario: String, states: Map<String, JSON> = emptyMap()): PluginEnv = PluginEnv.create(MockBackend(states = states), scenario)

    @Test fun installsFromTheSignedRegistry() = runBlocking<Unit> {
        val env = store("v1")
        val h = env.host
        h.refresh()
        assertEquals(RegistryClient.Status.Fresh, h.registry.status)
        val e = (h.status("custom:homatic-hello-card") as? PluginHost.CardStatus.Available)?.entry ?: org.junit.jupiter.api.fail("not offered")
        h.install(e, silent = false)
        val p = (h.status("custom:homatic-hello-card") as? PluginHost.CardStatus.Installed)?.plugin ?: org.junit.jupiter.api.fail("not installed")
        assertEquals("1.0.0", p.version.toString())
        assertTrue(jsonEquals(e.permissions, p.granted))
        assertEquals(mapOf("homatic_hello" to 1), p.profileVersions)
    }

    @Test fun tamperedArtifactIsRefused() = runBlocking<Unit> {
        val env = store("tampered-artifact")
        env.host.refresh()
        val e = (env.host.status("custom:homatic-hello-card") as? PluginHost.CardStatus.Available)?.entry ?: org.junit.jupiter.api.fail("not offered")
        assertThrows<PluginInstaller.Failure.ShaMismatch> { runBlocking { env.host.install(e, silent = false) } }
        assertTrue(env.host.installed.isEmpty())
    }

    @Test fun expandedUpdateWaitsForConsentAndRevocationDisables() = runBlocking<Unit> {
        val env = store("v1")
        val h = env.host
        h.preinstall(listOf("hello"))
        assertEquals("1.0.0", h.installed["hello"]?.version?.toString())
        // 1.1.0 adds light.turn_off: it waits, 1.0.0 keeps running
        env.mock.pluginRegistry = MockBackend.pluginRegistry("update")
        h.refresh(force = true)
        assertEquals("1.0.0", h.installed["hello"]?.version?.toString())
        assertEquals("1.1.0", h.pendingUpdates.value["hello"]?.version?.toString())
        h.detect(jsonOf("views" to listOf(mapOf("cards" to listOf(mapOf("type" to "custom:homatic-hello-card", "light" to "light.a"))))))
        assertEquals(PluginHost.ConsentRequest.Kind.Update(SemVer("1.0.0")!!), h.consent.value?.kind)
        h.accept(h.consent.value!!)
        assertEquals("1.1.0", h.installed["hello"]?.version?.toString())
        assertTrue(jsonEquals(json(listOf("light.toggle", "light.turn_off")), h.installed["hello"]?.granted["services"]))
        // revoked: off at once, with the reason, and remembered even if the index goes back
        env.mock.pluginRegistry = MockBackend.pluginRegistry("revoked")
        h.refresh(force = true)
        val blocked = h.status("custom:homatic-hello-card") as? PluginHost.CardStatus.Blocked ?: org.junit.jupiter.api.fail("still running")
        assertTrue(blocked.reason.contains("Test revocation"))
        env.mock.pluginRegistry = MockBackend.pluginRegistry("update")
        h.refresh(force = true)
        assertEquals(RegistryClient.Status.Stale("rejected"), h.registry.status) // sequence 3 < 4: rollback
        assertNotNull(h.registry.revocation("hello", SemVer("1.1.0")!!))
    }

    @Test fun silentUpdateWithinGrantedPermissions() = runBlocking<Unit> {
        val env = store("v1")
        val h = env.host
        h.preinstall(listOf("hello"))
        // pretend the user once granted more than 1.1.0 needs
        val p = h.installed["hello"]!!.copy(granted = jsonOf("entities" to mapOf("fromConfig" to true, "configKeys" to listOf("sensor", "light")),
            "services" to listOf("light.toggle", "light.turn_off"), "storage" to 4096, "integrations" to listOf("homatic_hello")))
        h.setInstalledForTests(p)
        env.mock.pluginRegistry = MockBackend.pluginRegistry("update")
        h.refresh(force = true)
        assertEquals("1.1.0", h.installed["hello"]?.version?.toString())
        assertTrue(h.pendingUpdates.value.isEmpty())
    }

    @Test fun skipIsRememberedPerVersion() = runBlocking<Unit> {
        val env = store("v1")
        val h = env.host
        h.refresh()
        val dash = jsonOf("views" to listOf(mapOf("cards" to listOf(mapOf("type" to "custom:homatic-hello-card", "light" to "light.a")))))
        h.detect(dash)
        assertEquals("hello@1.0.0", h.consent.value?.entry?.key)
        assertEquals(1, h.consent.value?.cards?.size)
        h.skip(h.consent.value!!)
        h.detect(dash)
        assertNull(h.consent.value)
    }

    @Test fun expiredIndexAllowsNoInstalls() = runBlocking<Unit> {
        val env = store("expired")
        env.host.refresh()
        assertEquals(RegistryClient.Status.Stale("expired"), env.host.registry.status)
        assertFalse(env.host.registry.canInstall)
        assertEquals(PluginHost.CardStatus.Unsupported, env.host.status("custom:homatic-hello-card"))
    }

    @Test fun compatibilityStatuses() = runBlocking<Unit> {
        val env = store("v1")
        val h = env.host
        h.nativeCardTypes = { setOf("tile") }
        h.refresh()
        val dash = jsonOf("views" to listOf(mapOf("cards" to listOf(mapOf("type" to "tile", "entity" to "light.a"), mapOf("type" to "custom:homatic-hello-card"), mapOf("type" to "custom:nope")))))
        var r = DashboardCompatibility.report(dash, setOf("tile")) { h.status(it).compatibility }
        assertEquals(mapOf("custom:homatic-hello-card" to 1), r.viaPlugin)
        assertEquals(mapOf("custom:nope" to 1), r.unsupported)
        assertEquals(66, r.percent)
        h.preinstall(listOf("hello"))
        r = DashboardCompatibility.report(dash, setOf("tile")) { h.status(it).compatibility }
        assertEquals(mapOf("custom:homatic-hello-card" to 1), r.plugins)
        assertEquals(mapOf("custom:nope" to 1), r.unsupported)
        assertEquals(66, r.percent)
    }

    @Test fun removeClearsEverything() = runBlocking<Unit> {
        val env = store("v1")
        val h = env.host
        h.preinstall(listOf("hello"))
        runCatching { h.session("hello")?.storage?.set("x", json(1)) }
        h.remove("hello")
        assertTrue(h.installed.isEmpty())
        assertFalse(File(h.directory, "bundles/hello").exists())
        assertFalse(File(h.directory, "storage/hello").exists())
    }

    @Test fun consentIsPerServer() = runBlocking<Unit> {
        val a = store("v1")
        val b = store("v1")
        a.host.preinstall(listOf("hello"))
        b.host.refresh()
        assertNotNull(a.host.installed["hello"])
        assertNull(b.host.installed["hello"])
        assertTrue(a.host.directory != b.host.directory)
        assertTrue(PluginHost.serverKey(Credentials(localURL = "http://a.local:8123".toHttpUrl(), auth = Credentials.Auth.LongLived("x")))
            != PluginHost.serverKey(Credentials(localURL = "http://b.local:8123".toHttpUrl(), auth = Credentials.Auth.LongLived("x"))))
    }

    /** A registry the index of which was verified once keeps working from its cache (the client rebuilt on the same directory). */
    @Test fun registryClientKeepsTheLastGoodIndexAndRevocations() = runBlocking<Unit> {
        val env = store("revoked")
        env.host.refresh()
        assertNotNull(env.host.registry.revocation("hello", SemVer("1.1.0")!!))
        val again = RegistryClient(RegistryChannel.test, env.host.registry.transport, File(env.host.directory, "registry")).also { it.now = { registryNow } }
        assertEquals(RegistryClient.Status.Fresh, again.status)
        assertNotNull(again.revocation("hello", SemVer("1.1.0")!!))
        assertNotNull(again.index)
    }
}

/** Sign-out: installed plugins, their state and cached trees go for every server; the public index stays (iOS `PluginWipeTests`). */
class PluginWipeTest {
    @BeforeEach fun setUp() = preparePluginTest()

    @Test fun wipeAllRemovesEverythingButTheIndex() = runBlocking<Unit> {
        val root = java.nio.file.Files.createTempDirectory("plugin-wipe").toFile()
        try {
            val plugins = File(root, "support/Plugins")
            val caches = File(root, "caches/PluginTrees")
            val mock = MockBackend(states = emptyMap())
            mock.pluginRegistry = MockBackend.pluginRegistry("v1")
            val s = connectedStore(mock)
            val host = PluginHost(s, "server-a", File(plugins, "server-a"), File(caches, "server-a"))
            host.registry.now = { registryNow }
            host.preinstall(listOf("hello"))
            assertNotNull(host.installed["hello"])
            host.runForTests(WIPE_MANIFEST, WIPE_BUNDLE)
            assertNotNull(host.session("wipe-test"))
            File(plugins, "registry-prod").mkdirs()
            File(plugins, "registry-prod/index.json").writeText("{}")
            File(plugins, "server-b/storage").mkdirs()
            File(caches, "server-a").mkdirs()
            File(caches, "server-a/tree.json").writeText("{}")
            assertTrue(File(plugins, "server-a/installed.json").exists())

            host.endAllSessions()
            PluginHost.wipeAll(plugins, caches)

            assertNull(host.session("wipe-test"))
            assertEquals(listOf("registry-prod"), plugins.list()!!.toList())
            assertTrue(File(plugins, "registry-prod/index.json").exists())
            assertFalse(caches.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    private companion object {
        val WIPE_MANIFEST: JSON = jsonOf("id" to "wipe-test", "name" to "wipe-test", "version" to "1.0.0", "description" to "Test plugin", "author" to mapOf("name" to "Homatic"),
            "license" to "MIT", "source" to "https://homatic.app", "cardTypes" to listOf("custom:wipe-test-card"), "sdk" to "^0.2.0",
            "permissions" to mapOf("entities" to mapOf("fromConfig" to true)))
        const val WIPE_BUNDLE = """
            (function () {
              var h = __homatic.modules["react"].createElement;
              __homatic.define(function Card() { return h("Text", null, "hi"); });
            })();
        """
    }
}
