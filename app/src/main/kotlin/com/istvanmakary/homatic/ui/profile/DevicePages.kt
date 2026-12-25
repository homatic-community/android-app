package com.istvanmakary.homatic.ui.profile

import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.tr
import java.time.Instant

/**
 * Notification permission as Android shows it: before the first request the app can't tell "not asked" from
 * "denied", so both are [NotGranted]; [Denied] is for the places that know the system won't ask again.
 */
enum class PermissionState { Granted, NotGranted, Denied }

/**
 * What the Notifications page shows (iOS `NotificationsSection.Preset`). `registered`: this phone is a device in HA
 * (phase 6: `PushRegistration`); `service`: its `notify.` service name. On = registered *and* permitted.
 */
data class NotificationsState(
    val registered: Boolean = false,
    val permission: PermissionState = PermissionState.NotGranted,
    val service: String? = null,
    val busy: Boolean = false,
    val error: String? = null,
) {
    val isOn: Boolean get() = registered && permission == PermissionState.Granted
}

enum class NotificationsAction { TurnOn, SendTest, TurnOff, OpenSystemSettings }

/** Location permission levels: fine while using the app, or also in the background ("Allow all the time"). */
enum class LocationPermission { Always, WhileUsing, Denied, NotAsked }

/** What the Location page shows (iOS `LocationSection.Preset`). `tracker`: the `device_tracker.` entity (phase 6). */
data class LocationState(
    val enabled: Boolean = false,
    val permission: LocationPermission = LocationPermission.NotAsked,
    val tracker: String? = null,
    val zones: Int = 0,
    val lastReport: Instant? = null,
    val busy: Boolean = false,
    val error: String? = null,
)

enum class LocationAction { TurnOn, SendNow, TurnOff, OpenSystemSettings }

/** Profile → Notifications: push from Home Assistant on this phone. UI only until phase 6 wires registration. */
@Composable
fun NotificationsPage(state: NotificationsState, onAction: (NotificationsAction) -> Unit, onBack: (() -> Unit)?) {
    ProfilePage(tr("Notifications"), onBack) {
        ProfileSection(
            header = tr("Notifications"),
            footer = if (!state.isOn) tr("Adds this phone to Home Assistant as a device, so automations can send notifications to Homatic.")
            else tr("To stop for good, also delete the Homatic device in Home Assistant (Settings → Devices)."),
        ) {
            when {
                state.isOn -> {
                    ProfileRow(tr("Service"), value = "notify.${state.service.orEmpty()}")
                    RowDivider()
                    ProfileRow(tr("Send test notification"), icon = "bell-badge-outline", titleColor = MaterialTheme.colorScheme.primary,
                        onClick = if (state.busy) null else ({ onAction(NotificationsAction.SendTest) }))
                    RowDivider()
                    ProfileRow(tr("Turn off"), titleColor = Destructive, onClick = { onAction(NotificationsAction.TurnOff) })
                }
                state.permission == PermissionState.Denied -> {
                    ProfileRow(tr("Open system settings"), titleColor = MaterialTheme.colorScheme.primary, onClick = { onAction(NotificationsAction.OpenSystemSettings) })
                    if (state.registered) {
                        RowDivider()
                        ProfileRow(tr("Turn off"), titleColor = Destructive, onClick = { onAction(NotificationsAction.TurnOff) })
                    }
                }
                else -> ProfileRow(tr("Turn on notifications"), icon = "bell-outline", titleColor = MaterialTheme.colorScheme.primary,
                    onClick = if (state.busy) null else ({ onAction(NotificationsAction.TurnOn) }),
                    trailing = { if (state.busy) Busy() })
            }
        }
        // Xiaomi phones turn "floating notifications" off for new apps: notifications then never pop up (also while the
        // app is open, where iOS shows a banner). The system setting is the native fix; the app can't switch it itself.
        if (state.isOn && floatingNotificationsOffByDefault) {
            ProfileSection(
                header = tr("Pop-up notifications"),
                footer = tr("On Xiaomi phones notifications only pop up if “Floating notifications” is turned on for Homatic in the system settings."),
            ) {
                ProfileRow(tr("Open notification settings"), icon = "bell-ring-outline", titleColor = MaterialTheme.colorScheme.primary,
                    onClick = { onAction(NotificationsAction.OpenSystemSettings) })
            }
        }
        state.error?.let { ErrorNote(it) }
    }
}

/** MIUI / HyperOS (Xiaomi, Redmi, POCO) ship new apps with floating (heads-up) notifications off. */
private val floatingNotificationsOffByDefault: Boolean =
    android.os.Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")

/** Profile → Location: this phone's location in Home Assistant (zones, `person`). UI only until phase 6. */
@Composable
fun LocationPage(state: LocationState, onAction: (LocationAction) -> Unit, onBack: (() -> Unit)?) {
    val denied = state.permission == LocationPermission.Denied
    ProfilePage(tr("Location"), onBack) {
        ProfileSection(
            header = tr("Location"),
            footer = when {
                !state.enabled -> tr("Sends this phone's location to Home Assistant, also in the background, so zones and people know when you arrive or leave. Only on zone changes and bigger moves – no continuous GPS.")
                state.permission != LocationPermission.Always -> tr("Set Location to “Allow all the time” in the system settings, otherwise arrivals and departures are only seen while the app is open.")
                else -> tr("In Home Assistant, add the tracker to your person (Settings → People), so zone automations see you.")
            },
        ) {
            when {
                state.enabled -> {
                    state.tracker?.let { ProfileRow(tr("Tracker"), detail = it); RowDivider() }
                    ProfileRow(tr("Permission"), value = when {
                        state.permission == LocationPermission.Always -> tr("Always")
                        denied -> tr("Off")
                        else -> tr("While using the app")
                    })
                    RowDivider()
                    if (state.permission != LocationPermission.Always) {
                        ProfileRow(tr("Open system settings"), titleColor = MaterialTheme.colorScheme.primary, onClick = { onAction(LocationAction.OpenSystemSettings) })
                        RowDivider()
                    }
                    ProfileRow(tr("Zones watched"), value = "${state.zones}")
                    RowDivider()
                    ProfileRow(tr("Last sent"), value = state.lastReport?.let { relative(it) } ?: tr("Not yet"))
                    RowDivider()
                    ProfileRow(tr("Send location now"), icon = "navigation-variant", titleColor = MaterialTheme.colorScheme.primary,
                        onClick = if (state.busy) null else ({ onAction(LocationAction.SendNow) }), trailing = { if (state.busy) Busy() })
                    RowDivider()
                    ProfileRow(tr("Turn off"), titleColor = Destructive, onClick = { onAction(LocationAction.TurnOff) })
                }
                denied -> ProfileRow(tr("Open system settings"), titleColor = MaterialTheme.colorScheme.primary, onClick = { onAction(LocationAction.OpenSystemSettings) })
                else -> ProfileRow(tr("Turn on location"), icon = "navigation-variant-outline", titleColor = MaterialTheme.colorScheme.primary,
                    onClick = if (state.busy) null else ({ onAction(LocationAction.TurnOn) }), trailing = { if (state.busy) Busy() })
            }
        }
        state.error?.let { ErrorNote(it) }
    }
}

@Composable
private fun Busy() = CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)

/** "2 minutes ago", in the app language (the iOS `.relative(presentation: .named)` stand-in). */
private fun relative(t: Instant): String =
    android.text.format.DateUtils.getRelativeTimeSpanString(t.toEpochMilli(), Clock.now().toEpochMilli(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString()
