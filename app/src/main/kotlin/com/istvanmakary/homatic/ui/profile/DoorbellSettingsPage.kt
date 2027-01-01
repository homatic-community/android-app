package com.istvanmakary.homatic.ui.profile

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.doorbell.DoorbellAutomation
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.location.MobileAppRegistration
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.doorbell.DoorbellConfig
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.doorbell.Doorbell
import com.istvanmakary.homatic.doorbell.DoorbellNotifications
import com.istvanmakary.homatic.push.PushManager
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.common.HomaticTopBar
import com.istvanmakary.homatic.ui.icons.MdiIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Fixed settings for the catalog (iOS `DoorbellSettingsView.Preset`): nothing is stored, nothing reaches HA. */
data class DoorbellSettingsPreset(
    val config: DoorbellConfig?,
    val enabled: Boolean = true,
    val admin: Boolean = true,
    /** Homatic devices in HA, this device first; `ringing`: the ones the automation calls. */
    val devices: List<RingDevice> = emptyList(),
    val ringing: Set<String> = emptySet(),
)

/** One Homatic device registered in HA (its `mobile_app` entry) and the `notify` service that reaches it (iOS `RingDevice`). */
data class RingDevice(val name: String, val service: String)

/** The entity picker a row opened: its title, the ids to choose from, the setter. */
private class Picking(val title: String, val ids: List<String>, val selected: String?, val allowsNone: Boolean, val onPick: (String?) -> Unit)

/**
 * Profile → Doorbell (iOS `DoorbellSettingsView`): any video intercom in Home Assistant rings here like a call – the
 * camera live, talking where the camera can, and the door's opener. Guessed from the entities, every part can be
 * changed. Stored on this device, per server. `preset`: the catalog's fixed state.
 */
