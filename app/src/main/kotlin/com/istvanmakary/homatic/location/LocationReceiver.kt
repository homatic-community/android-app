package com.istvanmakary.homatic.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.LocationResult
import com.istvanmakary.homatic.HomaticApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Geofence transitions and passive location updates, delivered by Play Services through this app's own PendingIntents
 * (not exported: no other app can send it a fix). A background start has only seconds, so the work is held open with
 * `goAsync` and capped.
 */
class LocationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val tracker = LocationTracker.of(context)
        if (!tracker.isEnabled) return
        val pending = goAsync()
        val scope = (context.applicationContext as HomaticApp).scope
        scope.launch(Dispatchers.IO) {
            try {
                withTimeoutOrNull(25_000) {
                    when (intent.action) {
                        ACTION_GEOFENCE -> GeofencingEvent.fromIntent(intent)?.takeIf { !it.hasError() }?.let { e ->
                            val ids = e.triggeringGeofences.orEmpty().map { it.requestId }
                            when (e.geofenceTransition) {
                                Geofence.GEOFENCE_TRANSITION_ENTER -> tracker.onGeofence(true, ids)
                                Geofence.GEOFENCE_TRANSITION_EXIT -> tracker.onGeofence(false, ids)
                            }
                        }
                        ACTION_UPDATE -> if (LocationResult.hasResult(intent)) LocationResult.extractResult(intent)?.lastLocation?.let { tracker.onUpdate(it.toFix()) }
                        else -> {}
                    }
                }
            } finally { pending.finish() }
        }
    }

    companion object {
        const val ACTION_GEOFENCE = "com.istvanmakary.homatic.location.GEOFENCE"
        const val ACTION_UPDATE = "com.istvanmakary.homatic.location.UPDATE"
    }
}

/** After a reboot (or an app update) geofences and updates are gone: set them up again. */
class LocationBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            LocationTracker.of(context).startServices()
        }
    }
}
