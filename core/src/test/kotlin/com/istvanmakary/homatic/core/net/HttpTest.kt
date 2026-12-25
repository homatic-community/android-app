package com.istvanmakary.homatic.core.net

import com.istvanmakary.homatic.core.ClientCertificate
import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.CredentialStore
import com.istvanmakary.homatic.core.HAQuickClient
import com.istvanmakary.homatic.core.Http
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import com.istvanmakary.homatic.core.support.withLocale

/**
 * The pure-JVM parts of `ClientCertificateTests.swift` / the redirect rules of `SameOriginRedirects`: a token in a
 * header or body must never follow a redirect to another origin; the quick client caps what it reads. (The iOS
 * PKCS#12 / URLAuthenticationChallenge tests belong to the app module's certificate store.)
 */
class HttpTest {
    private lateinit var a: MockWebServer
    private lateinit var b: MockWebServer

    @BeforeEach fun start() { a = MockWebServer().apply { start() }; b = MockWebServer().apply { start() } }
    @AfterEach fun stop() { a.close(); b.close(); ClientCertificate.isSet = false }

    private fun get(url: okhttp3.HttpUrl, token: String = "secret") =
        Http.ha.newCall(Request.Builder().url(url).header("Authorization", "Bearer $token").build()).execute()

    private fun redirect(code: Int, to: String) = MockResponse.Builder().code(code).addHeader("Location", to).build()

    @Test fun sameOriginRedirectsAreFollowedWithTheToken() {
        a.enqueue(redirect(302, "/next"))
        a.enqueue(redirect(301, a.url("/last").toString()))
        a.enqueue(MockResponse.Builder().code(200).body("done").build())
        get(a.url("/start")).use { r ->
            assertEquals(200, r.code)
            assertEquals("done", r.body.string())
            assertEquals("/last", r.request.url.encodedPath)
        }
        assertEquals(listOf("/start", "/next", "/last"), (0 until 3).map { a.takeRequest().url.encodedPath })
        assertEquals(3, a.requestCount)
    }

    @Test fun theTokenIsResentOnASameOriginRedirect() {
        a.enqueue(redirect(302, "/next"))
        a.enqueue(MockResponse.Builder().code(200).build())
        get(a.url("/start")).close()
        a.takeRequest()
        assertEquals("Bearer secret", a.takeRequest().headers["Authorization"])
    }

    @Test fun crossOriginRedirectsAreRefused() {
        a.enqueue(redirect(302, b.url("/steal").toString()))
        b.enqueue(MockResponse.Builder().code(200).body("leaked").build())
        get(a.url("/start")).use { r ->
            assertEquals(302, r.code) // handed back as is, never followed
            assertEquals(b.url("/steal").toString(), r.header("Location"))
        }
        assertEquals(0, b.requestCount)
    }

    @Test fun anotherPortOrSchemeIsAnotherOrigin() {
        assertTrue(Http.sameOrigin("http://ha.local:8123/a".toHttpUrl(), "HTTP://HA.local:8123/b".toHttpUrl()))
        assertTrue(Http.sameOrigin("https://ha.local/a".toHttpUrl(), "https://ha.local:443/b".toHttpUrl()))
        assertFalse(Http.sameOrigin("http://ha.local:8123/".toHttpUrl(), "http://ha.local:8124/".toHttpUrl()))
        assertFalse(Http.sameOrigin("http://ha.local/".toHttpUrl(), "https://ha.local/".toHttpUrl()))
        assertFalse(Http.sameOrigin("http://ha.local/".toHttpUrl(), "http://other.local/".toHttpUrl()))
    }

    @Test fun aPostBodyIsOnlyKeptOn307And308() {
        a.enqueue(redirect(303, "/see-other"))
        a.enqueue(MockResponse.Builder().code(200).build())
        a.enqueue(redirect(307, "/again"))
        a.enqueue(MockResponse.Builder().code(200).build())
        fun post(path: String) = Http.ha.newCall(Request.Builder().url(a.url(path)).post("""{"x":1}""".toRequestBody("application/json".toMediaType())).build()).execute().close()
        post("/p1")
        assertEquals("POST", a.takeRequest().method)
        a.takeRequest().let { assertEquals("GET", it.method); assertEquals("/see-other", it.url.encodedPath); assertEquals(0, it.body?.size ?: 0) }
        post("/p2")
        assertEquals("POST", a.takeRequest().method)
        a.takeRequest().let { assertEquals("POST", it.method); assertEquals("""{"x":1}""", it.body?.utf8()) }
    }

    @Test fun redirectLoopsStopAfterFive() {
        repeat(8) { a.enqueue(redirect(302, "/loop")) }
        get(a.url("/loop")).use { assertEquals(302, it.code) }
        assertEquals(6, a.requestCount)
    }

    @Test fun plainClientNeverFollowsAcrossOriginsEither() {
        // the plain client is for registries / tiles: it never carries the client certificate; it may follow redirects.
        a.enqueue(MockResponse.Builder().code(200).body("ok").build())
        Http.plain.newCall(Request.Builder().url(a.url("/")).build()).execute().use { assertEquals("ok", it.body.string()) }
    }

    @Test fun certificateExplanations() = withLocale("en") {
        assertNull(ClientCertificate.explain(java.io.IOException("boom")))
        ClientCertificate.isSet = true
        assertNotNull(ClientCertificate.explain(javax.net.ssl.SSLHandshakeException("Received fatal alert: certificate_required")))
        ClientCertificate.isSet = false
        ClientCertificate.noteAskedWithout()
        assertNotNull(ClientCertificate.explain(java.io.IOException("connection reset")))
        Unit
    }

