package com.istvanmakary.homatic.core.cards

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MapTilesTest {
    @Test fun worldPixelsAtZoomZeroAreTheTile() {
        assertEquals(128.0, MapTiles.worldX(0.0, 0.0), 1e-9)
        assertEquals(128.0, MapTiles.worldY(0.0, 0.0), 1e-9)
        assertEquals(0.0, MapTiles.worldX(-180.0, 3.0), 1e-9)
        assertEquals(2048.0, MapTiles.worldX(180.0, 3.0), 1e-9)
    }

    @Test fun roundTripsLatLon() {
        for (z in listOf(2.0, 11.5, 19.0)) {
            val lat = 47.4979
            val lon = 19.0402
            assertEquals(lat, MapTiles.lat(MapTiles.worldY(lat, z), z), 1e-9)
            assertEquals(lon, MapTiles.lon(MapTiles.worldX(lon, z), z), 1e-9)
        }
    }

    @Test fun tileOfBudapestAtZoom10() {
        assertEquals(566, MapTiles.tileIndex(MapTiles.worldX(19.0402, 10.0)))
        assertEquals(358, MapTiles.tileIndex(MapTiles.worldY(47.4979, 10.0)))
    }

    @Test fun wrapsColumnsAndBuildsUrl() {
        assertEquals(7, MapTiles.wrapX(-1, 3))
        assertEquals(0, MapTiles.wrapX(8, 3))
        assertEquals("https://tile.openstreetmap.org/10/566/358.png", MapTiles.url(10, 566, 358))
    }

    @Test fun clampsPolarLatitudes() {
        assertTrue(MapTiles.worldY(89.9, 2.0) >= 0.0)
        assertTrue(MapTiles.worldY(-89.9, 2.0) <= MapTiles.worldSize(2.0))
    }

    @Test fun zoomToFitWholeWorldWidth() {
        assertEquals(0.0, MapTiles.zoomToFit(0.0, 170.0, 360.0, 256.0, 256.0, minZoom = 0.0), 1e-9)
        assertEquals(1.0, MapTiles.zoomToFit(0.0, 170.0, 360.0, 256.0, 256.0), 1e-9)
    }

    @Test fun zoomToFitSmallRegion() {
        val z = MapTiles.zoomToFit(47.5, 0.02, 0.02, 390.0, 240.0)
        assertTrue(MapTiles.worldX(0.02, z) - MapTiles.worldX(0.0, z) <= 390.0 + 1e-6)
        assertTrue(MapTiles.worldY(47.49, z) - MapTiles.worldY(47.51, z) <= 240.0 + 1e-6)
        val z2 = z + 0.01 // a little closer no longer fits
        assertTrue(MapTiles.worldX(0.02, z2) - MapTiles.worldX(0.0, z2) > 390.0 ||
            MapTiles.worldY(47.49, z2) - MapTiles.worldY(47.51, z2) > 240.0)
    }

    @Test fun zoomToFitCapsAtMaxZoomAndMetersPerPixel() {
        assertEquals(19.0, MapTiles.zoomToFit(10.0, 0.0, 0.0, 400.0, 300.0), 1e-9)
        assertEquals(156543.03392, MapTiles.metersPerPixel(0.0, 0.0), 1e-3)
    }
}
