package com.istvanmakary.homatic.core.parity

import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.HARoute
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.NetworkPath
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.origin
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.support.ParityVectors
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.time.Instant

/** `fixtures/parity/store.json`: entity events applied to a fresh store (`HAStore.applyEntityEvent`). */
class ParityStoreTest {
    private fun secs(i: Instant) = i.epochSecond + i.nano / 1e9

    @TestFactory fun store(): List<DynamicTest> = ParityVectors.load("store").cases.map { c ->
        DynamicTest.dynamicTest(c.name) {
            val store = HAStore(HAConnection(Credentials(remoteURL = "https://x.ui.nabu.casa".toHttpUrl(), auth = Credentials.Auth.LongLived("t"))))
            for (ev in c.input["events"].array.orEmpty()) store.applyEntityEvent(ev)
            c.expected["entityIDs"].array?.let { ids -> assertEquals(ids.map { it.string }, store.entityIDs.value, "entityIDs") }
            for ((id, want) in c.expected["entities"].obj.orEmpty()) {
                val e = store.entity(id).value
                want["exists"].bool?.let { assertEquals(it, e.exists, "$id exists") }
                want["state"].string?.let { assertEquals(it, e.state, "$id state") }
                want["attributes"]?.let { a ->
                    assertTrue(ParityVectors.equal(a, JsonObject(e.attributes), c.tolerance), "$id attributes: expected $a, got ${e.attributes}")
                }
                want["lc"].double?.let { assertEquals(it, secs(e.lastChanged), c.tolerance, "$id lc") }
                want["lu"].double?.let { assertEquals(it, secs(e.lastUpdated), c.tolerance, "$id lu") }
            }
        }
    }
}

/** `fixtures/parity/route.json`: the local / remote decision with stubbed path, Wi-Fi name and probe. */
class ParityRouteTest {
    private fun path(j: JSON?): NetworkPath? = j.obj?.let {
        NetworkPath(satisfied = it["satisfied"].bool ?: false, wifi = it["wifi"].bool ?: false, ethernet = it["ethernet"].bool ?: false, cellular = it["cellular"].bool ?: false)
    }

    // Every case runs here (`platforms` only restricts iOS).
    @TestFactory fun route(): List<DynamicTest> = ParityVectors.load("route").cases
        .map { c ->
            DynamicTest.dynamicTest(c.name) {
                val i = c.input
                val creds = Credentials(
                    localURL = i["local"].string?.toHttpUrl(), remoteURL = i["remote"].string?.toHttpUrl(),
                    homeSSIDs = i["homeSSIDs"].array.orEmpty().mapNotNull { it.string }, viaVPN = i["vpn"].bool ?: false,
                    auth = Credentials.Auth.LongLived("t"),
                )
                val probes = ArrayList<String>()
                val got = runBlocking {
                    HARoute.pick(creds, path(i["path"]), i["localFailedAgoMs"].double?.toLong(), currentSSID = { i["ssid"].string },
                        probe = { probes += it.origin; i["probe"].bool ?: false })
                }
                val want = c.expected
                if (want is JsonNull) {
                    assertEquals(null, got)
                } else {
                    assertEquals(want["url"].string, got?.first?.origin, "url")
                    assertEquals(want["route"].string, got?.second?.name, "route")
                }
            }
        }
}
