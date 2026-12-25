package com.istvanmakary.homatic.ui.plugins

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntOffset
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.plugins.render.PluginText
import com.istvanmakary.homatic.plugins.render.PluginTree
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * Interactive primitives. Inputs are native-owned like the Toggle: the control follows the finger at once, the plugin
 * hears the callback and sends the real value back; without a confirming value in 5 s it falls back.
 */

private fun num(v: Double): JSON = JsonPrimitive(v)

/** A hold this long is a long press, not a tap (the same as `onLongPress`). */
private const val LONG_PRESS_MS = 450L

// MARK: - Pressable / Swipe

/**
 * `Pressable`: tap, long press, double tap, tap location, finger down / up (`onPressStart` / `onPressEnd`) and drag
 * location (`onDragLocation`, ~30 per second, 0-1 from the top-left corner, past the edges while the finger is outside).
 */
@Composable
internal fun PluginPressable(p: Map<String, JSON>, dispatch: PluginDispatch?, content: @Composable () -> Unit) {
    val off = p.isDisabled || dispatch == null
    val press = p.cb("onPress"); val long = p.cb("onLongPress"); val double = p.cb("onDoubleTap"); val loc = p.cb("onTapLocation")
    val start = p.cb("onPressStart"); val end = p.cb("onPressEnd"); val drag = p.cb("onDragLocation")
    val haptics = LocalHapticFeedback.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    var pressBegan by remember { mutableStateOf(0L) }
    var lastDrag by remember { mutableStateOf(0L) }
    fun send(cb: Int, payload: JSON = JsonObjectEmpty) { dispatch?.invoke(cb, payload) }
    Box(
        Modifier.onSizeChanged { size = it }
            .pointerInput(off, press, long, double, loc, start, end) {
                if (off) return@pointerInput
                detectTapGestures(
                    onPress = {
                        if (start != null || end != null) {
                            pressBegan = System.currentTimeMillis()
                            start?.let { send(it) }
                            tryAwaitRelease()
                            end?.let { send(it) }
                        }
                    },
                    onDoubleTap = if (double != null) ({ _ -> send(double) }) else null,
                    onLongPress = if (long != null) ({ _ -> haptics.performHapticFeedback(HapticFeedbackType.LongPress); send(long) }) else null,
                    onTap = { pos ->
                        // Hold-to-repeat: a press that already ran as a hold (start … end) isn't also a tap.
                        if ((start != null || end != null) && System.currentTimeMillis() - pressBegan >= LONG_PRESS_MS) return@detectTapGestures
                        press?.let { send(it) }
                        if (loc != null && size.width > 0 && size.height > 0) {
                            send(loc, jsonOf("x" to unit(pos.x / size.width), "y" to unit(pos.y / size.height)))
                        }
                    },
                )
            }
            .pointerInput(off, drag) {
                if (off || drag == null) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var last = down.position
                    var moved = false
                    val ok = drag(down.id) { c ->
                        last = c.position
                        if (size.width > 0 && size.height > 0 && c.position != down.position) {
                            moved = true
                            // ~30 per second while dragging; the release always goes out.
                            val now = System.currentTimeMillis()
                            if (now - lastDrag >= 33) {
                                lastDrag = now
                                send(drag, point(c.position, size, "changed"))
                            }
                            c.consume()
                        }
                    }
                    if (moved && size.width > 0 && size.height > 0) {
                        lastDrag = 0
                        send(drag, point(last, size, "ended"))
                    }
                }
            }
            .semantics { contentDescription = p.a11y ?: "" }
            .alpha(if (p.isDisabled) 0.5f else 1f),
    ) { content() }
}

/** 0…1, rounded to 4 decimals. */
internal fun unit(v: Float): Double = (min(1.0, max(0.0, v.toDouble())) * 10_000).roundToInt() / 10_000.0

/** `onDragLocation`: 0–1 from the top-left corner, past the edges while the finger is outside (clamped to −1…2). */
internal fun point(p: Offset, size: IntSize, phase: String): JSON {
    fun f(v: Float): Double = (min(2.0, max(-1.0, v.toDouble())) * 10_000).roundToInt() / 10_000.0
    return jsonOf("x" to f(p.x / size.width), "y" to f(p.y / size.height), "phase" to phase)
}

