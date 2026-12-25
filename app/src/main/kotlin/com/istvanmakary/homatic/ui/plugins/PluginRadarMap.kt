package com.istvanmakary.homatic.ui.plugins

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.BuildConfig
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.Http
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.cards.MapTiles
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStillFrames
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.entityState
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.map.TileCache
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.text.DateFormat
import java.util.Date
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * RainViewer's frame list (`weather-maps.json`), shared by every radar map and refreshed at most every 5 minutes. The
 * app – never the plugin – talks to RainViewer: only tile coordinates of the area shown leave the phone.
 */
internal object RainViewer {
    class Frame(val time: Long, val path: String)
    class Snapshot(val host: String, val frames: List<Frame>)

    @Volatile private var snapshot: Snapshot? = null
    @Volatile private var fetchedAt = 0L

    /** The newest frames (refreshed when older than 5 minutes). */
    suspend fun load(): Snapshot? {
        snapshot?.let { if (System.currentTimeMillis() - fetchedAt < 300_000) return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder().url("https://api.rainviewer.com/public/weather-maps.json").build()
                val text = Http.plain.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) return@use null
                    val src = r.body.source(); src.request(200_000)
                    if (src.buffer.size >= 200_000) null else src.buffer.readUtf8()
                } ?: return@runCatching snapshot
                val j = parseJson(text)
                val host = j["host"].string ?: return@runCatching snapshot
                // Only RainViewer's own https hosts and plain paths.
                val hu = host.toHttpUrlOrNull() ?: return@runCatching snapshot
                if (hu.scheme != "https" || !(hu.host == "rainviewer.com" || hu.host.endsWith(".rainviewer.com"))) return@runCatching snapshot
                val re = Regex("^/[A-Za-z0-9/_-]{1,100}$")
                val past = j["radar"]["past"].array.orEmpty().mapNotNull { f ->
                    val t = f["time"].double ?: return@mapNotNull null
                    val p = f["path"].string?.takeIf { re.matches(it) } ?: return@mapNotNull null
                    Frame(t.toLong(), p)
                }
                if (past.isEmpty()) return@runCatching snapshot
                Snapshot(host.trimEnd('/'), past.sortedBy { it.time }).also { snapshot = it; fetchedAt = System.currentTimeMillis() }
            }.getOrNull()
        }
    }

    fun colorCode(scheme: String?): Int = when (scheme) {
        "original" -> 1; "titan" -> 3; "twc" -> 4; "meteored" -> 5; "nexrad" -> 6; "rainbow" -> 7; "darkSky" -> 8
        else -> 2 // universalBlue
    }

}

/**
 * RainViewer tiles of one frame. The radar is served up to zoom 7; deeper map tiles are cut from their zoom-7 parent (the
 * caller draws the sub-rectangle). Memory only: radar frames are short-lived.
 */
internal object RadarTiles {
    const val MAX_Z = 7
    private val memory = LruCache<String, Bitmap>(64)
    private val inFlight = HashSet<String>()
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(4))
    var arrivals by mutableIntStateOf(0)
        private set

    fun get(base: String, z: Int, x: Int, y: Int): Bitmap? {
        val url = base.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")
        synchronized(memory) { memory.get(url) }?.let { return it }
        synchronized(inFlight) { if (!inFlight.add(url)) return null }
        scope.launch {
            val b = runCatching {
                Http.plain.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful || r.body.contentLength() > 1_000_000) null
                    else r.body.bytes().takeIf { it.size < 1_000_000 }?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                }
            }.getOrNull()
            synchronized(inFlight) { inFlight -= url }
            if (b != null) { synchronized(memory) { memory.put(url, b) }; arrivals++ }
        }
        return null
    }

    fun template(host: String, path: String, color: Int, smooth: Boolean, snow: Boolean) =
        "$host$path/256/{z}/{x}/{y}/$color/${if (smooth) 1 else 0}_${if (snow) 1 else 0}.png"
}

private class Marker(val lat: Double, val lon: Double, val icon: String?, val tint: Color?, val label: String?, val home: Boolean)

/**
 * `RadarMap`: OpenStreetMap with RainViewer's past frames, animated natively; the centre defaults to HA's home zone,
 * which never reaches the plugin. Needs manifest `permissions.weatherRadar`.
 */
