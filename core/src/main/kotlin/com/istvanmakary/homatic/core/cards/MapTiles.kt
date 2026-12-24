package com.istvanmakary.homatic.core.cards

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sinh
import kotlin.math.tan

/**
 * Slippy-map (Web Mercator, 256 px tiles) math for the map card's OpenStreetMap tiles: latitude / longitude ↔ world
 * pixel at a (fractional) zoom, tile addresses, the tile URL and the zoom that fits a region into a view.
 */
object MapTiles {
    const val TILE = 256
    const val MAX_ZOOM = 19
    /** Mercator stops at about ±85.0511°. */
    const val MAX_LAT = 85.0511287798

    fun url(z: Int, x: Int, y: Int) = "https://tile.openstreetmap.org/$z/$x/$y.png"

    /** Pixels along one side of the whole world at `zoom`. */
    fun worldSize(zoom: Double): Double = TILE * Math.pow(2.0, zoom)

    fun worldX(lon: Double, zoom: Double): Double = (lon + 180) / 360 * worldSize(zoom)

    fun worldY(lat: Double, zoom: Double): Double {
        val r = Math.toRadians(lat.coerceIn(-MAX_LAT, MAX_LAT))
        return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * worldSize(zoom)
    }

    fun lon(worldX: Double, zoom: Double): Double = worldX / worldSize(zoom) * 360 - 180

    fun lat(worldY: Double, zoom: Double): Double =
        Math.toDegrees(atan(sinh(PI * (1 - 2 * worldY / worldSize(zoom)))))

    /** Tile column / row holding a world pixel (not wrapped or clamped). */
    fun tileIndex(world: Double): Int = floor(world / TILE).toInt()

    /** Tile column wrapped around the antimeridian into `0 until 2^z`. */
    fun wrapX(x: Int, z: Int): Int = Math.floorMod(x, 1 shl z)

    /** Metres one pixel covers at `lat` (256 px tiles): converts a zone radius to pixels. */
    fun metersPerPixel(lat: Double, zoom: Double): Double =
        2 * PI * 6_378_137.0 * cos(Math.toRadians(lat)) / worldSize(zoom)

    /**
     * The largest zoom (clamped to [minZoom]..[MAX_ZOOM]) at which a region of `latSpan` × `lonSpan` degrees around
     * `lat` still fits a `widthPx` × `heightPx` view.
     */
    fun zoomToFit(lat: Double, latSpan: Double, lonSpan: Double, widthPx: Double, heightPx: Double, minZoom: Double = 1.0): Double {
        if (widthPx <= 0 || heightPx <= 0) return minZoom
        val top = worldY(min(lat + latSpan / 2, MAX_LAT), 0.0) / TILE
        val bottom = worldY(max(lat - latSpan / 2, -MAX_LAT), 0.0) / TILE
        val yFraction = bottom - top
        val xFraction = lonSpan / 360
        val zx = if (xFraction > 0) ln(widthPx / (TILE * xFraction)) / ln(2.0) else MAX_ZOOM.toDouble()
        val zy = if (yFraction > 0) ln(heightPx / (TILE * yFraction)) / ln(2.0) else MAX_ZOOM.toDouble()
        return min(zx, zy).coerceIn(minZoom, MAX_ZOOM.toDouble())
    }
}