/** `Swipe`: a drag of 24 dp or more ends as `onSwipe` with its direction; a tap is `onPress`. */
@Composable
internal fun PluginSwipe(p: Map<String, JSON>, dispatch: PluginDispatch?, content: @Composable () -> Unit) {
    val off = p.isDisabled || dispatch == null
    val haptics = LocalHapticFeedback.current
    val swipe = p.cb("onSwipe"); val press = p.cb("onPress")
    Box(
        Modifier.pointerInput(off, swipe) {
            if (off || swipe == null) return@pointerInput
            var total = Offset.Zero
            detectDragGestures(
                onDragStart = { total = Offset.Zero },
                onDragEnd = {
                    if (total.getDistance() >= 24.dp.toPx()) {
                        val dir = if (abs(total.x) > abs(total.y)) (if (total.x > 0) "right" else "left") else (if (total.y > 0) "down" else "up")
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        dispatch?.invoke(swipe, jsonOf("direction" to dir))
                    }
                },
            ) { change, amount -> change.consume(); total += amount }
        }
            .pointerInput(off, press) {
                if (off || press == null) return@pointerInput
                detectTapGestures { dispatch?.invoke(press, JsonObjectEmpty) }
            }
            .semantics { contentDescription = p.a11y ?: "" }
            .alpha(if (p.isDisabled) 0.5f else 1f),
    ) { content() }
}

// MARK: - Slider