@Composable
internal fun PluginRadarMap(p: Map<String, JSON>) {
    val palette = LocalPalette.current
    val store = LocalStore.current
    val ctx = LocalPluginContext.current
    val still = LocalStillFrames.current
    val radius = (p["cornerRadius"].double ?: 0.0).toFloat().dp
    val allowed = ctx.caps?.weatherRadar == true
    val zone by entityState("zone.home")
    val home = zone.attributes.let { a ->
        val la = a["latitude"].double; val lo = a["longitude"].double
        if (la != null && lo != null) la to lo else null
    }
    val lat = p["latitude"].double; val lon = p["longitude"].double
    val center = if (lat != null && lon != null) lat to lon else home
    val label = p.a11y ?: tr("Weather radar")
    Box(
        Modifier.fillMaxWidth().then(if (p["height"] == null) Modifier.heightIn(min = 300.dp) else Modifier.fillMaxSize()).clip(RoundedCornerShape(radius))
            .semantics { contentDescription = label },
    ) {
        when {
            !allowed -> RadarPlaceholder(tr("Weather radar is not allowed for this extension"))
            center == null -> RadarPlaceholder(tr("Set Home Assistant's home location to show the radar"))
            else -> RadarMapContent(p, center, home.takeIf { p["homeMarker"].bool == true }, offline = store.connection.mock != null || still)
        }
    }
}

@Composable
private fun RadarPlaceholder(text: String) {
    val palette = LocalPalette.current
    Box(Modifier.fillMaxSize().background(palette.primary.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MdiIcon("mdi:weather-rainy", palette.secondary, 18.dp)
            Text(text, style = TextStyle(fontSize = 13.sp), color = palette.secondary)
        }
    }
}

@Composable
private fun RadarMapContent(p: Map<String, JSON>, center: Pair<Double, Double>, home: Pair<Double, Double>?, offline: Boolean) {
    val palette = LocalPalette.current
    val cache = TileCache.of(LocalContext.current, "Homatic-Android/${BuildConfig.VERSION_NAME} (+https://homatic.app)")
    val count = max(1, min(13, (p["frames"].double ?: 5.0).toInt()))
    var snapshot by remember { mutableStateOf<RainViewer.Snapshot?>(null) }
    var index by remember { mutableStateOf(0) }
    var playing by remember { mutableStateOf(p["startPaused"].bool != true) }
    var recenter by remember { mutableIntStateOf(0) }
    var zoomDelta by remember { mutableDoubleStateOf(0.0) }
    val shown = snapshot?.frames?.takeLast(count).orEmpty()
    val i = min(index, max(0, shown.size - 1))
    LaunchedEffect(offline) {
        // Offline catalog: the map and markers only, no RainViewer.
        if (offline) return@LaunchedEffect
        while (isActive) {
            RainViewer.load()?.let { r ->
                val wasLast = index >= (snapshot?.frames?.takeLast(count)?.size ?: 1) - 1
                snapshot = r
                val n = r.frames.takeLast(count).size
                if (wasLast || index >= n) index = max(0, n - 1)
            }
            delay(300_000)
        }
    }
    LaunchedEffect(playing, shown.size) {
        if (!playing || shown.size <= 1) return@LaunchedEffect
        val frameMs = max(100.0, p["frameMs"].double ?: 500.0).toLong()
        val restartMs = max(0.0, p["restartMs"].double ?: 1000.0).toLong()
        while (isActive) {
            val last = index >= shown.size - 1
            delay(frameMs + if (last) restartMs else 0)
            index = if (last) 0 else index + 1
        }
    }
    val markers = remember(p["markers"], home) {
        buildList {
            home?.let { add(Marker(it.first, it.second, null, null, null, true)) }
            p["markers"].array.orEmpty().take(16).forEach { j ->
                val la = j["latitude"].double ?: return@forEach
                val lo = j["longitude"].double ?: return@forEach
                add(Marker(la, lo, j["icon"].string, PluginColors.color(j["color"].string, palette), j["label"].string, false))
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        RadarCanvas(p, center, markers, home, snapshot?.host, shown.getOrNull(i), cache, recenter, zoomDelta)
        Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Box {
                    if (p["showTimestamp"].bool != false) shown.getOrNull(i)?.let { f ->
                        Box(Modifier.clip(RoundedCornerShape(6.dp)).background(glass(palette.dark)).padding(horizontal = 6.dp, vertical = 3.dp)) {
                            Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(f.time * 1000)),
                                style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = palette.primary)
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (p["showZoom"].bool == true) {
                        MapButton("mdi:plus", tr("Zoom in")) { zoomDelta += 1 }
                        MapButton("mdi:minus", tr("Zoom out")) { zoomDelta -= 1 }
                    }
                    if (p["showRecenter"].bool == true) MapButton("mdi:navigation-outline", tr("Back to the start view")) { zoomDelta = 0.0; recenter++ }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (p["showPlayback"].bool == true && shown.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MapButton("mdi:skip-previous", tr("Previous frame")) { playing = false; index = (i - 1 + shown.size) % shown.size }
                    MapButton(if (playing) "mdi:pause" else "mdi:play", if (playing) tr("Pause") else tr("Play")) { playing = !playing }
                    MapButton("mdi:skip-next", tr("Next frame")) { playing = false; index = (i + 1) % shown.size }
                }
                if (p["showProgress"].bool == true && shown.size > 1) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    shown.indices.forEach { k ->
                        Box(
                            Modifier.weight(1f).height(5.dp).clip(CircleShape).background(if (k == i) Theme.accent else Color.White.copy(alpha = 0.55f))
                                .clickable { playing = false; index = k },
                        )
                    }
                }
            }
        }
    }
}

