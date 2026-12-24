package com.istvanmakary.homatic.core.credentials

import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HAError
import com.istvanmakary.homatic.core.HARoute
import com.istvanmakary.homatic.core.origin
import com.istvanmakary.homatic.core.path
import com.istvanmakary.homatic.core.support.withLocale
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

/** Port of `CredentialsTests.swift` (`CredentialsTests`; the iOS `ServerAddress` / Keychain suites have no core counterpart). */
class CredentialsTest {
    @ParameterizedTest
    @CsvSource(
        "homeassistant.local:8123, http, http://homeassistant.local:8123",
        "'  192.168.1.10:8123/  ', http, http://192.168.1.10:8123",
        "abc.ui.nabu.casa, https, https://abc.ui.nabu.casa",
        "HTTPS://abc.ui.nabu.casa/lovelace/0?x=1#f, http, https://abc.ui.nabu.casa",
    )
    fun normalize(raw: String, scheme: String, expected: String) {
        assertEquals(expected, Credentials.normalize(raw, scheme)?.origin)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "   ", "ftp://host", "http://", "://x"])
    fun normalizeRejects(raw: String) {
        assertNull(Credentials.normalize(raw, "http"))
    }

    @Test fun websocketURL() {
        assertEquals("ws://ha.local:8123/api/websocket", Credentials.websocketURL("http://ha.local:8123".toHttpUrl()))
        assertEquals("wss://x.ui.nabu.casa/api/websocket", Credentials.websocketURL("https://x.ui.nabu.casa/foo?q=1".toHttpUrl()))
        assertEquals("ws://ha.local/api/websocket", Credentials.websocketURL("http://ha.local".toHttpUrl()))
    }

    @Test fun authSerializableAndIdentity() {
        for (a in listOf<Credentials.Auth>(Credentials.Auth.LongLived("abcdefghij"), Credentials.Auth.OAuth("r-123456789"))) {
            val back = Json.decodeFromString(Credentials.Auth.serializer(), Json.encodeToString(Credentials.Auth.serializer(), a))
            assertEquals(a, back)
        }
        assertEquals("llat-efghij", Credentials.Auth.LongLived("abcdefghij").id)
        assertEquals("oauth-456789", Credentials.Auth.OAuth("r-123456789").id)
        assertNotEquals(Credentials.Auth.LongLived("x").id, Credentials.Auth.OAuth("x").id)
    }

    @Test fun secretsStayOutOfLogs() {
        assertEquals("LongLived(…)", Credentials.Auth.LongLived("secret").toString())
        assertEquals("OAuth(…)", Credentials.Auth.OAuth("secret").toString())
    }

    @Test fun pathAppendsToTheOrigin() {
        assertEquals("http://ha.local:8123/auth/providers", "http://ha.local:8123".toHttpUrl().path("auth/providers").toString())
        assertEquals("http://ha.local:8123/api/states", "http://ha.local:8123/ignored".toHttpUrl().path("/api/states").toString())
    }

    @Test fun errorTexts() = withLocale("hu") {
        assertEquals("Nincs kapcsolat", HAError.NotConnected().message)
        assertEquals("boom", HAError.Server("boom").message)
        assertNotEquals(HARoute.local.title, HARoute.remote.title)
    }
}
