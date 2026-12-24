package com.istvanmakary.homatic.core.feedback

import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.Http
import com.istvanmakary.homatic.core.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The survey POST to the auth worker (`/feedback`, anonymous; email only if typed). Android sends `platform: "android"`
 * and puts the Android version into the worker's `ios` column (the worker has no separate field for it).
 */
object FeedbackClient {
    const val URL = "https://auth.homatic.app/feedback"
    /** The worker stores at most 50 000 characters of the log. */
    const val MAX_LOG = 50_000

    data class Payload(
        val trigger: String, val rating: Int, val nps: Int?, val liked: String, val disliked: String, val email: String,
        val appVersion: String, val build: String,
        /** The Android version ("15"); the worker's `ios` field. */
        val osVersion: String,
        val device: String, val lang: String, val haVersion: String?, val log: String? = null,
    ) {
        fun toJson(): String = JsonObject(buildMap {
            put("trigger", JsonPrimitive(trigger)); put("rating", JsonPrimitive(rating))
            put("nps", nps?.let(::JsonPrimitive) ?: JsonNull)
            put("liked", JsonPrimitive(liked)); put("disliked", JsonPrimitive(disliked)); put("email", JsonPrimitive(email))
            put("app_version", JsonPrimitive(appVersion)); put("build", JsonPrimitive(build))
            put("ios", JsonPrimitive(osVersion)); put("device", JsonPrimitive(device)); put("lang", JsonPrimitive(lang))
            put("ha_version", haVersion?.let(::JsonPrimitive) ?: JsonNull)
            put("log", log?.let(::JsonPrimitive) ?: JsonNull)
            put("platform", JsonPrimitive("android"))
        }).toString()
    }

    class Failed(val status: Int) : Exception(tr("server error (%lld)", status))

    /** The log to attach: the export's last [MAX_LOG] characters. */
    fun logAttachment(lines: List<AppLog.Line>, header: String): String = AppLog.export(lines, header).takeLast(MAX_LOG)

    suspend fun send(payload: Payload, client: OkHttpClient = Http.plain, url: String = URL) = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url)
            .post(payload.toJson().toRequestBody("application/json".toMediaType())).build()
        client.newBuilder().callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build().newCall(req).execute().use { r ->
            if (r.code !in 200..299) throw Failed(r.code)
        }
    }
}