@Composable
fun DoorbellSettingsPage(onBack: (() -> Unit)?, preset: DoorbellSettingsPreset? = null) {
    val context = LocalContext.current
    val store = LocalStore.current
    val doorbell = remember { Doorbell.of(context) }
    val push = remember { PushManager.of(context) }
    val scope = rememberCoroutineScope()
    val server = store.credentials.auth.id
    val user by store.user.collectAsState()
    val ids by store.entityIDs.collectAsState()
    val pushVersion by push.changes.collectAsState()
    val admin = preset?.admin ?: user.isAdmin
    val service = remember(pushVersion) { if (preset != null) null else push.state().takeIf { it.isOn }?.service }
    var enabled by remember { mutableStateOf(preset?.enabled ?: doorbell.enabled) }
    var config by remember { mutableStateOf(preset?.config) }
    var devices by remember { mutableStateOf(preset?.devices ?: emptyList()) }
    var ringing by remember { mutableStateOf(preset?.ringing ?: emptySet()) }
    var busyService by remember { mutableStateOf<String?>(null) }
    val ownService = if (preset != null) preset.devices.firstOrNull()?.service else service
    var error by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf<Picking?>(null) }
    var editing by remember { mutableStateOf<Triple<String, String, (String) -> Unit>?>(null) }

    fun save(c: DoorbellConfig?) {
        config = c
        if (preset == null) doorbell.save(c, server)
    }
    fun name(id: String) = store.entity(id).value.name
    fun detect() = DoorbellConfig.detect(store.entityIDs.value, { store.entity(it).value.attributes }, { store.registry[it]?.deviceID })

    if (preset == null) LaunchedEffect(ids.isNotEmpty()) {
        if (config != null || ids.isEmpty()) return@LaunchedEffect
        val saved = doorbell.load(server)
        config = saved ?: detect()?.also { save(it) }
        val c = config ?: return@LaunchedEffect
        if (!admin) return@LaunchedEffect
        // Admins choose for every Homatic device – family members' phones included (they can't write automations).
        runCatching { store.connection.command(jsonOf("type" to "config_entries/get", "domain" to "mobile_app")) }.getOrNull()?.array?.let { entries ->
            devices = entries.mapNotNull { it["title"].string }.filter { it.endsWith(" Homatic") }
                .map { RingDevice(it.removeSuffix(" Homatic"), MobileAppRegistration.service(it)) }
                .sortedWith(compareBy({ if (it.service == ownService) 0 else 1 }, { it.name }))
        }
        runCatching { DoorbellAutomation.load(c) }.getOrNull()?.let { ringing = DoorbellAutomation.services(it).toSet() }
    }

    picking?.let { p ->
        BackHandler { picking = null }
        EntityChoiceList(p.title, p.ids, p.selected, p.allowsNone, onBack = { picking = null }) { picking = null; p.onPick(it) }
        return
    }

    fun pick(title: String, domains: Set<String>, value: String?, set: (String?) -> Unit) {
        picking = Picking(title, ids.filter { DoorbellConfig.domain(it) in domains }, value, true, set)
    }
    fun signalPicker(c: DoorbellConfig?) {
        val signals = ids.filter { it.startsWith("event.") || it.startsWith("binary_sensor.") || (it.startsWith("sensor.") && it.contains("call")) }
        picking = Picking(tr("Ring signal"), signals, c?.signal, false) { id ->
            if (id != null) save((c ?: DoorbellConfig(name(id), id)).copy(signal = id))
        }
    }

    ProfilePage(tr("Doorbell"), onBack) {
        ProfileSection(footer = tr("When it rings, a call screen comes up with the camera, the door opener and – where the camera can – talking.")) {
            SwitchRow(tr("Doorbell on this device"), enabled) { on ->
                enabled = on
                if (preset == null) doorbell.enabled = on
            }
        }
        val c = config
        if (c != null) {
            ProfileSection(header = tr("Ring")) {
                ProfileRow(tr("Name"), value = c.name, onClick = { editing = Triple(tr("Name"), c.name) { v -> save(c.copy(name = v)) } })
                RowDivider()
                ProfileRow(tr("Ring signal"), value = name(c.signal), chevron = true, onClick = { signalPicker(c) })
                if (c.signalKind is DoorbellConfig.SignalKind.State) {
                    RowDivider()
                    val ring = c.ringValue ?: "ringing"
                    ProfileRow(tr("Ringing state"), value = ring, onClick = { editing = Triple(tr("Ringing state"), ring) { v -> save(c.copy(ringValue = v)) } })
                }
                RowDivider()
                EntityRow(tr("Camera"), c.camera, ::name) { pick(tr("Camera"), setOf("camera"), c.camera) { save(c.copy(camera = it)) } }
                RowDivider()
                EntityRow(tr("Opens the door"), c.unlock, ::name) {
                    pick(tr("Opens the door"), setOf("switch", "lock", "button", "input_button", "script"), c.unlock) { save(c.copy(unlock = it)) }
                }
            }
            ProfileSection(header = tr("Intercom"),
                footer = tr("Answer / hang-up: the intercom's own buttons, pressed when you answer and hang up. \"Hang up right after answering\" frees the door station for talking once the indoor station went quiet (Hikvision). Talking goes through Home Assistant where the camera supports two-way audio; for others (e.g. Hikvision) name a go2rtc stream – for every user through the WebRTC Camera integration, without it admins only.")) {
                EntityRow(tr("Answer button"), c.answer, ::name) { pick(tr("Answer button"), setOf("button", "input_button"), c.answer) { save(c.copy(answer = it)) } }
                RowDivider()
                EntityRow(tr("Hang-up button"), c.hangup, ::name) { pick(tr("Hang-up button"), setOf("button", "input_button"), c.hangup) { save(c.copy(hangup = it)) } }
                RowDivider()
                SwitchRow(tr("Hang up right after answering"), c.hangUpOnAnswer == true) { save(c.copy(hangUpOnAnswer = it)) }
                RowDivider()
                ProfileRow(tr("go2rtc stream"), value = c.go2rtcStream ?: tr("none"), onClick = {
                    editing = Triple(tr("go2rtc stream"), c.go2rtcStream.orEmpty()) { v -> save(c.copy(go2rtcStream = v.ifEmpty { null })) }
                })
            }
            ClosedSection(c, admin, devices, ringing, ownService, busyService, live = preset == null) { s, on ->
                if (preset != null) { ringing = if (on) ringing + s else ringing - s; return@ClosedSection }
                scope.launch {
                    busyService = s
                    error = null
                    try {
                        DoorbellAutomation.set(s, on, c)
                        ringing = if (on) ringing + s else ringing - s
                        Telemetry.signal("Doorbell.ringsClosed", mapOf("on" to on.toString(), "own" to (s == ownService).toString()))
                    } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        error = e.message ?: e::class.simpleName
                    } finally { busyService = null }
                }
            }
            ProfileSection(footer = tr("Detect again keeps the camera and the go2rtc stream. Test ring rings only here; the door isn't opened unless you tap Open door.")) {
                ProfileRow(tr("Detect again"), icon = "autorenew", titleColor = MaterialTheme.colorScheme.primary,
                    onClick = { detect()?.let { save(c.redetected(it)) } })
                RowDivider()
                ProfileRow(tr("Test ring"), icon = "bell-ring-outline", titleColor = MaterialTheme.colorScheme.primary,
                    onClick = { if (preset == null) doorbell.center.ring(c, "test-${java.util.UUID.randomUUID()}") })
            }
        } else {
            ProfileSection {
                Text(tr("No doorbell found. Pick its ring signal:"), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp))
                ProfileRow(tr("Ring signal"), value = tr("None"), chevron = true, onClick = { signalPicker(null) })
            }
        }
        error?.let { ErrorNote(it) }
    }

    editing?.let { (title, value, set) ->
        TextDialog(title, value, onDismiss = { editing = null }) { editing = null; set(it) }
    }
}

