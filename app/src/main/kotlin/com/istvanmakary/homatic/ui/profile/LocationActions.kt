package com.istvanmakary.homatic.ui.profile

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.location.LocationTracker
import com.istvanmakary.homatic.ui.LocalStore
import kotlinx.coroutines.launch

/**
 * The Location page's actions with the permission flow (iOS asks while-in-use, then "Always"): fine location first; then,
 * with an explanation, "Allow all the time" – on Android 11+ the system sends the user to the settings for it. Turning
 * it on also works with while-using only (arrivals are then seen when the app is open), like on iOS.
 */
@Composable
fun rememberLocationActions(): (LocationAction) -> Unit {
    val context = LocalContext.current
    val store = LocalStore.current
    val tracker = remember { LocationTracker.of(context) }
    val scope = rememberCoroutineScope()
    var explain by remember { mutableStateOf(false) }
    val enable = { scope.launch { tracker.enable(store.user.value.name) }; Unit }
    val background = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { enable() }
    val fine = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val p = locationPermission(context)
        if (p == LocationPermission.NotAsked) { tracker.markAsked(); enable() }
        else if (Build.VERSION.SDK_INT >= 29 && p != LocationPermission.Always) explain = true
        else enable()
    }
    if (explain) {
        AlertDialog(
            onDismissRequest = { explain = false; enable() },
            title = { Text(tr("Allow location access")) },
            text = { Text(tr("Set Location to “Allow all the time” in the system settings, otherwise arrivals and departures are only seen while the app is open.")) },
            confirmButton = { TextButton({ explain = false; background.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }) { Text(tr("Continue")) } },
            dismissButton = { TextButton({ explain = false; enable() }) { Text(tr("Not now")) } },
        )
    }
    return { action ->
        when (action) {
            LocationAction.TurnOn -> when {
                locationPermission(context) == LocationPermission.NotAsked ->
                    fine.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                Build.VERSION.SDK_INT >= 29 && locationPermission(context) != LocationPermission.Always -> explain = true
                else -> enable()
            }
            LocationAction.SendNow -> { scope.launch { tracker.sendNow() } }
            LocationAction.TurnOff -> tracker.disable()
            LocationAction.OpenSystemSettings -> ProfileHooks.onLocation(context, action)
        }
    }
}
