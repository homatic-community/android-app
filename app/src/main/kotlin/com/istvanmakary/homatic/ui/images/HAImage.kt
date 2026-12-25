package com.istvanmakary.homatic.ui.images

import androidx.compose.runtime.collectAsState
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.Http
import com.istvanmakary.homatic.ui.LocalStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/**
 * Small own image pipeline (no image library): memory LRU of decoded, downsampled bitmaps, an optional disk cache for
 * stable pictures (artwork, avatars), and the HA server's client (client certificate) for its own host. Camera / media
 * URLs carry tokens and change: never disk-cached, never logged beyond the host.
 */
object ImageLoader {
    private val memory = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    /** Cap on downloaded bytes (a broken or hostile server can't make us decode an unbounded body). */
    private const val MAX_BYTES = 20L * 1024 * 1024

    fun cached(url: String, maxPx: Int): Bitmap? = memory.get(key(url, maxPx))

    /** Sign-out: the old account's pictures (avatar, artwork) go from memory and disk (iOS `UserAvatar.clear`). */
    fun clear(context: Context) {
        memory.evictAll()
        File(context.cacheDir, "cache/images").deleteRecursively()
    }

    /** `file:` pictures (offline mock, gallery) decode at once: screenshots are deterministic. */
    fun loadLocal(url: String, maxPx: Int): Bitmap? {
        if (!url.startsWith("file:")) return null
        memory.get(key(url, maxPx))?.let { return it }
        // A cache-busting query (`?t=…`) isn't part of a local file's path.
        val path = url.removePrefix("file://").removePrefix("file:").substringBefore("?")
        return decode(File(path).takeIf { it.exists() }?.readBytes() ?: return null, maxPx)?.also { memory.put(key(url, maxPx), it) }
    }

    suspend fun load(context: Context, connection: HAConnection?, url: String, maxPx: Int, diskCache: Boolean): Bitmap? {
        loadLocal(url, maxPx)?.let { return it }
        memory.get(key(url, maxPx))?.let { return it }
        return withContext(Dispatchers.IO) {
            val disk = if (diskCache) File(context.cacheDir, "cache/images/${sha(url)}") else null
            val bytes = disk?.takeIf { it.exists() }?.readBytes() ?: fetch(connection, url)?.also { b ->
                disk?.let { it.parentFile?.mkdirs(); it.writeBytes(b) }
            }
            bytes?.let { decode(it, maxPx) }?.also { memory.put(key(url, maxPx), it) }
        }
    }

    private fun fetch(connection: HAConnection?, url: String): ByteArray? {
        val u = url.toHttpUrlOrNull() ?: return null
        val client = connection?.clientFor(u) ?: Http.plain
        return try {
            client.newCall(Request.Builder().url(u).build()).execute().use { r ->
                if (!r.isSuccessful || r.body.contentLength() > MAX_BYTES) return null
                val src = r.body.source()
                src.request(MAX_BYTES + 1)
                if (src.buffer.size > MAX_BYTES) null else src.buffer.readByteArray()
            }
        } catch (e: Exception) {
            AppLog.dashboard.error("image from ${u.host} failed: ${e::class.simpleName}")
            null
        }
    }

    /** Decodes at the smallest power-of-two sample that still covers `maxPx` on the longer side. */
    private fun decode(bytes: ByteArray, maxPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun key(url: String, maxPx: Int) = "$maxPx|$url"
    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

/**
 * A server or web picture (iOS `HAAsyncImage`): `placeholder` until it's in (and on failure). Sized to its layout box,
 * decoded at that size. `diskCache` only for stable pictures (artwork, avatars), never camera frames.
 */
@Composable
fun HAImage(
    url: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    diskCache: Boolean = false,
    contentDescription: String? = null,
    placeholder: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val store = LocalStore.current
    // Server-relative pictures (`/api/image/serve/…` person pictures, `/local/…`) are resolved against the current route
    // here, so every caller can pass HA's attribute as it is (they silently failed to load before).
    val baseURL by store.connection.baseURL.collectAsState()
    val url = remember(url, baseURL) { url?.let { if (it.startsWith("/")) store.connection.absolute(it) else it } }
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val maxPx = with(density) { maxOf(if (constraints.hasBoundedWidth) maxWidth.roundToPx() else 0, if (constraints.hasBoundedHeight) maxHeight.roundToPx() else 0) }
            .coerceIn(64, 2048)
        var bitmap by remember(url, maxPx) { mutableStateOf(url?.let { ImageLoader.loadLocal(it, maxPx) ?: ImageLoader.cached(it, maxPx) }?.asImageBitmap()) }
        LaunchedEffect(url, maxPx) {
            if (bitmap == null && url != null) bitmap = ImageLoader.load(context, store.connection, url, maxPx, diskCache)?.asImageBitmap()
        }
        val b: ImageBitmap? = bitmap
        if (b != null) Image(b, contentDescription, contentScale = contentScale, modifier = Modifier.matchParentSize())
        else Box(Modifier.matchParentSize()) { placeholder() }
    }
}
