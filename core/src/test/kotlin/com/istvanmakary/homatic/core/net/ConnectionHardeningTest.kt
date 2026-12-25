package com.istvanmakary.homatic.core.net

import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.CredentialStore
import com.istvanmakary.homatic.core.HAError
import com.istvanmakary.homatic.core.HAQuickClient
import com.istvanmakary.homatic.core.NetworkPath
import com.istvanmakary.homatic.core.Telemetry
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Quick-client route cache (iOS HAQuickClient) and the log wording of errors (no ip:port, no URLs). */
class ConnectionHardeningTest {
    private var providers = 0
    private lateinit var server: MockWebServer

    private fun start() {
        server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/auth/providers" -> { providers++; MockResponse.Builder().code(200).body("""{"providers":[]}""").build() }
                    else -> MockResponse.Builder().code(500).body("""{"message":"x"}""").build()
                }
            }
            start()
        }
        HAQuickClient.liveSource = null
        HAQuickClient.currentPath = { NetworkPath(satisfied = true, wifi = true, ethernet = false, cellular = false) }
        HAQuickClient.currentSSID = null
        val creds = Credentials(localURL = server.url("/"), remoteURL = server.url("/remote/"), auth = Credentials.Auth.LongLived("tok"))
        HAQuickClient.credentialStore = object : CredentialStore {
            override fun load() = creds
            override fun save(c: Credentials) {}
            override fun clear() {}
        }
    }

    @AfterEach fun stop() { if (::server.isInitialized) server.close();HAQuickClient.credentialStore = null }

    @Test fun aNon401FailureForgetsTheCachedRoute() = runBlocking {
        start()
        assertThrows<HAQuickClient.Failure.Http> { runBlocking { HAQuickClient.state("light.l") } }
        assertThrows<HAQuickClient.Failure.Http> { runBlocking { HAQuickClient.state("light.l") } }
        assertEquals(2, providers) // the route was picked again, not served from the 15 s cache
    }

    @Test fun logLinesCarryTheKindAndHostOnly() {
        val io = java.io.IOException("failed to connect to /192.168.1.7:8123 (port 8123) from /10.0.0.2:41234")
        val line = Telemetry.describe(io, "ha.local")
        assertEquals("io (ha.local)", line)
        assertFalse(line.contains("192.168"))
        assertEquals("dns (ha.local)", Telemetry.describe(java.net.UnknownHostException("https://ha.local/x: no address"), "ha.local"))
        assertEquals(HAError.Timeout().message, Telemetry.describe(HAError.Timeout(), "ha.local"))
    }

    @Test fun countBuckets() {
        assertEquals(listOf("0", "1-9", "1-9", "10-99", "100-499", "500-999", "1000+"), listOf(0, 1, 9, 10, 100, 500, 1000).map(Telemetry::bucket))
    }
}
