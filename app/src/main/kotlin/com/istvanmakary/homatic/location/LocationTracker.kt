package com.istvanmakary.homatic.location

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.Build
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingClient
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.gms.tasks.Task
import com.istvanmakary.homatic.HomaticApp
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.HAJson
import com.istvanmakary.homatic.core.HAQuickClient
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.core.location.Fix
import com.istvanmakary.homatic.core.location.LocationMath
import com.istvanmakary.homatic.core.location.LocationPayload
import com.istvanmakary.homatic.core.location.LocationZones
import com.istvanmakary.homatic.core.location.Zone
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.profile.LocationPermission
import com.istvanmakary.homatic.ui.profile.LocationState
import com.istvanmakary.homatic.ui.profile.locationPermission
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import java.time.Instant
import kotlin.coroutines.resume

/**
 * The phone's location for Home Assistant's `device_tracker` (zones, `person`), like the Companion app (iOS
 * `LocationTracker`): Play Services geofences for HA's zones (home first, up to 100) and passive location updates
 * (bigger moves, ~500 m) wake the app, which reports to the `mobile_app` webhook (`update_location`). Needs "Allow all
 * the time"; no continuous GPS, so little battery. Turning it on is the user's choice (Profile → Location).
 */
class LocationTracker private constructor(context: Context) {
    private val context = context.applicationContext
    private val prefs = this.context.getSharedPreferences("location", Context.MODE_PRIVATE)
    val registrations = MobileAppStore(this.context)
    private val scope get() = (context as HomaticApp).scope

    private val _changes = MutableStateFlow(0)
    /** Bumped whenever [state] may have changed (the Profile page re-reads it). */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    @Volatile private var busy = false
    @Volatile private var error: String? = null

    /** The permission dialog was shown and the answer was no. */
    fun markAsked() { prefs.edit().putBoolean("asked", true).apply(); bump() }

    val isEnabled: Boolean get() = prefs.getBoolean("enabled", false)

    private var zones: List<Zone>
        get() = runCatching { HAJson.decodeFromString(ListSerializer(Zone.serializer()), prefs.getString("zones", "[]")!!) }.getOrDefault(emptyList())
        set(v) { prefs.edit().putString("zones", HAJson.encodeToString(ListSerializer(Zone.serializer()), v)).apply() }

    private var lastReport: Instant?
        get() = prefs.getLong("lastReport", 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli)
        set(v) { prefs.edit().putLong("lastReport", v?.toEpochMilli() ?: 0).apply() }

    private fun bump() = _changes.update { it + 1 }

    /** What the Profile → Location page shows. */
    fun state(): LocationState = LocationState(
        enabled = isEnabled,
        // Asked and still not granted: the system won't ask again, only its settings can change it.
        permission = locationPermission(context).let { if (it == LocationPermission.NotAsked && prefs.getBoolean("asked", false)) LocationPermission.Denied else it }, tracker = registrations.load()?.trackerEntity,
        zones = zones.size, lastReport = lastReport, busy = busy, error = error,
    )

    // MARK: Turn on / off

    /** The permission is asked by the UI first (fine location; background after an explanation). */
    suspend fun enable(userName: String) {
        error = null; busy = true; bump()
        try {
            if (locationPermission(context) == LocationPermission.NotAsked) {
                error = tr("Location is turned off for Homatic in the system settings.")
                Telemetry.signal("Location.enable", mapOf("result" to "denied"))
                return
            }
            try {
                registrations.ensure(userName)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                error = e.message
                Telemetry.signal("Location.enable", mapOf("result" to "failed", "kind" to Telemetry.kind(e)))
                return
            }
            prefs.edit().putBoolean("enabled", true).apply()
            startServices()
            Telemetry.signal("Location.enable", mapOf("result" to if (locationPermission(context) == LocationPermission.Always) "always" else "whenInUse"))
            refreshZones()
            reportCurrent()
        } finally { busy = false; bump() }
    }

    fun disable() {
        Telemetry.signal("Location.disable")
        prefs.edit().putBoolean("enabled", false).apply()
        stopServices()
        // The registration stays only if notifications still use it.
        if (registrations.load()?.pushToken == null) registrations.clear()
        bump()
    }

    /** Sign out: nothing is reported for the next account. */
    fun signedOut() {
        if (isEnabled) { prefs.edit().putBoolean("enabled", false).apply(); stopServices() }
        registrations.clear()
        prefs.edit().clear().apply()
        bump()
    }

    /** The registration was deleted in HA: nothing to report to. */
    fun registrationGone() {
        if (!isEnabled) return
        disable()
        registrations.clear()
        error = tr("This phone was removed from Home Assistant. Turn location on again to add it back.")
        bump()
    }

    suspend fun sendNow() {
        error = null; busy = true; bump()
        try { if (!reportCurrent()) error = error ?: tr("Couldn't get the phone's location.") } finally { busy = false; bump() }
    }

    // MARK: Services

    private fun pending(action: String, mutable: Boolean): PendingIntent =
        PendingIntent.getBroadcast(
            context, action.hashCode(), Intent(context, LocationReceiver::class.java).setAction(action).setPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE,
        )

    private val geofencing: GeofencingClient get() = LocationServices.getGeofencingClient(context)

    /** Geofences and passive updates don't survive a reboot (or an app update): set up again on every start. */
    @SuppressLint("MissingPermission")
    fun startServices() {
        if (!isEnabled || locationPermission(context) == LocationPermission.NotAsked) return
        runCatching {
            val request = LocationRequest.Builder(Priority.PRIORITY_PASSIVE, 5 * 60_000L).setMinUpdateDistanceMeters(500f).build()
            LocationServices.getFusedLocationProviderClient(context).requestLocationUpdates(request, pending(LocationReceiver.ACTION_UPDATE, mutable = true))
            applyZones(zones)
        }.onFailure { AppLog.actions.error("location services failed: ${Telemetry.describe(it)}") }
    }

