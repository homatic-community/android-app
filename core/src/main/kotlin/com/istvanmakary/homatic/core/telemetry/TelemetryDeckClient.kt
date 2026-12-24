package com.istvanmakary.homatic.core.telemetry

import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.Http
import com.istvanmakary.homatic.core.Telemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * TelemetryDeck's v2 ingest API without the SDK: a JSON array of signals POSTed to `https://nom.telemetrydeck.com/v2/`
 * (the same body the Swift SDK sends). Signals queue in memory, go out in batches off the main thread through
 * [Http.plain] (never the client certificate) and are put back when a send fails. Nothing is written to disk.
 *
 * Only what callers pass plus [defaults] (platform, app / OS version, device model) is sent: no entity ids, hosts,
 * names or error texts. [user] is a random install id, hashed here; TelemetryDeck hashes it again on its side.
 */
class TelemetryDeckClient(
    private val appId: String,
    user: String,
    private val defaults: Map<String, String>,
    private val testMode: Boolean,
    private val client: OkHttpClient = Http.plain,
    private val scope: CoroutineScope,
    private val endpoint: String = ENDPOINT,
    private val flushDelayMs: Long = 10_000,
    private val batchSize: Int = 50,
    private val now: () -> Instant = Instant::now,
) : Telemetry.Sink {
    private data class Signal(val at: Instant, val type: String, val value: Double?, val payload: Map<String, String>)

    private val clientUser = sha256(user)
    private val sessionId = UUID.randomUUID().toString()
    private val queue = ArrayDeque<Signal>()
    private val sendLock = Mutex()
    private var timer: Job? = null

    /** "own" / "demo" / "none": sent with every signal (iOS `Telemetry.server`). */
    @Volatile var server = "none"

    val pending: Int get() = synchronized(queue) { queue.size }

    override fun signal(name: String, params: Map<String, String>, value: Double?) {
        val s = Signal(now(), PREFIX + name, value, defaults + params + ("server" to server))
        val full = synchronized(queue) {
            if (queue.size >= MAX_QUEUE) queue.removeFirst()
            queue.addLast(s)
            queue.size >= batchSize
        }
        if (full) scope.launch(Dispatchers.IO) { flush() } else schedule()
    }

    private fun schedule() {
        synchronized(this) {
            if (timer?.isActive == true) return
            timer = scope.launch(Dispatchers.IO) { delay(flushDelayMs); flush() }
        }
    }

    /** Sends everything queued (in batches of at most [batchSize]); a failed batch goes back to the front. */
    suspend fun flush(): Boolean = sendLock.withLock { withContext(Dispatchers.IO) { drain() } }

    private fun drain(): Boolean {
        while (true) {
            val batch = synchronized(queue) { List(minOf(batchSize, queue.size)) { queue.removeFirst() } }
            if (batch.isEmpty()) return true
            if (!post(batch)) {
                synchronized(queue) { batch.asReversed().forEach { queue.addFirst(it) }; while (queue.size > MAX_QUEUE) queue.removeLast() }
                return false
            }
        }
    }

    private fun post(batch: List<Signal>): Boolean = try {
        val body = JsonArray(batch.map { s ->
            JsonObject(buildMap {
                put("receivedAt", JsonPrimitive(DATE.format(s.at)))
                put("appID", JsonPrimitive(appId))
                put("clientUser", JsonPrimitive(clientUser))
                put("sessionID", JsonPrimitive(sessionId))
                put("type", JsonPrimitive(s.type))
                s.value?.let { put("floatValue", JsonPrimitive(it)) }
                put("payload", JsonObject(s.payload.mapValues { JsonPrimitive(it.value) }))
                put("isTestMode", JsonPrimitive(if (testMode) "true" else "false"))
            })
        }).toString()
        client.newCall(Request.Builder().url(endpoint).post(body.toRequestBody("application/json".toMediaType())).build())
            .execute().use { it.isSuccessful }
    } catch (e: Exception) {
        AppLog.metrics.debug("telemetry send failed: ${Telemetry.kind(e)}")
        false
    }

    companion object {
        const val ENDPOINT = "https://nom.telemetrydeck.com/v2/"
        /** iOS `defaultSignalPrefix`. */
        const val PREFIX = "Homatic."
        private const val MAX_QUEUE = 500
        private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssZ").withZone(ZoneOffset.UTC)

        fun sha256(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

        /** The parameters every signal carries; the SDK's names, with `platform` = Android. */
        fun defaultParameters(appVersion: String, build: String, osVersion: String, model: String, language: String, debug: Boolean): Map<String, String> = mapOf(
            "platform" to "Android", "systemVersion" to osVersion, "appVersion" to appVersion, "buildNumber" to build,
            "modelName" to model, "operatingSystem" to "Android", "isDebug" to debug.toString(),
            "TelemetryDeck.AppInfo.version" to appVersion, "TelemetryDeck.AppInfo.buildNumber" to build,
            "TelemetryDeck.AppInfo.versionAndBuildNumber" to "$appVersion (build $build)",
            "TelemetryDeck.Device.platform" to "Android", "TelemetryDeck.Device.operatingSystem" to "Android",
            "TelemetryDeck.Device.systemVersion" to osVersion, "TelemetryDeck.Device.modelName" to model,
            "TelemetryDeck.RunContext.isDebug" to debug.toString(), "TelemetryDeck.RunContext.language" to language,
            "TelemetryDeck.SDK.name" to "Homatic-Android",
        )
    }
}