/** `Slider`: a knob on a capsule track, or without `thumb` a fill bar; plain or coloured (hue, temperature, …) tracks. */
@Composable
internal fun PluginSlider(p: Map<String, JSON>, dispatch: PluginDispatch?) {
    val palette = LocalPalette.current
    val lo = p["min"].double ?: 0.0
    val hi = max(p["max"].double ?: 1.0, lo + 1e-9)
    val vertical = p["orientation"].string == "vertical"
    val hasThumb = p["thumb"].bool != false
    val thickness = (p["thickness"].double ?: if (hasThumb) 6.0 else 8.0).toFloat()
    val coloredTrack = (p["trackStyle"].string ?: "plain") != "plain"
    val value = p["value"].double ?: lo
    var local by remember { mutableStateOf<Double?>(null) }
    var dragging by remember { mutableStateOf(false) }
    var lastSent by remember { mutableStateOf(0L) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val haptics = LocalHapticFeedback.current
    val off = p.isDisabled || dispatch == null
    val props = rememberUpdatedState(p)
    LaunchedEffect(value) { if (!dragging) local = null }
    LaunchedEffect(local, dragging) {
        if (local != null && !dragging) { delay(5_000); if (!dragging) local = null }
    }
    val v = min(hi, max(lo, local ?: value))
    val f = ((v - lo) / (hi - lo)).toFloat()
    val thumb = if (hasThumb) max(thickness + 10, 22f) else thickness

    fun snap(x: Double): Double {
        val step = p["step"].double
        if (step == null || step <= 0) return (x * 1e6).roundToInt() / 1e6
        val s = lo + ((x - lo) / step).roundToInt() * step
        return (min(hi, max(lo, s)) * 1e6).roundToInt() / 1e6
    }
    fun valueAt(pos: Offset): Double {
        val frac = if (vertical) 1 - pos.y / max(size.height, 1) else pos.x / max(size.width, 1)
        return snap(lo + frac.coerceIn(0f, 1f) * (hi - lo))
    }
    fun move(nv: Double, final: Boolean) {
        if (nv != local) {
            local = nv
            // Throttled while dragging (~8/s).
            if (System.currentTimeMillis() - lastSent > 120) {
                lastSent = System.currentTimeMillis()
                props.value.cb("onChange")?.let { dispatch?.invoke(it, jsonOf("value" to nv)) }
            }
        }
        if (final) {
            props.value.cb("onChange")?.let { dispatch?.invoke(it, jsonOf("value" to nv)) }
            props.value.cb("onEnd")?.let { dispatch?.invoke(it, jsonOf("value" to nv)) }
        }
    }

    val gestures = Modifier.pointerInput(off, vertical, lo, hi, p["step"].double) {
        if (off) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val slop = viewConfiguration.touchSlop
            var acc = Offset.Zero
            var active = false
            var cancelled = false
            // A drag across the track takes the touch at once; one along the page's scroll direction is left to the page.
            val ok = drag(down.id) { c ->
                acc += c.position - c.previousPosition
                if (!active) {
                    val along = if (vertical) abs(acc.y) else abs(acc.x)
                    val across = if (vertical) abs(acc.x) else abs(acc.y)
                    if (along > slop && along >= across) {
                        active = true; dragging = true
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        move(valueAt(down.position), false)
                    } else if (across > slop * 1.5f && across > along) { cancelled = true }
                }
                if (active) { c.consume(); move(valueAt(c.position), false) }
            }
            if (cancelled) return@awaitEachGesture
            if (!active && ok) {
                // A tap sets the value where it landed.
                dragging = true
                move(valueAt(down.position), true)
                dragging = false
                return@awaitEachGesture
            }
            if (active) {
                dragging = false
                local?.let { move(it, true) }
            }
        }
    }

    val shape: Shape = if (hasThumb) CircleShape else RoundedCornerShape(min(12f, thickness / 2).dp)
    val box = Modifier
        .then(if (vertical) Modifier.width(thumb.dp).fillMaxHeight().heightIn(min = 120.dp) else Modifier.fillMaxWidth().height(thumb.dp))
        .onSizeChanged { size = it }
        .then(gestures)
        .alpha(if (p.isDisabled) 0.5f else 1f)
        .semantics { contentDescription = p.a11y ?: "" }
    Box(box, contentAlignment = if (vertical) Alignment.BottomCenter else Alignment.CenterStart) {
        val trackLen = with(androidx.compose.ui.platform.LocalDensity.current) { (if (vertical) size.height else size.width).toDp() }
        if (hasThumb) {
            SliderTrack(p, vertical, thickness, CircleShape, palette.primary.copy(alpha = 0.12f))
            if (!coloredTrack) {
                val fill = PluginColors.color(p["color"], palette) ?: Theme.accent
                Box(
                    (if (vertical) Modifier.width(thickness.dp).height(maxOf(thickness.dp, trackLen * f)) else Modifier.height(thickness.dp).width(maxOf(thickness.dp, trackLen * f)))
                        .background(fill, CircleShape),
                )
            }
            val travel = trackLen - thumb.dp
            Box(
                Modifier.offset(x = if (vertical) 0.dp else travel * f, y = if (vertical) -(travel * f) else 0.dp)
                    .shadow(2.dp, CircleShape).size(thumb.dp).background(Color.White, CircleShape),
            )
        } else {
            // The knob-less bar: the plain track with the value part filled, or a coloured track with the rest dimmed.
            Box(Modifier.then(if (vertical) Modifier.width(thickness.dp).fillMaxHeight() else Modifier.fillMaxWidth().height(thickness.dp)).clip(shape)) {
                SliderTrack(p, vertical, thickness, shape, palette.primary.copy(alpha = 0.12f))
                val part = if (coloredTrack) 1 - f else f
                val fillColor = if (coloredTrack) Color.Black.copy(alpha = 0.45f) else PluginColors.color(p["color"], palette) ?: Theme.accent
                val a = when {
                    vertical && coloredTrack -> Alignment.TopCenter
                    vertical -> Alignment.BottomCenter
                    coloredTrack -> Alignment.CenterEnd
                    else -> Alignment.CenterStart
                }
                Box(Modifier.align(a).then(if (vertical) Modifier.fillMaxWidth().height(trackLen * part) else Modifier.fillMaxHeight().width(trackLen * part)).background(fillColor))
            }
        }
    }
}

