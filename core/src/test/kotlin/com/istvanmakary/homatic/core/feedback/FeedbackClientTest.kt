package com.istvanmakary.homatic.core.feedback

import com.istvanmakary.homatic.core.AppLog
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

/** The POST body the worker (`handleFeedback`) accepts; never the real endpoint. */
class FeedbackClientTest {
    private val payload = FeedbackClient.Payload("profile", 4, 9, "Gyors", "", "", "0.1.0", "1", "15", "Pixel 8", "hu-HU", "2026.12.1")

    @Test fun postsTheSurveyAsAndroid() = runBlocking {
        MockWebServer().use { s ->
            s.enqueue(MockResponse.Builder().code(204).build())
            s.start()
            FeedbackClient.send(payload, OkHttpClient(), s.url("/feedback").toString())
            val r = s.takeRequest()
            assertEquals("POST", r.method)
            assertTrue(r.headers["content-type"]!!.startsWith("application/json"))
            val j = Json.parseToJsonElement(r.body!!.utf8()).jsonObject
            assertEquals("android", j["platform"]!!.jsonPrimitive.content)
            assertEquals("15", j["ios"]!!.jsonPrimitive.content)
            assertEquals("profile", j["trigger"]!!.jsonPrimitive.content)
            assertEquals(4, j["rating"]!!.jsonPrimitive.int)
            assertEquals(9, j["nps"]!!.jsonPrimitive.int)
            assertEquals("0.1.0", j["app_version"]!!.jsonPrimitive.content)
            assertEquals(JsonNull, j["log"])
        }
    }

    @Test fun serverErrorsCarryTheStatus() {
        MockWebServer().use { s ->
            s.enqueue(MockResponse.Builder().code(400).build())
            s.start()
            val e = assertThrows(FeedbackClient.Failed::class.java) { runBlocking { FeedbackClient.send(payload, OkHttpClient(), s.url("/").toString()) } }
            assertEquals(400, e.status)
        }
    }

    @Test fun theLogIsCappedToTheWorkersLimit() {
        val line = AppLog.Line(1, Instant.EPOCH, "connection", "notice", "x".repeat(200))
        val log = FeedbackClient.logAttachment(List(1000) { line }, "Homatic")
        assertEquals(FeedbackClient.MAX_LOG, log.length)
    }
}
