package com.istvanmakary.homatic.core.support

import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.mock.MockBackend
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Polls until [condition] holds or [timeoutMs] runs out; returns whether it held (iOS `waitUntil`). */
suspend fun waitUntil(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
    val end = System.nanoTime() + timeoutMs * 1_000_000
    while (!condition()) {
        if (System.nanoTime() > end) return false
        delay(5)
    }
    return true
}

/** An offline store on `mock`, connected (subscriptions in, dashboards loaded): the catalog's setup (iOS `connectedStore`). */
suspend fun connectedStore(mock: MockBackend): HAStore {
    val connection = HAConnection(Credentials(localURL = "http://mock.local".toHttpUrl(), auth = Credentials.Auth.LongLived("mock")))
    connection.mock = mock
    val store = HAStore(connection)
    store.start()
    waitUntil { store.epoch.value > 0 }
    return store
}

/** Blocking variant for plain tests. */
fun connectedStoreBlocking(mock: MockBackend): HAStore = runBlocking { connectedStore(mock) }

/** A compressed `subscribe_entities` state. */
fun state(s: String, a: Map<String, Any?> = emptyMap()): JSON =
    JsonObject(mapOf("s" to JsonPrimitive(s), "a" to com.istvanmakary.homatic.core.json(a)))