private fun glass(dark: Boolean) = if (dark) Color(0xCC2C2C2E) else Color(0xCCF2F2F7)

@Composable
private fun MapButton(icon: String, label: String, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Box(
        Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(glass(palette.dark)).clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { MdiIcon(icon, palette.primary, 18.dp) }
}

/** The base map, the current radar frame, range rings and markers. The view only moves when the configured centre / zoom, the size or a recenter changes. */
@Composable
private fun RadarCanvas(
    p: Map<String, JSON>, center: Pair<Double, Double>, markers: List<Marker>, home: Pair<Double, Double>?,
    host: String?, frame: RainViewer.Frame?, cache: TileCache, recenter: Int, zoomDelta: Double,
) {
    val palette = LocalPalette.current
    val interactive = p["interactive"].bool != false
    val scroll = interactive && p["scroll"].bool != false
    val dark = when (p["mapStyle"].string) { "dark" -> true; "light" -> false; else -> palette.dark }
    BoxWithConstraints(Modifier.fillMaxSize().background(if (dark) Color(0xFF1B2233) else Color(0xFFE8E6E0))) {
        val w = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val h = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val configured = min(18.0, max(1.0, (p["zoom"].double ?: 7.0)))
        val key = listOf(center.first, center.second, configured, w.toInt(), recenter)
        var lat by remember(key) { mutableDoubleStateOf(center.first) }
        var lon by remember(key) { mutableDoubleStateOf(center.second) }
        var userZoom by remember(key) { mutableDoubleStateOf(configured) }
        // Web-map zoom for 256 dp tiles (what MapKit's region gives iOS); the maths below is in pixels, so shift it by the density.
        val shift = ln(LocalDensity.current.density.toDouble()) / ln(2.0)
        val zoom = min(18.0, max(1.0, if (userZoom == configured) configured + zoomDelta else userZoom + zoomDelta)) + shift
        fun sx(lo: Double) = (MapTiles.worldX(lo, zoom) - MapTiles.worldX(lon, zoom) + w / 2).toFloat()
        fun sy(la: Double) = (MapTiles.worldY(la, zoom) - MapTiles.worldY(lat, zoom) + h / 2).toFloat()
        val filter = if (dark) ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(0.62f, 0.62f, 0.66f, 1f) }) else null
        val base = if (frame != null && host != null) RadarTiles.template(host, frame.path, RainViewer.colorCode(p["colorScheme"].string),
            p["smooth"].bool != false, p["snow"].bool == true) else null
        val opacity = (p["radarOpacity"].double ?: 1.0).toFloat().coerceIn(0f, 1f)
        val unit = if (p["rangeUnit"].string == "mi") 1609.344 else 1000.0
        val ringCenter = markers.firstOrNull { !it.home }?.let { it.lat to it.lon } ?: home ?: center
        Canvas(
            Modifier.fillMaxSize().pointerInput(interactive, scroll) {
                if (!interactive) return@pointerInput
                detectTransformGestures { centroid, pan, gestureZoom, _ ->
                    val z0 = zoom
                    val z1 = (z0 + ln(gestureZoom.toDouble()) / ln(2.0)).coerceIn(1.0 + shift, 18.0 + shift)
                    val px = MapTiles.worldX(lon, z0) + centroid.x - w / 2
                    val py = MapTiles.worldY(lat, z0) + centroid.y - h / 2
                    val pLon = MapTiles.lon(px, z0); val pLat = MapTiles.lat(py, z0)
                    val pan2 = if (scroll) pan else Offset.Zero
                    val cx = MapTiles.worldX(pLon, z1) - (centroid.x + pan2.x - w / 2)
                    val cy = MapTiles.worldY(pLat, z1) - (centroid.y + pan2.y - h / 2)
                    userZoom = z1 - shift - zoomDelta
                    lon = MapTiles.lon(cx, z1)
                    lat = MapTiles.lat(cy.coerceIn(0.0, MapTiles.worldSize(z1)), z1).coerceIn(-MapTiles.MAX_LAT, MapTiles.MAX_LAT)
                }
            },
        ) {
            cache.arrivals; RadarTiles.arrivals // repaint when a tile arrives
            val tz = zoom.roundToInt().coerceIn(0, MapTiles.MAX_ZOOM)
            val k = 2.0.pow(zoom - tz)
            val tile = (MapTiles.TILE * k).toFloat()
            val left = MapTiles.worldX(lon, tz.toDouble()) - w / 2 / k
            val top = MapTiles.worldY(lat, tz.toDouble()) - h / 2 / k
            val n = 1 shl tz
            val x0 = MapTiles.tileIndex(left); val x1 = MapTiles.tileIndex(left + w / k)
            val y0 = MapTiles.tileIndex(top).coerceAtLeast(0); val y1 = MapTiles.tileIndex(top + h / k).coerceAtMost(n - 1)
            for (ty in y0..y1) for (tx in x0..x1) {
                val dst = IntOffset(floor((tx * MapTiles.TILE - left) * k).toInt(), floor((ty * MapTiles.TILE - top) * k).toInt())
                val size = IntSize(tile.toInt() + 1, tile.toInt() + 1)
                val wx = MapTiles.wrapX(tx, tz)
                val bmp = cache.get(tz, wx, ty)
                if (bmp != null) drawImage(bmp.asImageBitmap(), dstOffset = dst, dstSize = size, colorFilter = filter)
                else if (tz > 0) cache.peek(tz - 1, wx shr 1, ty shr 1)?.let { parent ->
                    val half = MapTiles.TILE / 2
                    drawImage(parent.asImageBitmap(), srcOffset = IntOffset((wx and 1) * half, (ty and 1) * half), srcSize = IntSize(half, half),
                        dstOffset = dst, dstSize = size, colorFilter = filter)
                }
                if (base != null) {
                    val rz = min(tz, RadarTiles.MAX_Z); val dz = tz - rz
                    val r = RadarTiles.get(base, rz, wx shr dz, ty shr dz)
                    if (r != null) {
                        val side = 256 shr dz
                        val ox = (wx - ((wx shr dz) shl dz)) * side; val oy = (ty - ((ty shr dz) shl dz)) * side
                        drawImage(r.asImageBitmap(), srcOffset = IntOffset(ox, oy), srcSize = IntSize(side, side), dstOffset = dst, dstSize = size, alpha = opacity)
                    }
                }
            }
            if (p["showRange"].bool == true) {
                val ring = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
                for (r in listOf(50.0, 100.0, 150.0, 200.0)) {
                    drawCircle(palette.primary.copy(alpha = 0.55f), (r * unit / MapTiles.metersPerPixel(ringCenter.first, zoom)).toFloat(),
                        Offset(sx(ringCenter.second), sy(ringCenter.first)), style = ring)
                }
            }
        }
        markers.forEach { m ->
            Box(
                Modifier.offset { IntOffset((sx(m.lon) - 14.dp.toPx()).roundToInt(), (sy(m.lat) - 28.dp.toPx()).roundToInt()) },
                contentAlignment = Alignment.TopCenter,
            ) {
                val tint = m.tint ?: if (m.home) Color(0xFF0A84FF) else Color(0xFFFF453A)
                Box(Modifier.size(28.dp).background(tint, CircleShape), contentAlignment = Alignment.Center) {
                    MdiIcon(if (m.home) "mdi:home" else (m.icon ?: "mdi:map-marker"), Color.White, 16.dp)
                }
                m.label?.let {
                    Text(it, style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = palette.primary, textAlign = TextAlign.Center, maxLines = 1,
                        modifier = Modifier.offset(y = 30.dp))
                }
            }
        }
    }
}