    private fun stopServices() {
        runCatching {
            LocationServices.getFusedLocationProviderClient(context).removeLocationUpdates(pending(LocationReceiver.ACTION_UPDATE, mutable = true))
            geofencing.removeGeofences(pending(LocationReceiver.ACTION_GEOFENCE, mutable = true))
        }
        zones = emptyList()
    }

    /** Replaces the watched geofences; the first event of a new one is its current state (inside already: reported too). */
    @SuppressLint("MissingPermission")
    private fun applyZones(list: List<Zone>) {
        val pi = pending(LocationReceiver.ACTION_GEOFENCE, mutable = true)
        geofencing.removeGeofences(pi)
        if (list.isEmpty()) return
        val request = GeofencingRequest.Builder().setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER).addGeofences(
            list.map {
                Geofence.Builder().setRequestId(it.id).setCircularRegion(it.latitude, it.longitude, it.radius.toFloat())
                    .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                    .setExpirationDuration(Geofence.NEVER_EXPIRE).build()
            },
        ).build()
        geofencing.addGeofences(request, pi)
    }

    /** HA's zones – home first, then the nearest – up to what the platform watches. */
    suspend fun refreshZones() {
        if (!isEnabled) return
        val states = runCatching { HAQuickClient.allStates() }.getOrNull() ?: return
        val last = lastKnown()
        val found = LocationZones.from(states, last?.latitude, last?.longitude)
        if (found == zones) return
        zones = found
        runCatching { applyZones(found) }
        bump()
    }

    /** Back in the foreground / after a connect: HA's zones may have changed, and a fresh position is cheap now. */
    fun foregroundSync() {
        if (!isEnabled) return
        startServices()
        scope.launchIO {
            refreshZones()
            if (lastReport?.let { Clock.now().epochSecond - it.epochSecond > 600 } != false) reportCurrent()
        }
    }

    // MARK: Events (from LocationReceiver)

    /** A zone transition: entering with a fix inside is sent as is, otherwise the zone's centre, so HA sees it inside too. */
    suspend fun onGeofence(entering: Boolean, zoneIDs: List<String>) {
        if (!isEnabled) return
        val zone = zones.firstOrNull { it.id in zoneIDs } ?: return
        val fix = currentFix()
        if (entering) {
            if (fix != null && zone.contains(fix.latitude, fix.longitude)) report(fix)
            else report(Fix(zone.latitude, zone.longitude, accuracy = 10.0))
        } else {
            (fix ?: lastKnown())?.let { report(it) }
        }
    }

    /** A bigger move (passive update). */
    suspend fun onUpdate(fix: Fix) {
        if (!isEnabled) return
        report(fix)
    }

    // MARK: Fixes and reports

    @SuppressLint("MissingPermission")
    private suspend fun lastKnown(): Fix? = runCatching {
        LocationServices.getFusedLocationProviderClient(context).lastLocation.await()?.toFix()
    }.getOrNull()

    /** One fresh position, within the few seconds the background allows (null: none came). */
    @SuppressLint("MissingPermission")
    private suspend fun currentFix(): Fix? = withTimeoutOrNull(10_000) {
        runCatching {
            val token = CancellationTokenSource()
            LocationServices.getFusedLocationProviderClient(context).getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, token.token).await()?.toFix()
        }.getOrNull()
    }

    private suspend fun reportCurrent(): Boolean {
        val fix = currentFix() ?: lastKnown() ?: return false
        return report(fix)
    }

    /** `update_location` to the registration's webhook; HA works out the zone from it. */
    private suspend fun report(fix: Fix): Boolean {
        val registration = registrations.load() ?: return false
        return try {
            HAQuickClient.post("api/webhook/${registration.webhookID}", LocationPayload.body(fix, battery()))
            lastReport = Clock.now()
            bump()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: HAQuickClient.Failure.Http) {
            if (e.code == 410) com.istvanmakary.homatic.push.PushManager.of(context).registrationGone()
            false
        } catch (e: Exception) {
            AppLog.actions.error("update_location failed: ${Telemetry.describe(e)}")
            false
        }
    }

    private fun battery(): Int? {
        val v = (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return v.takeIf { it in 0..100 }
    }

    companion object {
        @Volatile private var instance: LocationTracker? = null
        fun of(context: Context): LocationTracker = instance ?: synchronized(this) { instance ?: LocationTracker(context).also { instance = it } }
    }
}

/** Distance in metres between two fixes. */
internal fun Fix.distanceTo(o: Fix): Double = LocationMath.distance(latitude, longitude, o.latitude, o.longitude)

internal fun android.location.Location.toFix(): Fix = Fix(
    latitude, longitude, accuracy = if (hasAccuracy()) accuracy.toDouble() else null,
    altitude = if (hasAltitude()) altitude else null,
    verticalAccuracy = if (Build.VERSION.SDK_INT >= 26 && hasVerticalAccuracy()) verticalAccuracyMeters.toDouble() else null,
    speed = if (hasSpeed()) speed.toDouble() else null, course = if (hasBearing()) bearing.toDouble() else null,
)

private fun kotlinx.coroutines.CoroutineScope.launchIO(block: suspend () -> Unit) {
    launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { block() } }
}

private suspend fun <T> Task<T>.await(): T? = suspendCancellableCoroutine { c ->
    addOnSuccessListener { c.resume(it) }
    addOnFailureListener { c.resume(null) }
    addOnCanceledListener { c.cancel() }
}