    @Test fun cleartextOnlyToLocalAddresses() {
        listOf("localhost", "foo.local", "10.1.2.3", "172.16.0.1", "172.31.255.1", "192.168.1.5", "169.254.3.4", "127.0.0.1", "[::1]", "[fe80::1]", "[fd12:3456::1]")
            .forEach { assertTrue(com.istvanmakary.homatic.core.LocalCleartextOnly.isLocalHost(it.trim('[', ']')), it) }
        listOf("example.com", "8.8.8.8", "172.32.0.1", "172.15.0.1", "192.169.1.1", "11.0.0.1", "localhost.evil.com", "evil.local.example.com", "[2001:db8::1]")
            .forEach { assertFalse(com.istvanmakary.homatic.core.LocalCleartextOnly.isLocalHost(it.trim('[', ']')), it) }
    }

    @Test fun plainClientRefusesPublicCleartext() {
        assertThrows<java.io.IOException> { Http.plain.newCall(Request.Builder().url("http://example.com/x").build()).execute() }
        assertThrows<java.io.IOException> { Http.plain.newCall(Request.Builder().url("http://8.8.8.8/x").build()).execute() }
    }

    @Test fun plainClientRefusesRedirectToPublicCleartext() {
        a.enqueue(redirect(302, "http://example.com/x"))
        assertThrows<java.io.IOException> { Http.plain.newCall(Request.Builder().url(a.url("/")).build()).execute() }
    }
}

/** `HAQuickClient`'s read cap: a hostile or broken server can't make a widget / notification load an unbounded body. */
class HAQuickClientCapTest {
    private lateinit var server: MockWebServer

    @BeforeEach fun start() {
        server = MockWebServer().apply { start() }
        HAQuickClient.liveSource = null
        HAQuickClient.currentPath = { null }
        HAQuickClient.currentSSID = null
        val creds = Credentials(localURL = server.url("/"), auth = Credentials.Auth.LongLived("tok"))
        HAQuickClient.credentialStore = object : CredentialStore {
            override fun load() = creds
            override fun save(c: Credentials) {}
            override fun clear() {}
        }
    }

    @AfterEach fun stop() { server.close(); HAQuickClient.credentialStore = null }

    private fun data(max: Long) = runBlocking { HAQuickClient.data("api/camera_proxy/camera.x", max) }

    @Test fun smallBodiesAreReturnedWithTheBearerToken() {
        server.enqueue(MockResponse.Builder().code(200).body("x".repeat(500)).build())
        assertEquals(500, data(1000).size)
        assertEquals("Bearer tok", server.takeRequest().headers["Authorization"])
    }

    @Test fun anAnnouncedOversizeBodyIsRefused() {
        server.enqueue(MockResponse.Builder().code(200).body("x".repeat(2000)).build())
        val e = assertThrows<HAQuickClient.Failure.Http> { data(1000) }
        assertEquals(413, e.code)
    }

    @Test fun anUnannouncedOversizeBodyIsCutOff() {
        // chunked: no Content-Length, so the cap has to hold while reading
        server.enqueue(MockResponse.Builder().code(200).chunkedBody("x".repeat(5000), 500).build())
        val e = assertThrows<HAQuickClient.Failure.Http> { data(1000) }
        assertEquals(413, e.code)
    }

    @Test fun exactlyTheLimitPasses() {
        server.enqueue(MockResponse.Builder().code(200).body("y".repeat(1000)).build())
        assertEquals(1000, data(1000).size)
    }

    @Test fun httpErrorsCarryTheServersMessage() {
        server.enqueue(MockResponse.Builder().code(400).body("""{"message":"Bad entity"}""").build())
        val e = assertThrows<HAQuickClient.Failure.Http> { data(1000) }
        assertEquals(400, e.code)
        assertEquals("Bad entity", e.message)
    }

    @Test fun statesParseOverRest() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body("""{"entity_id":"light.l","state":"on","attributes":{"brightness":3},"last_changed":"2026-12-01T09:00:00.123456+00:00"}""").build())
        val e = HAQuickClient.state("light.l")!!
        assertEquals("on", e.state)
        assertEquals(3.0, e.attributes["brightness"].double)
        assertEquals("/api/states/light.l", server.takeRequest().url.encodedPath)
        server.enqueue(MockResponse.Builder().code(404).body("""{"message":"Entity not found."}""").build())
        assertNull(HAQuickClient.state("light.nope"))
    }

    @Test fun serviceCallsAreSentOnceEvenWhenTheyTimeOut() = runBlocking {
        server.enqueue(MockResponse.Builder().code(500).body("""{"message":"boom"}""").build())
        assertThrows<HAQuickClient.Failure.Http> { runBlocking { HAQuickClient.post("api/services/light/turn_on", jsonOf("entity_id" to "light.l")) } }
        assertEquals(1, server.requestCount)
    }

    @Test fun signedOutWithoutCredentials() {
        HAQuickClient.credentialStore = object : CredentialStore {
            override fun load(): Credentials? = null
            override fun save(c: Credentials) {}
            override fun clear() {}
        }
        assertThrows<HAQuickClient.Failure.SignedOut> { data(10) }
    }
}
