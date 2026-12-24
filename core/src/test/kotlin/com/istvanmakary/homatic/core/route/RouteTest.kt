package com.istvanmakary.homatic.core.route

import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HARoute
import com.istvanmakary.homatic.core.NetworkPath
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit

/**
 * Port of `RouteTests.swift`: the route decision ([HARoute.decide] / [HARoute.pick]) is pure, the probe
 * ([HARoute.looksLikeHA]) runs against a MockWebServer.
 */
class RouteTest {
    private val local = "http://127.0.0.1:9".toHttpUrl() // nothing listens: refused at once
    private val remote = "https://x.ui.nabu.casa".toHttpUrl()
    private val token = Credentials.Auth.LongLived("t")
    private val wifi = NetworkPath(satisfied = true, wifi = true, ethernet = false, cellular = false)
    private val cellular = NetworkPath(satisfied = true, wifi = false, ethernet = false, cellular = true)

    private lateinit var server: MockWebServer

    @BeforeEach fun start() { server = MockWebServer().apply { start() } }
    @AfterEach fun stop() { server.close() }

    private fun pick(c: Credentials, path: NetworkPath? = null, failedAgoMs: Long? = null, ssid: String? = null, probe: Boolean = false) =
        runBlocking { HARoute.pick(c, path, failedAgoMs, currentSSID = { ssid }, probe = { probe }) }

    // MARK: decision

    @Test fun singleAddress() {
        assertEquals(remote to HARoute.remote, pick(Credentials(remoteURL = remote, auth = token)))
        assertEquals(local to HARoute.local, pick(Credentials(localURL = local, auth = token)))
        assertNull(pick(Credentials(auth = token)))
    }

    @Test fun recentLocalFailureGoesRemote() {
        val c = Credentials(localURL = local, remoteURL = remote, auth = token)
        assertEquals(remote to HARoute.remote, pick(c, failedAgoMs = 10_000, probe = true))
        // after the hold (60 s) it is tried again
        assertEquals(local to HARoute.local, pick(c, failedAgoMs = HARoute.LOCAL_FAILED_HOLD_MS, probe = true))
    }

    @Test fun homeWifiByName() {
        val c = Credentials(localURL = local, remoteURL = remote, homeSSIDs = listOf("Otthon"), auth = token)
        assertEquals(local to HARoute.local, pick(c, ssid = "Otthon"))
        assertEquals(remote to HARoute.remote, pick(c, ssid = "Kávézó", probe = true))
    }

    @Test fun unreadableNameFallsBackToTheProbe() {
        val c = Credentials(localURL = local, remoteURL = remote, homeSSIDs = listOf("Otthon"), auth = token)
        assertEquals(local to HARoute.local, pick(c, ssid = null, probe = true))
        assertEquals(remote to HARoute.remote, pick(c, ssid = null, probe = false))
    }

    @Test fun cellularGoesRemoteWithoutProbing() {
        val c = Credentials(localURL = local, remoteURL = remote, homeSSIDs = listOf("Otthon"), auth = token)
        assertEquals(remote to HARoute.remote, pick(c, path = cellular, ssid = "Otthon", probe = true))
        assertEquals(local to HARoute.local, pick(c, path = wifi, ssid = "Otthon"))
        // an unsatisfied path says nothing
        assertEquals(local to HARoute.local, pick(c, path = cellular.copy(satisfied = false), ssid = "Otthon"))
    }

    @Test fun vpnIsAlwaysLocal() {
        val c = Credentials(localURL = local, remoteURL = remote, viaVPN = true, auth = token)
        assertEquals(local to HARoute.local, pick(c, path = cellular, failedAgoMs = 1_000))
    }

    @Test fun noHomeNamesProbesTheLocalAddress() {
        val c = Credentials(localURL = local, remoteURL = remote, auth = token)
        assertEquals(local to HARoute.local, pick(c, ssid = "Whatever", probe = true))
        assertEquals(remote to HARoute.remote, pick(c, probe = false))
    }

    @Test fun defaultProbeIsTheRealOne() {
        val c = Credentials(localURL = local, remoteURL = remote, auth = token)
        assertEquals(remote to HARoute.remote, runBlocking { HARoute.pick(c, null) }) // :9 refuses
        val ok = Credentials(localURL = server.url("/"), remoteURL = remote, auth = token)
        server.enqueue(providers())
        assertEquals(ok.localURL!! to HARoute.local, runBlocking { HARoute.pick(ok, null) })
    }

    // MARK: probe

    private fun providers() = MockResponse.Builder().code(200).body("""{"providers":[{"name":"Home Assistant Local","id":null,"type":"homeassistant"}]}""").build()
    private fun probe(base: HttpUrl = server.url("/"), timeoutMs: Long = 2_500) = runBlocking { HARoute.looksLikeHA(base, timeoutMs) }

    @Test fun haProvidersAnswerIsHA() {
        server.enqueue(providers())
        assertTrue(probe())
        val r = server.takeRequest()
        assertEquals("/auth/providers", r.url.encodedPath)
        assertNull(r.headers["Authorization"]) // the token never goes to an unverified address
    }

    @Test fun unauthorizedIsNotHA() {
        server.enqueue(MockResponse.Builder().code(401).body("{}").build())
        assertFalse(probe())
    }

    @Test fun nonHAAnswersAreNotHA() {
        server.enqueue(MockResponse.Builder().code(200).body("<html>router login</html>").build())
        assertFalse(probe())
        server.enqueue(MockResponse.Builder().code(200).body("""{"providers":"nope"}""").build())
        assertFalse(probe())
        server.enqueue(MockResponse.Builder().code(200).body("""{"other":[]}""").build())
        assertFalse(probe())
        server.enqueue(MockResponse.Builder().code(404).build())
        assertFalse(probe())
    }

    @Test fun slowAnswerTimesOut() {
        server.enqueue(MockResponse.Builder().code(200).body("""{"providers":[]}""").headersDelay(3, TimeUnit.SECONDS).build())
        val t0 = System.nanoTime()
        assertFalse(probe(timeoutMs = 400))
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 2_000)
    }

    @Test fun refusedConnectionIsNotHA() {
        assertFalse(probe(local, timeoutMs = 1_000))
    }

    @Test fun redirectsToAnotherOriginAreNotFollowed() {
        val other = MockWebServer().apply { start() }
        try {
            other.enqueue(providers())
            server.enqueue(MockResponse.Builder().code(302).addHeader("Location", other.url("/auth/providers").toString()).build())
            assertFalse(probe())
            assertEquals(0, other.requestCount)
        } finally { other.close() }
    }

    @Test fun errorTitles() {
        assertTrue(HARoute.local.title != HARoute.remote.title)
    }
}
