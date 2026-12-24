package com.istvanmakary.homatic.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty

/**
 * The real WebSocket protocol, end to end against the public demo server (`demo-server/`), like `test/smoke.mjs`:
 * demo login → tokens → socket → subscribe_entities + every sync command → a service call seen by a second client →
 * REST (widgets) → revoke. Network: only with `-Dhomatic.live=1` (`./gradlew :core:test -Phomatic.live`).
 */
@Tag("live")
@EnabledIfSystemProperty(named = "homatic.live", matches = "1")
class DemoServerLiveTest {
    private fun store(auth: Credentials.Auth) = HAStore(HAConnection(Credentials(remoteURL = DemoServer.url, auth = auth)))

    @Test fun endToEnd() = runBlocking {
        val auth = HAAuth.demoLogin()
        assertTrue(auth is Credentials.Auth.OAuth)
        val a = store(auth)
        val b = store(auth)
        a.start(); b.start()
        withTimeout(20_000) {
            a.epoch.first { it > 0 }
            b.epoch.first { it > 0 }
        }
        assertEquals(HAConnection.Status.Connected, a.connection.status.value)
        assertEquals(HARoute.remote, a.connection.route.value)
        assertTrue(a.entityIDs.value.size > 20, "entities: ${a.entityIDs.value.size}")
        assertTrue(a.dashboards.value.isNotEmpty())
        assertNotNull(a.user.value.id)

        // A toggle on one socket arrives on the other.
        val light = a.entityIDs.value.first { it.startsWith("light.") }
        val before = b.entity(light).value.state
        a.perform("light", "toggle", light)
        withTimeout(10_000) { b.entity(light).flow.first { it.state != before } }
        a.perform("light", "toggle", light) // leave the demo as it was
        withTimeout(10_000) { b.entity(light).flow.first { it.state == before } }

        // Config + history over the socket.
        val cfg = a.dashboardConfig(a.dashboards.value.first().urlPath)
        assertTrue(cfg["views"].array.orEmpty().isNotEmpty())

        // REST like the widgets: same credentials, no socket.
        HAQuickClient.liveSource = null
        HAQuickClient.currentPath = { null }
        HAQuickClient.credentialStore = object : CredentialStore {
            override fun load() = a.credentials
            override fun save(c: Credentials) {}
            override fun clear() {}
        }
        val s = HAQuickClient.state(light)
        assertEquals(before, s?.state)

        a.connection.stop(); b.connection.signOut()
        delay(200)
    }
}
