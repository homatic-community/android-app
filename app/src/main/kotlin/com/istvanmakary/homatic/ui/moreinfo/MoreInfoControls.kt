@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.istvanmakary.homatic.ui.moreinfo

import com.istvanmakary.homatic.ui.common.confirm
import com.istvanmakary.homatic.ui.common.tick
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.cards.AlarmPanel
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.moreinfo.AlarmModes
import com.istvanmakary.homatic.core.moreinfo.Brightness
import com.istvanmakary.homatic.core.moreinfo.DateTimeValue
import com.istvanmakary.homatic.core.moreinfo.MoreInfo
import com.istvanmakary.homatic.core.moreinfo.NumberSpec
import com.istvanmakary.homatic.core.moreinfo.PercentSlider
import com.istvanmakary.homatic.core.moreinfo.TargetSpec
import com.istvanmakary.homatic.core.moreinfo.TextValue
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.charts.ChartPalette
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The per-domain controls of the more-info sheet (iOS `MoreInfoSheet.controls`). */
@Composable
internal fun MoreInfoControls(e: Entity) {
    val store = LocalStore.current
    val on = e.state == "on"
    when (e.domain) {
        "light" -> ListSection {
            item { ToggleRow(tr("On"), on) { store.toggle(e) } }
            if (on) {
                row { BrightnessSlider(e) }
                lightColorRows(e)
            }
        }
        "switch", "input_boolean", "automation", "siren", "remote" -> ListSection { item { ToggleRow(tr("On"), on) { store.toggle(e) } } }
        "fan" -> ListSection {
            item { ToggleRow(tr("On"), on) { store.toggle(e) } }
            if (e.attributes["percentage"] != null) row {
                PercentSliderRow(e.attributes["percentage"].double, e.attributes["percentage_step"].double ?: 1.0) { v ->
                    store.perform("fan", "set_percentage", e.id, mapOf("percentage" to json(v)))
                }
            }
            e.attributes["oscillating"].bool?.let { osc ->
                item { ToggleRow(tr("Oscillate"), osc) { v -> store.perform("fan", "oscillate", e.id, mapOf("oscillating" to json(v))) } }
            }
            attributePicker(tr("Preset"), e, "preset_modes", "preset_mode", "set_preset_mode")
        }
        "humidifier" -> {
            ListSection {
                item { ToggleRow(tr("On"), on) { store.toggle(e) } }
                attributePicker(tr("Mode"), e, "available_modes", "mode", "set_mode")
            }
            TargetStepper(e, "humidifier", "set_humidity", "humidity")
        }
        "climate" -> {
            TargetStepper(e, "climate", "set_temperature")
            ListSection {
                val modes = MoreInfo.options(e, "hvac_modes")
                if (modes.isNotEmpty()) item {
                    PickerRow(tr("Mode"), e.state, modes.map { it to Format.stateWord(it) }) { m ->
                        store.callService("climate", "set_hvac_mode", e.id, mapOf("hvac_mode" to json(m)))
                    }
                }
                attributePicker(tr("Preset"), e, "preset_modes", "preset_mode", "set_preset_mode")
                attributePicker(tr("Fan"), e, "fan_modes", "fan_mode", "set_fan_mode")
            }
        }
        "water_heater" -> {
            TargetStepper(e, "water_heater", "set_temperature")
            ListSection { attributePicker(tr("Mode"), e, "operation_list", "operation_mode", "set_operation_mode") }
        }
        "input_text", "text" -> TextValueControl(e)
        "input_datetime", "date", "time", "datetime" -> DateTimeControl(e)
        "alarm_control_panel" -> AlarmControls(e)
        "valve" -> ListSection {
            row { ServiceButtons(e) }
            positionSlider(e, "set_valve_position")
        }
        "vacuum", "lawn_mower", "timer", "counter" -> ListSection { row { ServiceButtons(e) } }
        "update" -> if (MoreInfo.canInstall(e)) ListSection {
            item {
                if (e.attributes["in_progress"].bool == true) ListItem(
                    headlineContent = { Text(tr("Installing…")) },
                    trailingContent = { com.istvanmakary.homatic.ui.cards.PendingSpinner() },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                ) else ButtonRow(tr("Install %@", e.attributes["latest_version"].string ?: "")) { store.perform("update", "install", e.id) }
            }
        }
        "input_select", "select" -> ListSection {
            for (o in MoreInfo.options(e)) item { OptionRow(o, o == e.state) { store.callService(e.domain, "select_option", e.id, mapOf("option" to json(o))) } }
        }
        "input_number", "number" -> NumberControl(e)
        "lock" -> ListSection {
            item { ButtonRow(if (e.state == "locked") tr("Unlock") else tr("Lock")) { store.toggle(e) } }
        }
        "cover" -> ListSection {
            row { CoverButtons(e) }
            positionSlider(e, "set_cover_position")
        }
        "button", "input_button", "script", "scene" -> ListSection { item { ButtonRow(tr("Run")) { store.toggle(e) } } }
        "media_player" -> ListSection {
            row { MediaButtons(e) }
            e.attributes["volume_level"].double?.let { v ->
                row {
                    HomaticSlider(v, 0.0..1.0, Modifier.fillMaxWidth(), onChange = { nv ->
                        store.callService("media_player", "volume_set", e.id, mapOf("volume_level" to json(nv)))
                    })
                }
            }
        }
        else -> {}
    }
}

