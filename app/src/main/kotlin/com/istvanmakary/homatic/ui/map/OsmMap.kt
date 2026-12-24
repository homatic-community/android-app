package com.istvanmakary.homatic.ui.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.BuildConfig
import com.istvanmakary.homatic.core.cards.MapTiles
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** A person / device pin on the map. */
class MapPin(val id: String, val name: String, val icon: String, val lat: Double, val lon: Double)

/** A zone: a disc of `radius` metres. */
class MapZone(val lat: Double, val lon: Double, val radius: Double)

/**
 * OpenStreetMap tiles under pins and zones, panned with one finger and zoomed with two (like MapKit in the iOS card).
 * Starts at the zoom that fits `latSpan` × `lonSpan` around the centre. Tiles come from [TileCache].
 */
@Composable
fun OsmMap(
    centerLat: Double, centerLon: Double, latSpan: Double, lonSpan: Double,
    pins: List<MapPin>, zones: List<MapZone>, zoneColor: Color,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val cache = TileCache.of(LocalContext.current, "Homatic-Android/${BuildConfig.VERSION_NAME} (+https://homatic.app)")
    BoxWithConstraints(modifier.background(if (palette.dark) Color(0xFF1B2233) else Color(0xFFE8E6E0))) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        var lat by remember(centerLat, centerLon, latSpan, lonSpan) { mutableDoubleStateOf(centerLat) }
        var lon by remember(centerLat, centerLon, latSpan, lonSpan) { mutableDoubleStateOf(centerLon) }
        var zoom by remember(centerLat, centerLon, latSpan, lonSpan) { mutableDoubleStateOf(MapTiles.zoomToFit(centerLat, latSpan, lonSpan, w.toDouble(), h.toDouble())) }
        // Screen position (px) of a coordinate at the current view.
        fun sx(lo: Double) = (MapTiles.worldX(lo, zoom) - MapTiles.worldX(lon, zoom) + w / 2).toFloat()
        fun sy(la: Double) = (MapTiles.worldY(la, zoom) - MapTiles.worldY(lat, zoom) + h / 2).toFloat()
        val dark = if (palette.dark) ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(0.62f, 0.62f, 0.66f, 1f) }) else null

        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectTransformGestures { centroid, pan, gestureZoom, _ ->
                    val z0 = zoom
                    val z1 = (z0 + ln(gestureZoom.toDouble()) / ln(2.0)).coerceIn(2.0, MapTiles.MAX_ZOOM.toDouble())
                    // The point under the fingers stays under them while zooming, and follows the pan.
                    val px = MapTiles.worldX(lon, z0) + centroid.x - w / 2
                    val py = MapTiles.worldY(lat, z0) + centroid.y - h / 2
                    val pLon = MapTiles.lon(px, z0)
                    val pLat = MapTiles.lat(py, z0)
                    val cx = MapTiles.worldX(pLon, z1) - (centroid.x + pan.x - w / 2)
                    val cy = MapTiles.worldY(pLat, z1) - (centroid.y + pan.y - h / 2)
                    zoom = z1
                    lon = MapTiles.lon(cx, z1)
                    lat = MapTiles.lat(cy.coerceIn(0.0, MapTiles.worldSize(z1)), z1).coerceIn(-MapTiles.MAX_LAT, MapTiles.MAX_LAT)
                }
            },
        ) {
            cache.arrivals // repaint when a tile arrives
            val tz = zoom.roundToInt().coerceIn(0, MapTiles.MAX_ZOOM)
            val k = 2.0.pow(zoom - tz)
            val tile = (MapTiles.TILE * k).toFloat()
            val left = MapTiles.worldX(lon, tz.toDouble()) - w / 2 / k
            val top = MapTiles.worldY(lat, tz.toDouble()) - h / 2 / k
            val n = 1 shl tz
            val x0 = MapTiles.tileIndex(left)
            val x1 = MapTiles.tileIndex(left + w / k)
            val y0 = MapTiles.tileIndex(top).coerceAtLeast(0)
            val y1 = MapTiles.tileIndex(top + h / k).coerceAtMost(n - 1)
            for (ty in y0..y1) for (tx in x0..x1) {
                val dst = IntOffset(floor((tx * MapTiles.TILE - left) * k).toInt(), floor((ty * MapTiles.TILE - top) * k).toInt())
                val size = IntSize(tile.toInt() + 1, tile.toInt() + 1)
                val wx = MapTiles.wrapX(tx, tz)
                val bmp = cache.get(tz, wx, ty)
                if (bmp != null) {
                    drawImage(bmp.asImageBitmap(), dstOffset = dst, dstSize = size, colorFilter = dark)
                } else if (tz > 0) {
                    // Meanwhile: the quadrant of the parent tile, if that one is in.
                    cache.peek(tz - 1, wx shr 1, ty shr 1)?.let { parent ->
                        val half = MapTiles.TILE / 2
                        drawImage(parent.asImageBitmap(), srcOffset = IntOffset((wx and 1) * half, (ty and 1) * half), srcSize = IntSize(half, half),
                            dstOffset = dst, dstSize = size, colorFilter = dark)
                    }
                }
            }
            zones.forEach { z ->
                val r = (z.radius / MapTiles.metersPerPixel(z.lat, zoom)).toFloat()
                drawCircle(zoneColor, r, Offset(sx(z.lon), sy(z.lat)))
            }
        }
        pins.forEach { p ->
            Box(
                Modifier.offset { IntOffset((sx(p.lon) - 16.dp.toPx()).roundToInt(), (sy(p.lat) - 16.dp.toPx()).roundToInt()) },
                contentAlignment = Alignment.TopCenter,
            ) { PinView(p) }
        }
    }
}

/** The pin glyph on a disc with its name underneath. */
@Composable
fun PinView(p: MapPin) {
    val palette = LocalPalette.current
    Box(Modifier.size(32.dp).background(palette.cardFill, CircleShape).background(Theme.accent.copy(alpha = 0.2f), CircleShape), contentAlignment = Alignment.Center) {
        MdiIcon(p.icon, Theme.accent, 18.dp)
    }
    Text(p.name, fontSize = 10.sp, color = palette.primary, textAlign = TextAlign.Center, maxLines = 1,
        modifier = Modifier.offset(y = 34.dp))
}
