package com.istvanmakary.homatic.core.location

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.HAJson
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.support.entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Port of LocationTests.swift: which zones are watched and the `update_location` data HA gets. */
class LocationTest {
    private fun zone(id: String, lat: Double, lon: Double, radius: Double? = null): Entity =
        entity(id, "zoning", buildMap { put("latitude", lat); put("longitude", lon); radius?.let { put("radius", it) } })

    @Test fun zonesHomeFirstThenNearest() {
        val states = listOf(zone("zone.far", 47.0, 19.0), zone("zone.near", 47.5, 19.05, 50.0), zone("zone.home", 47.6, 19.1, 200.0),
            entity("zone.broken"), zone("light.x", 47.5, 19.05))
        val zones = LocationZones.from(states, 47.5, 19.05)
        assertEquals(listOf("zone.home", "zone.near", "zone.far"), zones.map { it.id })
        assertEquals(200.0, zones[0].radius)
        assertEquals(100.0, zones[1].radius) // small geofences are unreliable: at least 100 m
        assertEquals(100.0, zones[2].radius) // HA's default
    }

    @Test fun zonesWithoutPositionAreSortedById() {
        val states = listOf(zone("zone.b", 47.0, 19.0), zone("zone.a", 47.5, 19.0), zone("zone.home", 47.1, 19.0))
        assertEquals(listOf("zone.home", "zone.a", "zone.b"), LocationZones.from(states).map { it.id })
    }

    @Test fun zonesCappedAtWhatThePlatformWatches() {
        val states = (0 until 130).map { zone("zone.z$it", 47 + it / 1000.0, 19.0) }
        assertEquals(LocationZones.MAX_ZONES, LocationZones.from(states).size)
        assertEquals(100, LocationZones.MAX_ZONES)
    }

    @Test fun distanceAndContains() {
        val z = Zone("zone.home", 47.5, 19.05, 100.0)
        assertTrue(z.contains(47.5004, 19.05)) // ~44 m
        assertFalse(z.contains(47.502, 19.05)) // ~222 m
        assertEquals(111_195.0, LocationMath.distance(47.0, 19.0, 48.0, 19.0), 100.0)
    }

    @Test fun payloadLeavesOutInvalidValues() {
        val l = Fix(47.5, 19.05, accuracy = 12.6, altitude = 120.4, verticalAccuracy = null, speed = 3.2, course = null)
        val d = LocationPayload.data(l, 83)
        assertEquals(json(listOf(47.5, 19.05)), d["gps"])
        assertEquals(13.0, d["gps_accuracy"].double)
        assertEquals(83.0, d["battery"].double)
        assertEquals(3.0, d["speed"].double)
        assertNull(d["course"])
        assertNull(d["altitude"])
        assertNull(LocationPayload.data(l, null)["battery"]) // unknown
        assertNull(LocationPayload.data(l, -1)["battery"])
        val full = LocationPayload.data(l.copy(verticalAccuracy = 4.4, course = 90.0), 50)
        assertEquals(120.0, full["altitude"].double)
        assertEquals(4.0, full["vertical_accuracy"].double)
        assertEquals(90.0, full["course"].double)
    }

    @Test fun webhookBody() {
        val body = HAJson.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), LocationPayload.body(Fix(47.5, 19.0), null))
        assertTrue(body.startsWith("""{"type":"update_location","data":{"gps":[47.5,19]"""))
    }
}

class MobileAppRegistrationTest {
    @Test fun trackerEntityFollowsService() {
        val r = MobileAppRegistration("x", null, "mobile_app_istis_pixel_homatic")
        assertEquals("device_tracker.istis_pixel_homatic", r.trackerEntity)
    }

    @Test fun deviceNameAndService() {
        assertEquals("Istvan Makary’s Pixel 9 Homatic", MobileAppRegistration.deviceName(" Istvan Makary ", "Pixel 9"))
        assertEquals("Pixel 9 Homatic", MobileAppRegistration.deviceName("  ", "Pixel 9"))
        assertEquals("mobile_app_istvan_makarys_pixel_9_homatic", MobileAppRegistration.service("Istvan Makary’s Pixel 9 Homatic"))
        assertEquals("mobile_app_istis_pixel_9_homatic", MobileAppRegistration.service("Ístis Pixel 9 Homatic"))
        assertEquals("mobile_app_arvizturo_tukorfurogep", MobileAppRegistration.service("Árvíztűrő tükörfúrógép"))
    }

    @Test fun registrationWithoutPushTokenDecodes() {
        val s = MobileAppRegistration.serializer()
        val old = HAJson.encodeToString(s, MobileAppRegistration("x", "token:00", "s"))
        assertEquals("token:00", HAJson.decodeFromString(s, old).pushToken)
        assertNull(HAJson.decodeFromString(s, """{"webhookID":"x","service":"s"}""").pushToken)
    }

    @Test fun registerBody() {
        val b = MobileAppRegistration.registerBody("dev", "com.istvanmakary.homatic", "Pixel Homatic", "0.1.0", "Google", "Pixel 9", "16")
        assertEquals("Android", (b["os_name"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertEquals("Homatic", (b["app_name"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertEquals(json(emptyMap<String, String>()), b["app_data"]) // no push data: HA has nowhere to push
    }
}