/** A mode list attribute as a picker row (`preset_modes` / `preset_mode` -> `set_preset_mode`); no row when the list is empty. */
private fun SectionScope.attributePicker(title: String, e: Entity, options: String, current: String, service: String) {
    val list = MoreInfo.options(e, options)
    if (list.isEmpty()) return
    item {
        val store = LocalStore.current
        PickerRow(title, e.attributes[current].string ?: "", list.map { it to Format.stateWord(it) }) { v ->
            store.perform(e.domain, service, e.id, mapOf(current to json(v)))
        }
    }
}

private fun SectionScope.positionSlider(e: Entity, service: String) {
    if (!MoreInfo.positionSupported(e)) return
    row {
        val store = LocalStore.current
        PercentSliderRow(e.attributes["current_position"].double, 1.0) { v -> store.perform(e.domain, service, e.id, mapOf("position" to json(v))) }
    }
}

@Composable
private fun OptionRow(text: String, selected: Boolean, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(text) },
        trailingContent = if (selected) ({ MdiIcon("mdi:check", MaterialTheme.colorScheme.primary, 20.dp) }) else null,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick),
    )
}

/** 0...100 % slider that sends once, on release (fan speed, cover / valve position). */
@Composable
internal fun PercentSliderRow(value: Double?, step: Double, commit: (Double) -> Unit) {
    val palette = LocalPalette.current
    var local by remember { mutableStateOf(value ?: 0.0) }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(value) { if (!editing) local = value ?: 0.0 }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        HomaticSlider(local, 0.0..100.0, Modifier.weight(1f), step = PercentSlider.step(step), onChange = { editing = true; local = it }, onEnd = { editing = false; local = it; commit(it) })
        Text(PercentSlider.text(local), style = ListText.bodyValue, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.width(52.dp))
    }
}

/** Light brightness 1...100 %, sent while dragging. */
@Composable
private fun BrightnessSlider(e: Entity) {
    val store = LocalStore.current
    val palette = LocalPalette.current
    val attr = e.attributes["brightness"]
    var value by remember { mutableStateOf(Brightness.percent(e)) }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(attr) { if (!editing) value = Brightness.percent(e) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        MdiIcon("mdi:brightness-5", MaterialTheme.colorScheme.onSurfaceVariant, 20.dp)
        HomaticSlider(
            value, 1.0..100.0, Modifier.weight(1f).padding(horizontal = 8.dp), step = 1.0,
            onChange = { editing = true; value = it; store.callService("light", "turn_on", e.id, mapOf("brightness_pct" to json(it))) },
            onEnd = { editing = false },
        )
        MdiIcon("mdi:brightness-7", MaterialTheme.colorScheme.onSurfaceVariant, 20.dp)
    }
}

/** A row of service buttons, evenly spread: icon above the title (iOS `ServiceButtons`). */
@Composable
private fun ServiceButtons(e: Entity) {
    val store = LocalStore.current
    val tint = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().alpha(if (e.isUnavailable) 0.4f else 1f).padding(vertical = 8.dp)) {
        for (item in MoreInfo.serviceItems(e).orEmpty()) {
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(enabled = !e.isUnavailable, role = Role.Button) {
                    store.perform(e.domain, item.service, e.id)
                }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                MdiIcon(item.icon, tint, 24.dp)
                Text(item.title, style = MaterialTheme.typography.labelMedium, color = tint)
            }
        }
    }
}

