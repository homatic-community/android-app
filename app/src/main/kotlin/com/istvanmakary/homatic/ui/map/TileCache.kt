package com.istvanmakary.homatic.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.Http
import com.istvanmakary.homatic.core.cards.MapTiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File

/**
 * OpenStreetMap raster tiles, following the tile usage policy: a descriptive `User-Agent`, at most two connections,
 * everything cached (memory LRU + disk under `cache/tiles`, a week before a re-check), nothing prefetched – only the
 * tiles on screen are requested, failed ones aren't retried for 30 s – and zoom at most [MapTiles.MAX_ZOOM].
 */
class TileCache private constructor(context: Context, private val userAgent: String) {
    private val dir = File(context.cacheDir, "cache/tiles")
    private val memory = LruCache<Long, Bitmap>(96)
    private val inFlight = HashSet<Long>()
    private val failed = HashMap<Long, Long>()
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(2))
    private var trimmed = false

    /** Bumped when a tile arrives: drawing reads it, so the map repaints. */
    var arrivals by mutableIntStateOf(0)
        private set

    private fun key(z: Int, x: Int, y: Int) = (z.toLong() shl 56) or (x.toLong() shl 28) or y.toLong()

    /** A tile already in memory (no request). */
    fun peek(z: Int, x: Int, y: Int): Bitmap? = synchronized(memory) { memory.get(key(z, x, y)) }

    /** The tile, requested in the background when not in memory yet. */
    fun get(z: Int, x: Int, y: Int): Bitmap? {
        peek(z, x, y)?.let { return it }
        val k = key(z, x, y)
        synchronized(inFlight) {
            if (k in inFlight) return null
            failed[k]?.let { if (System.currentTimeMillis() - it < 30_000) return null }
            inFlight += k
        }
        scope.launch {
            val b = load(z, x, y)
            synchronized(inFlight) { inFlight -= k; if (b == null) failed[k] = System.currentTimeMillis() else failed.remove(k) }
            if (b != null) {
                synchronized(memory) { memory.put(k, b) }
                arrivals++
            }
        }
        return null
    }

    private fun load(z: Int, x: Int, y: Int): Bitmap? {
        val file = File(dir, "$z/$x/$y.png")
        val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < WEEK
        if (fresh) decode(file.readBytes())?.let { return it }
        val bytes = fetch(z, x, y)
        if (bytes != null) {
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
            trimOnce()
            return decode(bytes)
        }
        return if (file.exists()) decode(file.readBytes()) else null // stale beats nothing
    }

    private fun fetch(z: Int, x: Int, y: Int): ByteArray? = try {
        val req = Request.Builder().url(MapTiles.url(z, x, y)).header("User-Agent", userAgent).build()
        Http.plain.newCall(req).execute().use { r ->
            if (!r.isSuccessful || r.body.contentLength() > MAX_TILE) null else r.body.bytes().takeIf { it.size <= MAX_TILE }
        }
    } catch (e: Exception) {
        AppLog.dashboard.error("map tile failed: ${e::class.simpleName}")
        null
    }

    private fun decode(b: ByteArray): Bitmap? = BitmapFactory.decodeByteArray(b, 0, b.size)

    /** Keeps the disk cache under [DISK_LIMIT]: the oldest tiles go first. Once per process. */
    private fun trimOnce() {
        if (trimmed) return
        trimmed = true
        val files = dir.walkTopDown().filter { it.isFile }.sortedBy { it.lastModified() }.toList()
        var total = files.sumOf { it.length() }
        for (f in files) { if (total <= DISK_LIMIT) break; total -= f.length(); f.delete() }
    }

    companion object {
        private const val WEEK = 7L * 24 * 3600 * 1000
        private const val MAX_TILE = 1_000_000L
        private const val DISK_LIMIT = 64L * 1024 * 1024
        @Volatile private var instance: TileCache? = null

        /** `userAgent`: `Homatic-Android/<version> (+https://homatic.app)`. */
        fun of(context: Context, userAgent: String): TileCache =
            instance ?: synchronized(this) { instance ?: TileCache(context.applicationContext, userAgent).also { instance = it } }
    }
}
