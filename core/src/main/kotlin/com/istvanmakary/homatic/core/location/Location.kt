package com.istvanmakary.homatic.core.location

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.json
import kotlinx.serialization.Serializable
import java.text.Normalizer
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/** A HA zone as watched here (`zone.*` state attributes). */
@Serializable
data class Zone(val id: String, val latitude: Double, val longitude: Double, val radius: Double) {
    fun distanceTo(lat: Double, lon: Double): Double = LocationMath.distance(latitude, longitude, lat, lon)
    fun contains(lat: Double, lon: Double): Boolean = distanceTo(lat, lon) <= radius
}

/** Great-circle maths on the WGS84 mean radius, enough for 100 m zones. */
object LocationMath {
    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
        val dp = p2 - p1; val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }
}

/** A position fix, as much as Android knows of it (null: invalid / not available). */
data class Fix(
    val latitude: Double,
    val longitude: Double,
    /** Metres; null when unknown. */
    val accuracy: Double? = null,
    val altitude: Double? = null,
    val verticalAccuracy: Double? = null,
    /** m/s. */
    val speed: Double? = null,
    /** Degrees. */
    val course: Double? = null,
)

object LocationZones {
    /** Play Services' geofencing watches at most 100 regions per app. */
    const val MAX_ZONES = 100

    /** The smallest radius watched: smaller geofences are unreliable. */
    const val MIN_RADIUS = 100.0

    /** HA's zones – home first, then the nearest – up to what the platform can watch. */
    fun from(states: List<Entity>, nearLat: Double? = null, nearLon: Double? = null, max: Int = MAX_ZONES): List<Zone> {
        val all = states.filter { it.domain == "zone" }.mapNotNull { e ->
            val lat = e.attributes["latitude"].double ?: return@mapNotNull null
            val lon = e.attributes["longitude"].double ?: return@mapNotNull null
            Zone(e.id, lat, lon, maxOf(e.attributes["radius"].double ?: 100.0, MIN_RADIUS))
        }
        val here = if (nearLat != null && nearLon != null) nearLat to nearLon else null
        return all.sortedWith { a, b ->
            val ha = a.id == "zone.home"; val hb = b.id == "zone.home"
            when {
                ha != hb -> if (ha) -1 else 1
                here == null -> a.id.compareTo(b.id)
                else -> a.distanceTo(here.first, here.second).compareTo(b.distanceTo(here.first, here.second))
            }
        }.take(max)
    }
}

/** The Companion app's `update_location` data; values Android marks invalid are left out. */
object LocationPayload {
    fun data(fix: Fix, battery: Int?): Map<String, JSON> {
        val d = linkedMapOf<String, JSON>(
            "gps" to json(listOf(fix.latitude, fix.longitude)),
            "gps_accuracy" to json(rounded(maxOf(fix.accuracy ?: 0.0, 0.0))),
        )
        if (battery != null && battery >= 0) d["battery"] = json(battery.toLong())
        fix.speed?.takeIf { it >= 0 }?.let { d["speed"] = json(rounded(it)) }
        fix.course?.takeIf { it >= 0 }?.let { d["course"] = json(rounded(it)) }
        val va = fix.verticalAccuracy
        if (va != null && va > 0 && fix.altitude != null) {
            d["altitude"] = json(rounded(fix.altitude))
            d["vertical_accuracy"] = json(rounded(va))
        }
        return d
    }

    /** The webhook request body. */
    fun body(fix: Fix, battery: Int?): JSON = json(mapOf("type" to "update_location", "data" to data(fix, battery)))

    private fun rounded(x: Double): Long = x.roundToLong()
}

/**
 * The app's `mobile_app` registration in Home Assistant: the webhook it reports to (location now; push token changes and
 * notification actions with push) – the webhook id fires events without any other credential, so it is stored sealed
 * (iOS `PushRegistration`).
 */
@Serializable
data class MobileAppRegistration(
    val webhookID: String,
    /** null: registered for location only, notifications off. */
    val pushToken: String? = null,
    /** `notify.<service>` HA made from the device name. */
    val service: String,
) {
    /** The `device_tracker` HA makes from the same device name (location). */
    val trackerEntity: String get() = "device_tracker." + service.removePrefix("mobile_app_")

    companion object {
        /** Like the Companion app's "Istvan Makary's Pixel 9", plus "Homatic" so the two `notify` services don't collide. */
        fun deviceName(user: String, model: String): String {
            val u = user.trim()
            return if (u.isEmpty()) "$model Homatic" else "$u’s $model Homatic"
        }

        /** The `notify.mobile_app_<slug>` service HA makes from the device name (its `slugify`: accents folded, apostrophes dropped, other non-alphanumerics → `_`). */
        fun service(deviceName: String): String {
            val folded = Normalizer.normalize(deviceName.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
                .replace("’", "").replace("'", "")
            val slug = folded.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.joinToString("_")
            return "mobile_app_$slug"
        }

        /** The `api/mobile_app/registrations` body (also the `update_registration` data without the id fields). */
        fun registerBody(deviceID: String, appID: String, name: String, appVersion: String, manufacturer: String, model: String, osVersion: String, pushData: Map<String, String>? = null): Map<String, JSON> =
            mapOf(
                "device_id" to json(deviceID), "app_id" to json(appID), "app_name" to json("Homatic"), "device_name" to json(name),
                "os_name" to json("Android"), "supports_encryption" to json(false),
            ) + deviceInfo(appVersion, manufacturer, model, osVersion, pushData)

        fun deviceInfo(appVersion: String, manufacturer: String, model: String, osVersion: String, pushData: Map<String, String>? = null): Map<String, JSON> =
            mapOf(
                "app_version" to json(appVersion), "manufacturer" to json(manufacturer),
                "model" to json(model), "os_version" to json(osVersion), "app_data" to json(pushData ?: emptyMap<String, String>()),
            )
    }
}