@Composable
private fun SliderTrack(p: Map<String, JSON>, vertical: Boolean, thickness: Float, shape: Shape, plain: Color) {
    val palette = LocalPalette.current
    fun grad(colors: List<Color>): Brush = if (vertical) Brush.verticalGradient(colors.reversed()) else Brush.horizontalGradient(colors)
    val brush: Brush? = when (p["trackStyle"].string) {
        "colorTemperature" -> grad(listOf(Color(1f, 0.62f, 0.3f), Color.White, Color(0.75f, 0.85f, 1f)))
        "hue" -> grad((0..6).map { Color.hsv(it * 60f % 360f + if (it == 6) 0f else 0f, 1f, 1f) })
        "brightness" -> grad(listOf(Color.Black.copy(alpha = 0.8f), PluginColors.color(p["color"], palette) ?: Color(0xFFFFD60A)))
        "gradient" -> {
            val colors = p["gradient"].array.orEmpty().mapNotNull { PluginColors.color(it, palette) }
            grad(if (colors.size >= 2) colors else listOf(Color.Gray, Theme.accent))
        }
        else -> null
    }
    val m = if (vertical) Modifier.width(thickness.dp).fillMaxHeight() else Modifier.fillMaxWidth().height(thickness.dp)
    Box(m.clip(shape).then(if (brush != null) Modifier.background(brush) else Modifier.background(plain)))
}

// MARK: - Picker

private class Option(val value: String, val label: String, val icon: String?)

/** `Picker`: segmented, menu (a dropdown) or wheel (a list). */
@Composable
internal fun PluginPicker(p: Map<String, JSON>, dispatch: PluginDispatch?) {
    val palette = LocalPalette.current
    val value = p["value"].string ?: ""
    var local by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(value) { local = null }
    LaunchedEffect(local) { if (local != null) { delay(5_000); local = null } }
    val opts = remember(p["options"]) {
        p["options"].array.orEmpty().mapNotNull { o ->
            val v = o["value"].string ?: return@mapNotNull null
            val l = o["label"].string ?: return@mapNotNull null
            Option(v, PluginText.sanitize(l, 64, keepNewlines = false), o["icon"].string)
        }
    }
    val off = p.isDisabled || dispatch == null
    val haptics = LocalHapticFeedback.current
    val current = local ?: value
    val select = { v: String ->
        local = v
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        p.cb("onChange")?.let { dispatch?.invoke(it, jsonOf("value" to v)) }
    }
    when (p["style"].string) {
        "segmented" -> Row(
            Modifier.fillMaxWidth().alpha(if (off) 0.5f else 1f).clip(RoundedCornerShape(9.dp)).background(palette.primary.copy(alpha = 0.1f)).padding(2.dp)
                .semantics { contentDescription = p.a11y ?: "" },
        ) {
            opts.forEach { o ->
                val sel = o.value == current
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(7.dp)).then(if (sel) Modifier.background(if (palette.dark) Color(0xFF636366) else Color.White) else Modifier)
                        .clickable(enabled = !off, interactionSource = remember { MutableInteractionSource() }, indication = null) { select(o.value) }
                        .padding(vertical = 6.dp, horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(o.label, style = TextStyle(fontSize = 13.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal), color = palette.primary, maxLines = 1) }
            }
        }
        "wheel" -> Column(Modifier.heightIn(max = 150.dp).verticalScroll(rememberScrollState()).alpha(if (off) 0.5f else 1f)) {
            opts.forEach { o ->
                val sel = o.value == current
                Row(Modifier.fillMaxWidth().clickable(enabled = !off) { select(o.value) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    o.icon?.let { MdiIcon(it, palette.primary, 18.dp); Box(Modifier.width(8.dp)) }
                    Text(o.label, style = TextStyle(fontSize = 17.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal), color = if (sel) Theme.accent else palette.primary)
                }
            }
        }
        else -> {
            var open by remember { mutableStateOf(false) }
            val shown = opts.firstOrNull { it.value == current }
            // Its own width, like a web <select>.
            Box(Modifier.alpha(if (off) 0.5f else 1f).semantics { contentDescription = p.a11y ?: "" }) {
                Row(
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !off) { open = true }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    shown?.icon?.let { MdiIcon(it, palette.primary, 17.dp); Box(Modifier.width(4.dp)) }
                    Text(shown?.label ?: "", style = TextStyle(fontSize = 17.sp), color = palette.primary, maxLines = 1)
                    Box(Modifier.width(4.dp))
                    MdiIcon("mdi:unfold-more-horizontal", Theme.accent, 16.dp)
                }
                DropdownMenu(open, { open = false }) {
                    opts.forEach { o ->
                        DropdownMenuItem(
                            text = { Text(o.label) },
                            leadingIcon = o.icon?.let { i -> { MdiIcon(i, palette.primary, 20.dp) } },
                            trailingIcon = if (o.value == current) ({ MdiIcon("mdi:check", Theme.accent, 20.dp) }) else null,
                            onClick = { open = false; select(o.value) },
                        )
                    }
                }
            }
        }
    }
}