/**
 * "Ring when the app is closed": admins switch it for every Homatic device in HA (the automation is theirs to write);
 * others see it off, with who can turn it on.
 */
@Composable
private fun ClosedSection(c: DoorbellConfig, admin: Boolean, devices: List<RingDevice>, ringing: Set<String>, ownService: String?,
                          busyService: String?, live: Boolean, onChange: (String, Boolean) -> Unit) {
    val context = LocalContext.current
    if (admin) {
        ProfileSection(header = tr("Ring when the app is closed"),
            footer = tr("Like a phone call: rings and shows the caller even when the phone is locked. The app keeps an automation in Home Assistant (\"Homatic – …\") that calls every device turned on here.")) {
            if (devices.isEmpty()) {
                Text(tr("No Homatic devices with notifications in Home Assistant yet."), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            }
            devices.forEachIndexed { i, d ->
                if (i > 0) RowDivider()
                SwitchRow(d.name, d.service in ringing, enabled = busyService == null, busy = busyService == d.service,
                    supporting = if (d.service == ownService) tr("This device") else null) { onChange(d.service, it) }
            }
        }
    } else {
        ProfileSection(footer = tr("Needs an admin user in Home Assistant. An admin can turn it on for this device in their own app: Profile → Doorbell.")) {
            SwitchRow(tr("Ring when the app is closed"), false, enabled = false) {}
        }
    }
    val on = ownService != null && ownService in ringing
    // Android 14+: full-screen intents need their own grant (calling apps get it by default, others ask). Device state: not in the catalog.
    if (live && on && c.signal.isNotEmpty() && !DoorbellNotifications.canFullScreen(context)) {
        ProfileSection(footer = tr("Android asks for this separately: without it a ring shows as a notification banner instead of the full call screen on the locked phone.")) {
            ProfileRow(tr("Full-screen calls"), icon = "cellphone-screenshot", titleColor = MaterialTheme.colorScheme.primary, chevron = true,
                onClick = { context.openFullScreenIntentSettings() })
        }
    }
}

private fun Context.openFullScreenIntentSettings() {
    if (Build.VERSION.SDK_INT < 34) return
    runCatching {
        startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.fromParts("package", packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** A row with a switch at the end; the whole row toggles it. */
@Composable
private fun SwitchRow(title: String, checked: Boolean, enabled: Boolean = true, busy: Boolean = false, supporting: String? = null, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)) },
        supportingContent = supporting?.let { { Text(it) } },
        modifier = Modifier.clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) },
        trailingContent = {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Switch(checked, null, enabled = enabled)
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** An entity choice: its name on the right (or "None"), a chevron to the picker. */
@Composable
private fun EntityRow(title: String, id: String?, name: (String) -> String, onClick: () -> Unit) =
    ProfileRow(title, value = id?.let(name) ?: tr("None"), chevron = true, onClick = onClick)

/** A text value edited in a dialog (name, ringing state, go2rtc stream). */
@Composable
private fun TextDialog(title: String, value: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(value) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false))
        },
        confirmButton = { TextButton({ onSave(text.trim()) }) { Text(tr("Save")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("Cancel")) } },
    )
}

/**
 * Picks one entity (iOS `EntityChoiceList`): a Material search field over a list, searchable by name and id, the id
 * under each name (several "Answer call"s look alike). `allowsNone`: a "None" row first.
 */
@Composable
fun EntityChoiceList(title: String, ids: List<String>, selected: String?, allowsNone: Boolean = true, onBack: (() -> Unit)?, onPick: (String?) -> Unit) {
    val store = LocalStore.current
    var query by remember { mutableStateOf("") }
    val q = query.trim().lowercase()
    val shown = if (q.isEmpty()) ids else ids.filter { it.lowercase().contains(q) || store.entity(it).value.name.lowercase().contains(q) }
    Column(Modifier.fillMaxSize()) {
        HomaticTopBar(title, onBack)
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true,
            placeholder = { Text(tr("Search entities")) },
            leadingIcon = { MdiIcon("magnify", MaterialTheme.colorScheme.onSurfaceVariant, 22.dp) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false))
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (allowsNone && q.isEmpty()) item(key = "none") { ChoiceItem(tr("None"), null, selected == null) { onPick(null) } }
            items(shown, key = { it }) { id -> ChoiceItem(store.entity(id).value.name, id, selected == id) { onPick(id) } }
        }
    }
}

@Composable
private fun ChoiceItem(name: String, id: String?, selected: Boolean, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(name, maxLines = 1) },
        supportingContent = id?.let { { Text(it, maxLines = 1) } },
        leadingContent = { RadioButton(selected, null) },
        modifier = Modifier.clickable(role = Role.RadioButton, onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}
