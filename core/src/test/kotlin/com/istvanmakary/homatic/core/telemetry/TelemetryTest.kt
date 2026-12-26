package com.istvanmakary.homatic.core.telemetry

import com.istvanmakary.homatic.core.HAError
import com.istvanmakary.homatic.core.Telemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

/** `TelemetryTests.swift` (error kinds, card types) + the shaping the iOS SDK does for us (body, batching). */
class TelemetryTest {
    @Test fun errorKinds() {
        assertEquals("timeout", Telemetry.kind(HAError.Timeout()))
        // Network errors as the URLError code iOS reports for the same failure (one dashboard for both).
        assertEquals("url.-1001", Telemetry.kind(java.net.SocketTimeoutException("10.0.0.2")))
        assertEquals("url.-1003", Telemetry.kind(java.net.UnknownHostException("secret.example.org")))
        assertEquals("url.-1004", Telemetry.kind(java.net.ConnectException("10.0.0.2")))
        assertEquals("url.-1200", Telemetry.kind(javax.net.ssl.SSLHandshakeException("10.0.0.2")))
        assertEquals("url.-1005", Telemetry.kind(java.io.IOException("10.0.0.2")))
        // The app's own errors: their type name like a Swift error enum, never their text; foreign ones "other".
        assertEquals("Failure", Telemetry.kind(com.istvanmakary.homatic.core.HAAuth.Failure.Revoked()))
        assertEquals("unsupportedStrategy", Telemetry.kind(com.istvanmakary.homatic.core.lovelace.DashboardStrategy.Unsupported("x")))
        assertEquals("other", Telemetry.kind(IllegalStateException("http://10.0.0.2:8123")))
        // Log lines keep the readable words.
        assertEquals("timeout (h)", Telemetry.describe(java.net.SocketTimeoutException("10.0.0.2"), "h"))
    }

    @Test fun cardTypes() {
        assertEquals("distribution", Telemetry.cardType("distribution"))
        assertEquals("custom:advanced-camera-card", Telemetry.cardType("custom:advanced-camera-card"))
        assertEquals("custom:(other)", Telemetry.cardType("custom:kovacs-garazs-card"))
        assertEquals("(missing)", Telemetry.cardType(""))
    }

    @Test fun buckets() {
        assertEquals(listOf("0", "1-9", "1-9", "10-99", "100-499", "500-999", "1000+"), listOf(0, 1, 9, 10, 100, 500, 1000).map { Telemetry.bucket(it) })
    }

    private fun client(server: MockWebServer, batch: Int = 50) = TelemetryDeckClient(
        "APP-ID", "install-1", TelemetryDeckClient.defaultParameters("0.1.0", "1", "15", "Pixel 8", "hu", false), testMode = true,
        client = OkHttpClient(), scope = CoroutineScope(Dispatchers.Unconfined), endpoint = server.url("/v2/").toString(),
        flushDelayMs = 3_600_000, batchSize = batch, now = { Instant.parse("2026-12-24T10:00:05Z") },
    )

    @Test fun postsTheSdksBodyWithoutAnythingElse() = runBlocking {
        MockWebServer().use { s ->
            s.enqueue(MockResponse.Builder().code(200).build())
            s.start()
            val c = client(s).apply { server = "demo" }
            c.signal("Connection.connected", mapOf("route" to "local"), 412.0)
            c.signal("App.home", emptyMap(), null)
            assertTrue(c.flush())
            val r = s.takeRequest()
            assertEquals("/v2/", r.url.encodedPath)
            val a = Json.parseToJsonElement(r.body!!.utf8()).jsonArray
            assertEquals(2, a.size)
            val j = a[0].jsonObject
            assertEquals("Homatic.Connection.connected", j["type"]!!.jsonPrimitive.content)
            assertEquals("APP-ID", j["appID"]!!.jsonPrimitive.content)
            assertEquals("2026-12-24T10:00:05+0000", j["receivedAt"]!!.jsonPrimitive.content)
            assertEquals("true", j["isTestMode"]!!.jsonPrimitive.content)
            assertEquals(412.0, j["floatValue"]!!.jsonPrimitive.double)
            assertEquals(TelemetryDeckClient.sha256("install-1"), j["clientUser"]!!.jsonPrimitive.content)
            val p = j["payload"]!!.jsonObject
            assertEquals("Android", p["platform"]!!.jsonPrimitive.content)
            assertEquals("local", p["route"]!!.jsonPrimitive.content)
            assertEquals("demo", p["server"]!!.jsonPrimitive.content)
            assertFalse(r.body!!.utf8().contains("install-1"))
        }
    }

    @Test fun failedBatchesComeBack() = runBlocking {
        MockWebServer().use { s ->
            s.enqueue(MockResponse.Builder().code(500).build())
            s.enqueue(MockResponse.Builder().code(200).build())
            s.start()
            val c = client(s)
            c.signal("App.home", emptyMap(), null)
            assertFalse(c.flush())
            assertEquals(1, c.pending)
            assertTrue(c.flush())
            assertEquals(0, c.pending)
            assertEquals(2, s.requestCount)
        }
    }

    @Test fun fullBatchesGoOutAtOnce() = runBlocking {
        MockWebServer().use { s ->
            s.enqueue(MockResponse.Builder().code(200).build())
            s.start()
            val c = client(s, batch = 2)
            c.signal("A", emptyMap(), null); c.signal("B", emptyMap(), null)
            val r = s.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(2, Json.parseToJsonElement(r!!.body!!.utf8()).jsonArray.size)
        }
    }
}