// MARK: - DatePicker

private val dateFormats = listOf("yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd", "HH:mm:ss", "HH:mm")

/** Local wall-clock strings: `HH:MM[:SS]`, `YYYY-MM-DD`, `YYYY-MM-DDTHH:MM[:SS]`. */
internal fun parsePluginDate(s: String): LocalDateTime? {
    for (fmt in dateFormats) {
        val f = DateTimeFormatter.ofPattern(fmt)
        runCatching {
            return if (fmt.startsWith("HH")) LocalTime.parse(s, f).atDate(Clock.now().atZone(ZoneId.systemDefault()).toLocalDate())
            else if (fmt == "yyyy-MM-dd") LocalDate.parse(s, f).atStartOfDay() else LocalDateTime.parse(s, f)
        }
    }
    return null
}

internal fun formatPluginDate(d: LocalDateTime, mode: String): String = DateTimeFormatter.ofPattern(
    when (mode) { "time" -> "HH:mm"; "date" -> "yyyy-MM-dd"; else -> "yyyy-MM-dd'T'HH:mm" },
).format(d)

/** `DatePicker`: a chip with the value; tapping it opens the system date / time dialogs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginDatePicker(p: Map<String, JSON>, dispatch: PluginDispatch?) {
    val palette = LocalPalette.current
    val mode = p["mode"].string ?: "datetime"
    val value = p["value"].string ?: ""
    val current = remember(value) { parsePluginDate(value) } ?: Clock.now().atZone(ZoneId.systemDefault()).toLocalDateTime()
    var local by remember { mutableStateOf<LocalDateTime?>(null) }
    LaunchedEffect(value) { local = null }
    LaunchedEffect(local) { if (local != null) { delay(5_000); local = null } }
    val shown = local ?: current
    val off = p.isDisabled || dispatch == null
    var dialog by remember { mutableStateOf(0) } // 1 date, 2 time
    val commit = { d: LocalDateTime ->
        local = d
        p.cb("onChange")?.let { dispatch?.invoke(it, jsonOf("value" to formatPluginDate(d, mode))) }
    }
    val dateText = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(shown)
    val timeText = DateTimeFormatter.ofPattern("HH:mm").format(shown)
    Row(Modifier.alpha(if (off) 0.5f else 1f).semantics { contentDescription = p.a11y ?: "" }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (mode != "time") Chip(dateText, palette.primary, !off) { dialog = 1 }
        if (mode != "date") Chip(timeText, palette.primary, !off) { dialog = 2 }
    }
    if (dialog == 1) {
        val st = rememberDatePickerState(initialSelectedDateMillis = shown.toLocalDate().atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli())
        AlertDialog(
            onDismissRequest = { dialog = 0 },
            confirmButton = {
                TextButton({
                    st.selectedDateMillis?.let { ms ->
                        val day = java.time.Instant.ofEpochMilli(ms).atZone(ZoneId.of("UTC")).toLocalDate()
                        commit(day.atTime(shown.toLocalTime()))
                    }
                    dialog = 0
                }) { Text(tr("Done")) }
            },
            text = { DatePicker(st) },
        )
    }
    if (dialog == 2) {
        val st = rememberTimePickerState(shown.hour, shown.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { dialog = 0 },
            confirmButton = { TextButton({ commit(shown.toLocalDate().atTime(st.hour, st.minute)); dialog = 0 }) { Text(tr("Done")) } },
            text = { TimePicker(st) },
        )
    }
}

@Composable
private fun Chip(text: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(8.dp)).background(color.copy(alpha = 0.1f)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Text(text, style = TextStyle(fontSize = 16.sp, fontFeatureSettings = "tnum"), color = color)
    }
}

// MARK: - TextField

/** `TextField`: sends `onChange` 0.3 s after typing stops and when focus leaves; `onSubmit` on Done. A PIN is handed over once. */
@Composable
internal fun PluginTextField(p: Map<String, JSON>, dispatch: PluginDispatch?) {
    val palette = LocalPalette.current
    val value = p["value"].string ?: ""
    val placeholder = p["placeholder"].string ?: ""
    val keyboard = p["keyboard"].string ?: "text"
    var text by remember { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    val props = rememberUpdatedState(p)
    val textState = rememberUpdatedState(text)
    // The plugin's value wins while the field isn't being edited.
    LaunchedEffect(value) { if (!focused) text = value }
    fun send(k: String) { props.value.cb(k)?.let { dispatch?.invoke(it, jsonOf("value" to textState.value)) } }
    var pending by remember { mutableStateOf(0) }
    LaunchedEffect(pending) {
        if (pending > 0) { delay(300); send("onChange") }
    }
    val off = p.isDisabled || dispatch == null
    Box(
        Modifier.fillMaxWidth().alpha(if (off) 0.5f else 1f).clip(RoundedCornerShape(8.dp)).border(0.5.dp, palette.separator, RoundedCornerShape(8.dp))
            .background(palette.primary.copy(alpha = 0.06f)).padding(horizontal = 10.dp, vertical = 8.dp)
            .semantics { contentDescription = p.a11y ?: placeholder },
    ) {
        BasicTextField(
            value = text,
            onValueChange = { t ->
                val max = p["maxLength"].int ?: 1000
                text = if (t.length > max) t.take(max) else t
                if (focused) pending++
            },
            enabled = !off,
            singleLine = true,
            textStyle = TextStyle(fontSize = 16.sp, color = palette.primary),
            cursorBrush = Brush.linearGradient(listOf(Theme.accent, Theme.accent)),
            visualTransformation = if (keyboard == "pin") PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = when (keyboard) { "pin" -> KeyboardType.NumberPassword; "number" -> KeyboardType.Decimal; else -> KeyboardType.Text },
                imeAction = ImeAction.Done,
                autoCorrectEnabled = keyboard == "text",
            ),
            keyboardActions = KeyboardActions(onDone = {
                pending = 0
                send("onChange"); send("onSubmit")
                // A PIN is handed over once and never kept on screen.
                if (keyboard == "pin") text = ""
            }),
            modifier = Modifier.fillMaxWidth().androidxOnFocus { f ->
                val was = focused
                focused = f
                if (was && !f && textState.value != props.value["value"].string.orEmpty()) send("onChange")
            },
            decorationBox = { inner ->
                if (text.isEmpty()) Text(placeholder, style = TextStyle(fontSize = 16.sp), color = palette.secondary)
                inner()
            },
        )
    }
}

