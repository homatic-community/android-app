package com.istvanmakary.homatic.plugins.registry

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Where the registry files come from. Paths are relative to the channel root ("index.json", "plugins/…"). */
interface RegistryTransport {
    @Throws(RegistryError::class)
    suspend fun fetch(path: String, maxBytes: Int): ByteArray
}

/**
 * The public registry over HTTPS. Privacy: plain GETs of fixed paths – no query, cookies, identifiers, or card
 * types (matching happens on the device).
 */
class HTTPRegistryTransport(private val base: HttpUrl, private val client: OkHttpClient = shared) : RegistryTransport {
    override suspend fun fetch(path: String, maxBytes: Int): ByteArray {
        if (!PATH.matches(path) || ".." in path) throw RegistryError.Malformed
        val url = base.resolve(path)
        if (url == null || url.host != base.host || url.scheme != "https") throw RegistryError.Malformed
        return withContext(Dispatchers.IO) {
            try {
                client.newCall(Request.Builder().url(url).header("Accept", "application/json, application/gzip").build()).execute().use { resp ->
                    if (resp.code != 200) throw RegistryError.Unreachable
                    val body = resp.body ?: throw RegistryError.Unreachable
                    if (body.contentLength() > maxBytes) throw RegistryError.TooLarge
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    body.byteStream().use { s ->
                        while (true) {
                            val n = s.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            if (out.size() > maxBytes) throw RegistryError.TooLarge
                        }
                    }
                    out.toByteArray()
                }
            } catch (e: IOException) {
                throw RegistryError.Unreachable
            }
        }
    }

    private companion object {
        val PATH = Regex("^[a-z0-9._/-]+$")
        val shared: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).cache(null)
                .addNetworkInterceptor(com.istvanmakary.homatic.core.LocalCleartextOnly).build()
        }
    }
}

/**
 * A registry directory on disk (the signed test vectors in `fixtures/plugins/`): stories and tests never hit the network.
 * The directory is read on every fetch, so a test can swap scenarios (`MockBackend.pluginRegistry`) mid-run.
 */
class DirectoryRegistryTransport(private val directory: () -> File?) : RegistryTransport {
    override suspend fun fetch(path: String, maxBytes: Int): ByteArray {
        if (".." in path) throw RegistryError.Malformed
        val dir = directory() ?: throw RegistryError.Unreachable
        val d = withContext(Dispatchers.IO) { runCatching { File(dir, path).readBytes() }.getOrNull() } ?: throw RegistryError.Unreachable
        if (d.size > maxBytes) throw RegistryError.TooLarge
        return d
    }
}