/** Open / Stop / Close as tonal buttons with the space between them. */
@Composable
private fun CoverButtons(e: Entity) {
    val store = LocalStore.current
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        for (item in MoreInfo.serviceItems(e).orEmpty()) {
            FilledTonalButton(
                { store.perform("cover", item.service, e.id) }, contentPadding = PaddingValues(start = 12.dp, end = 16.dp),
            ) {
                MdiIcon(item.icon, MaterialTheme.colorScheme.onSecondaryContainer, 20.dp)
                Spacer(Modifier.width(8.dp))
                Text(item.title)
            }
        }
    }
}

@Composable
private fun MediaButtons(e: Entity) {
    val store = LocalStore.current
    val tint = MaterialTheme.colorScheme.onSurface
    @Composable fun button(icon: String, service: String, label: String) {
        IconButton({ store.callService("media_player", service, e.id) }) {
            MdiIcon(icon, tint, 26.dp, Modifier.semantics { contentDescription = label })
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        button("mdi:skip-previous", "media_previous_track", tr("Previous"))
        button(if (e.state == "playing") "mdi:pause" else "mdi:play", "media_play_pause", if (e.state == "playing") tr("Pause") else tr("Play"))
        button("mdi:skip-next", "media_next_track", tr("Next"))
        Spacer(Modifier.weight(1f))
        button("mdi:power", "toggle", tr("Toggle"))
    }
}

/** The round plus / minus of the target stepper. */
@Composable
private fun StepButton(icon: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    FilledIconButton(onClick, enabled = enabled, colors = IconButtonDefaults.filledIconButtonColors(containerColor = color, contentColor = MaterialTheme.colorScheme.surface)) {
        MdiIcon(icon, MaterialTheme.colorScheme.surface, 24.dp)
    }
}

/** Target temperature (or a humidifier's humidity) with debounce, so taps feel instant and the server gets one call. */
@Composable
private fun TargetStepper(e: Entity, domain: String, service: String, field: String = "temperature") {
    val store = LocalStore.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var target by remember { mutableStateOf<Double?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val spec = TargetSpec.of(e, field, target) ?: return
    val dark = LocalPalette.current.dark
    val color = if (spec.humidity) Color(0xFF03A9F4) else ChartPalette.color(1, dark)
    fun change(v: Double) {
        target = v
        haptics.tick()
        job?.cancel()
        job = scope.launch {
            delay(700)
            store.callService(domain, service, e.id, mapOf(field to json(v)))
            delay(3000)
            target = null
        }
    }
    ListSection(header = tr("Target")) {
        row {
            Row(Modifier.fillMaxWidth().padding(vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                StepButton("mdi:minus", color, !e.isUnavailable) { change(spec.decreased()) }
                Spacer(Modifier.weight(1f))
                Text(spec.text(), style = androidx.compose.ui.text.TextStyle(fontSize = 40.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = color)
                Spacer(Modifier.weight(1f))
                StepButton("mdi:plus", color, !e.isUnavailable) { change(spec.increased()) }
            }
        }
    }
}

/** input_number / number: the value with a +/- stepper. */
@Composable
private fun NumberControl(e: Entity) {
    val store = LocalStore.current
    val palette = LocalPalette.current
    val spec = NumberSpec.of(e)
    fun set(v: Double) = store.callService(e.domain, "set_value", e.id, mapOf("value" to json(spec.clamp(v))))
    ListSection {
        row {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(Format.stateText(e), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                for ((icon, dir) in listOf("mdi:minus" to -1.0, "mdi:plus" to 1.0)) {
                    FilledTonalIconButton({ set(spec.value + dir * spec.step) }) { MdiIcon(icon, MaterialTheme.colorScheme.onSecondaryContainer, 20.dp) }
                }
            }
        }
    }
}

/** A plain text entry row: placeholder while empty, sends on "done". */
@Composable
private fun FieldRow(
    value: String, onValue: (String) -> Unit, placeholder: String, password: Boolean, enabled: Boolean = true,
    keyboard: KeyboardType = KeyboardType.Text, onFocus: (Boolean) -> Unit = {}, onDone: () -> Unit = {},
) {
    OutlinedTextField(
        value, onValue, Modifier.fillMaxWidth().padding(vertical = 8.dp).onFocusChanged { onFocus(it.isFocused) }, enabled = enabled, singleLine = true,
        placeholder = { Text(placeholder) },
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
    )
}

/** input_text / text: edit, send on done. Password mode starts empty and never shows the value. */
@Composable
private fun TextValueControl(e: Entity) {
    val store = LocalStore.current
    val password = TextValue.isPassword(e)
    var text by remember(e.id) { mutableStateOf(TextValue.initial(e)) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(e.state) { if (!focused) text = TextValue.initial(e) }
    ListSection {
        row {
            FieldRow(text, { text = TextValue.clamp(it, e) }, tr("Value"), password, !e.isUnavailable, onFocus = { focused = it }) {
                if (!(password && text.isEmpty())) store.perform(e.domain, "set_value", e.id, mapOf("value" to json(text)))
            }
        }
    }
}

/** input_datetime / date / time / datetime: date and / or time pills that open pickers. */
@Composable
private fun DateTimeControl(e: Entity) {
    val store = LocalStore.current
    val palette = LocalPalette.current
    val (hasDate, hasTime) = DateTimeValue.parts(e).let { it.date to it.time }
    var picked by remember(e.id) { mutableStateOf<LocalDateTime?>(null) }
    var dialog by remember { mutableStateOf<String?>(null) }
    val shown = picked ?: DateTimeValue.parse(e, com.istvanmakary.homatic.core.Clock.now().atZone(java.time.ZoneId.systemDefault()).toLocalDate()) ?: LocalDateTime.now()
    LaunchedEffect(picked) { if (picked != null) { delay(3000); picked = null } }
    fun send(d: LocalDateTime) {
        picked = d
        val (domain, service, data) = DateTimeValue.call(e, d)
        store.perform(domain, service, e.id, data)
    }
    ListSection {
        row {
            Row(Modifier.fillMaxWidth().alpha(if (e.isUnavailable) 0.4f else 1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Value"), style = ListText.body, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                @Composable fun pill(text: String, kind: String) = AssistChip(
                    onClick = { dialog = kind }, label = { Text(text) }, enabled = !e.isUnavailable,
                )
                if (hasDate) pill(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(shown), "date")
                if (hasTime) pill(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(shown), "time")
            }
        }
    }
    when (dialog) {
        "date" -> {
            val state = rememberDatePickerState(initialSelectedDateMillis = shown.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
            DatePickerDialog(
                onDismissRequest = { dialog = null },
                confirmButton = {
                    TextButton({
                        state.selectedDateMillis?.let { ms -> send(Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().atTime(shown.toLocalTime())) }
                        dialog = null
                    }) { Text("OK") }
                },
                dismissButton = { TextButton({ dialog = null }) { Text(tr("Cancel")) } },
            ) { DatePicker(state) }
        }
        "time" -> {
            val state = rememberTimePickerState(shown.hour, shown.minute, is24Hour = true)
            AlertDialog(
                onDismissRequest = { dialog = null },
                text = { TimePicker(state) },
                confirmButton = {
                    TextButton({ send(shown.toLocalDate().atTime(LocalTime.of(state.hour, state.minute))); dialog = null }) { Text("OK") }
                },
                dismissButton = { TextButton({ dialog = null }) { Text(tr("Cancel")) } },
            )
        }
    }
}

/** alarm_control_panel: the modes it supports, disarm when armed; a code field if it wants one. */
@Composable
private fun AlarmControls(e: Entity) {
    val store = LocalStore.current
    var code by remember { mutableStateOf("") }
    val format = AlarmModes.codeFormat(e)
    val haptics = LocalHapticFeedback.current
    fun send(service: String) {
        store.perform("alarm_control_panel", service, e.id, if (code.isEmpty()) emptyMap() else mapOf("code" to json(code)))
        code = ""
        haptics.confirm()
    }
    ListSection {
        if (format != null) row { FieldRow(code, { code = it }, tr("Code"), password = true, keyboard = if (format == "number") KeyboardType.NumberPassword else KeyboardType.Password) }
        if (AlarmModes.armed(e.state)) item { ButtonRow(tr("Disarm"), !e.isUnavailable) { send("alarm_disarm") } }
        else for (m in AlarmModes.available(e)) item { ButtonRow(AlarmPanel.label(m), !e.isUnavailable) { send("alarm_$m") } }
    }
}