private fun Modifier.androidxOnFocus(onChange: (Boolean) -> Unit): Modifier = this.then(Modifier.onFocusChanged { onChange(it.isFocused) })

// MARK: - Modal

/**
 * A host sheet with the node's children. It opens only when `presented` turns true right after a user interaction in the
 * card (a plugin can't pop sheets on its own); closing it calls `onDismiss`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginModal(tree: PluginTree, p: Map<String, JSON>, kids: List<Int>, dispatch: PluginDispatch?) {
    val ctx = LocalPluginContext.current
    val presented = p["presented"].bool == true
    var shown by remember { mutableStateOf(false) }
    val props = rememberUpdatedState(p)
    LaunchedEffect(presented) {
        if (presented) { if (ctx.recentInteraction() && dispatch != null) shown = true } else shown = false
    }
    if (!shown) return
    val dismiss = {
        shown = false
        if (props.value["presented"].bool == true) props.value.cb("onDismiss")?.let { dispatch?.invoke(it, JsonObjectEmpty) }
    }
    val palette = LocalPalette.current
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)) {
        androidx.compose.runtime.CompositionLocalProvider(LocalPluginDispatch provides dispatch, LocalPluginContext provides ctx) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                p["title"].string?.takeIf { it.isNotEmpty() }?.let {
                    Text(it, style = Typo.cardTitle, color = palette.primary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                }
                for (id in kids) androidx.compose.runtime.key(id) { PluginNodeView(tree, id, PluginParent.Col(this)) }
            }
        }
    }
}
