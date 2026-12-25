package com.istvanmakary.homatic.plugins.host

import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.parseJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * `POST /api/<path>` on the connected HA server for an integration profile's REST rule (iOS `HARest`). Only plain
 * lowercase paths; the request goes to the connection's own base URL with the user's access token and never follows a
 * redirect (the token must not leave the server).
 */
object PluginRest {
    const val maxResponse = 262_144
    const val timeoutSeconds = 10L

    enum class Failure { BadPath, Redirect, TooLarge, Http, NotConnected, BadResponse }

    class Error(val failure: Failure, val status: Int? = null) : Exception("REST ${failure.name}${status?.let { " $it" } ?: ""}")

    private val PATH = Regex("^[a-z0-9_]+(/[a-z0-9_]+)*$")

    fun isValidPath(p: String): Boolean = PATH.matches(p)

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).cache(null)
            .addNetworkInterceptor(com.istvanmakary.homatic.core.LocalCleartextOnly).callTimeout(timeoutSeconds, TimeUnit.SECONDS).build()
    }

    suspend fun post(connection: HAConnection, path: String, body: JSON): JSON {
        if (!isValidPath(path)) throw Error(Failure.BadPath)
        (connection.mock as? MockBackend)?.let { return it.rest("POST", path, body) }
        val base = connection.baseURL.value ?: throw Error(Failure.NotConnected)
        val token = try { connection.frontendAccessToken(false).first } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { throw Error(Failure.NotConnected) }
        return send(base, path, token, body)
    }

    /** The request itself (separate for tests): `base`'s scheme, host and port, path `/api/<path>`, no query. */
    suspend fun send(base: HttpUrl, path: String, token: String, body: JSON, http: OkHttpClient = client): JSON {
        if (!isValidPath(path)) throw Error(Failure.BadPath)
        val url = base.newBuilder().encodedPath("/api/$path").query(null).fragment(null).build()
        if (url.host != base.host || url.scheme != base.scheme || url.port != base.port) throw Error(Failure.BadPath)
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return withContext(Dispatchers.IO) {
            try {
                http.newCall(req).execute().use { resp ->
                    if (resp.code in 300..399) throw Error(Failure.Redirect, resp.code)
                    if (resp.code !in 200..299) throw Error(Failure.Http, resp.code)
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    if (bytes.size > maxResponse) throw Error(Failure.TooLarge)
                    if (bytes.isEmpty()) JsonNull else runCatching { parseJson(bytes.decodeToString()) }.getOrDefault(JsonNull)
                }
            } catch (e: IOException) {
                throw Error(Failure.BadResponse)
            }
        }
    }
}
