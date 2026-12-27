package com.istvanmakary.homatic.platform

import android.app.Activity
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability

/**
 * Google Play in-app updates, flexible flow: when Play has a newer version, the app offers it once (Play's own
 * sheet), downloads it in the background while the app stays usable, then shows "Restart" ([ready]). Declining a
 * version keeps it quiet for [quietDays]. Only Play-installed builds get answers; sideloaded / debug ones fail the
 * check silently. No server of ours is involved: Play answers on the device.
 */
class InAppUpdates(
    private val manager: AppUpdateManager,
    private val prefs: Prefs,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Where a declined version is remembered (SharedPreferences in the app, a map in tests). */
    interface Prefs {
        var declinedVersion: Int
        var declinedAt: Long
    }

    /** The update is downloaded: show "Restart". */
    var ready by mutableStateOf(false); private set

    private var launcher: ActivityResultLauncher<IntentSenderRequest>? = null
    private var offered: Int? = null
    private val listener = InstallStateUpdatedListener { s -> if (s.installStatus() == InstallStatus.DOWNLOADED) ready = true }

    /** In `onCreate` (result launchers must be registered before the activity starts). */
    fun attach(activity: ComponentActivity) {
        launcher = activity.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
            if (r.resultCode != Activity.RESULT_OK) offered?.let { decline(it) }
        }
        manager.registerListener(listener)
    }

    fun detach() = manager.unregisterListener(listener)

    /** On start / resume: a finished download shows "Restart"; an available version is offered unless declined lately. */
    fun check() {
        manager.appUpdateInfo.addOnSuccessListener(::handle)
    }

    internal fun handle(info: AppUpdateInfo) {
        if (info.installStatus() == InstallStatus.DOWNLOADED) { ready = true; return }
        val version = info.availableVersionCode()
        if (!shouldOffer(info.updateAvailability(), info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE), version)) return
        val l = launcher ?: return
        offered = version
        runCatching { manager.startUpdateFlowForResult(info, l, AppUpdateOptions.newBuilder(AppUpdateType.FLEXIBLE).build()) }
    }

    /** Offer when Play has an update the flexible flow allows, and this version wasn't declined in the last [quietDays]. */
    internal fun shouldOffer(availability: Int, flexibleAllowed: Boolean, version: Int): Boolean {
        if (availability != UpdateAvailability.UPDATE_AVAILABLE || !flexibleAllowed || offered == version) return false
        return !(prefs.declinedVersion == version && now() - prefs.declinedAt < quietDays * DAY)
    }

    internal fun decline(version: Int) {
        prefs.declinedVersion = version
        prefs.declinedAt = now()
    }

    /** "Restart": Play installs the downloaded version and relaunches the app. */
    fun restart() = manager.completeUpdate()

    companion object {
        const val quietDays = 3L
        private const val DAY = 86_400_000L

        fun create(context: Context): InAppUpdates {
            val sp = context.getSharedPreferences("in_app_updates", Context.MODE_PRIVATE)
            val prefs = object : Prefs {
                override var declinedVersion: Int
                    get() = sp.getInt("declinedVersion", 0)
                    set(v) { sp.edit().putInt("declinedVersion", v).apply() }
                override var declinedAt: Long
                    get() = sp.getLong("declinedAt", 0)
                    set(v) { sp.edit().putLong("declinedAt", v).apply() }
            }
            return InAppUpdates(AppUpdateManagerFactory.create(context), prefs)
        }
    }
}
