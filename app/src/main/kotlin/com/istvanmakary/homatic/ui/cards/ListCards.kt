package com.istvanmakary.homatic.ui.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.LogbookEntry
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.cards.AreaLogic
import com.istvanmakary.homatic.core.cards.CalendarLogic
import com.istvanmakary.homatic.core.cards.ListDateText
import com.istvanmakary.homatic.core.cards.LogbookLogic
import com.istvanmakary.homatic.core.cards.TodoLogic
import com.istvanmakary.homatic.core.charts.ChartColors
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.format.HAColor
import com.istvanmakary.homatic.core.format.Icons
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.entityState
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.images.HAImage
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.color
import com.istvanmakary.homatic.ui.theme.glass
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.json.JsonPrimitive
import androidx.compose.ui.graphics.Color as ComposeColor

/** List-like cards (iOS `ListCards.swift`): to-do / shopping list, calendar, logbook and the area card. */
object ListCards {
    val renderers: Map<String, CardRenderer> = mapOf(
        "todo-list" to { c -> TodoListCard(c) },
        "shopping-list" to { c -> TodoListCard(c) },
        "calendar" to { c -> CalendarCard(c) },
        "logbook" to { c -> LogbookCard(c) },
        "area" to { c -> AreaCard(c) },
    )
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxWidth().heightIn(min = 60.dp), contentAlignment = Alignment.Center) { PendingSpinner() }
}

/** todo-list: open items (tap the circle to complete), completed ones underneath, a field to add a new one. */
@Composable
private fun TodoListCard(config: JSON) {
    val palette = LocalPalette.current
    val store = LocalStore.current
    val haptics = LocalHapticFeedback.current
    val epoch by store.epoch.collectAsState()
    val id = TodoLogic.entityID(config)
    val e by entityState(id)
    var items by remember { mutableStateOf<List<JSON>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var newItem by remember { mutableStateOf("") }
    var showDone by remember { mutableStateOf(false) }
    // The entity's state is the open item count: reload whenever it (or the connection) changes.
    LaunchedEffect(id, e.state, e.lastUpdated, epoch) {
        runCatching { store.connection.command(jsonOf("type" to "todo/item/list", "entity_id" to id)) }.getOrNull()?.let { items = it["items"].array.orEmpty() }
        loaded = true
    }
    val (open, done) = TodoLogic.split(items)
    fun add() {
        val data = TodoLogic.addData(newItem) ?: return
        newItem = ""
        store.perform("todo", "add_item", entityID = id, data = data)
    }
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(config["title"].string ?: e.name, style = Typo.cardTitle, color = palette.primary, modifier = Modifier.padding(bottom = 4.dp))
            if (!loaded) Loading() else {
                if (open.isEmpty()) Text(tr("Nothing to do"), style = Typo.caption, color = palette.secondary, modifier = Modifier.padding(vertical = 6.dp))
                open.forEach { TodoRow(it, false, id, haptics) }
                if (config["hide_create"].bool != true) {
                    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) { MdiIcon("mdi:plus", palette.secondary, 22.dp) }
                        BasicTextField(
                            newItem, { newItem = it }, singleLine = true,
                            textStyle = Typo.rowName.copy(color = palette.primary), cursorBrush = SolidColor(palette.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }),
                            modifier = Modifier.weight(1f),
                            decorationBox = { inner ->
                                if (newItem.isEmpty()) Text(tr("Add item"), style = Typo.rowName, color = palette.tertiary)
                                inner()
                            },
                        )
                    }
                }
                if (done.isNotEmpty() && config["hide_completed"].bool != true) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp)
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { showDone = !showDone },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(tr("Completed (%lld)", done.size), style = Typo.caption, color = palette.secondary, modifier = Modifier.weight(1f))
                        MdiIcon(if (showDone) "mdi:chevron-up" else "mdi:chevron-down", palette.secondary, 20.dp)
                    }
                    if (showDone) done.forEach { TodoRow(it, true, id, haptics) }
                }
            }
        }
    }
}

@Composable
private fun TodoRow(item: JSON, done: Boolean, entity: String, haptics: androidx.compose.ui.hapticfeedback.HapticFeedback) {
    val palette = LocalPalette.current
    val store = LocalStore.current
    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier.width(26.dp).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                val uid = item["uid"].string ?: return@clickable
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                store.perform("todo", "update_item", entityID = entity, data = TodoLogic.toggleData(uid, done))
            },
            contentAlignment = Alignment.Center,
        ) {
            if (done) MdiIcon("mdi:check-circle", HAColor.green.color, 24.dp) else MdiIcon("mdi:circle-outline", palette.secondary, 24.dp)
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp), modifier = Modifier.weight(1f)) {
            Text(
                item["summary"].string ?: "", style = Typo.rowName, color = if (done) palette.secondary else palette.primary,
                textDecoration = if (done) TextDecoration.LineThrough else null,
            )
            item["due"].string?.let { Text(ListDateText.due(it), style = Typo.caption, color = palette.secondary) }
        }
    }
}

/** calendar card: the coming week's events of the given calendars, grouped by day. */
@Composable
private fun CalendarCard(config: JSON) {
    val palette = LocalPalette.current
    val store = LocalStore.current
    val epoch by store.epoch.collectAsState()
    val ids = CalendarLogic.entityIDs(config)
    var events by remember { mutableStateOf<List<CalendarLogic.Event>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(ids, epoch) {
        val (start, end) = CalendarLogic.window(config)
        val out = mutableListOf<CalendarLogic.Event>()
        for (id in ids) {
            val r = runCatching {
                store.connection.callServiceResponse("calendar", "get_events", id, mapOf(
                    "start_date_time" to JsonPrimitive(start.toString()), "end_date_time" to JsonPrimitive(end.toString()),
                ))
            }.getOrNull() ?: continue
            out += CalendarLogic.events(id, r)
        }
        events = out.sortedBy { it.start }
        loaded = true
    }
    Card {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            config["title"].string?.let { Text(it, style = Typo.cardTitle, color = palette.primary) }
            if (!loaded) Loading()
            else if (events.isEmpty()) Text(tr("No upcoming events"), style = Typo.caption, color = palette.secondary)
            else CalendarLogic.byDay(events).forEach { (day, list) ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(CalendarLogic.dayTitle(day), style = Typo.caption, color = palette.secondary)
                    list.forEach { ev ->
                        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.fillMaxHeight().width(4.dp).background(ComposeColor(ChartColors.paletteColor(CalendarLogic.colorIndex(ev.calendar, ids))), RoundedCornerShape(2.dp)))
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(ev.summary, style = Typo.rowName, color = palette.primary)
                                Text(CalendarLogic.timeText(ev), style = Typo.caption, color = palette.secondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** logbook card: the given entities' changes in the last `hours_to_show`, newest first. */
@Composable
private fun LogbookCard(config: JSON) {
    val palette = LocalPalette.current
    val store = LocalStore.current
    val epoch by store.epoch.collectAsState()
    val ids = LogbookLogic.entityIDs(config)
    val hours = LogbookLogic.hours(config)
    var entries by remember { mutableStateOf<List<LogbookEntry>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(ids, hours, epoch) {
        val all = mutableListOf<LogbookEntry>()
        for (id in ids) runCatching { store.logbook(id, hours) }.getOrNull()?.let { all += it }
        entries = LogbookLogic.merge(all)
        loaded = true
    }
    Card {
        Column(Modifier.fillMaxWidth()) {
            Text(config["title"].string ?: tr("Logbook"), style = Typo.cardTitle, color = palette.primary, modifier = Modifier.padding(bottom = 6.dp))
            if (!loaded) Loading()
            else if (entries.isEmpty()) Text(tr("No events"), style = Typo.caption, color = palette.secondary)
            else entries.take(LogbookLogic.MAX_ROWS).forEach { en ->
                val e by entityState(en.entityID ?: "")
                Row(Modifier.padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) { MdiIcon(Icons.mdiName(null, e), palette.secondary, 20.dp) }
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp), modifier = Modifier.weight(1f)) {
                        Text(LogbookLogic.title(e, en), style = Typo.rowName, color = palette.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(LogbookLogic.caption(en) { store.personName(it) }, style = Typo.caption, color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** area card: the area's name, temperature / humidity, active alerts and toggles for its lights / switches / fans. */
@Composable
private fun AreaCard(config: JSON) {
    val palette = LocalPalette.current
    val store = LocalStore.current
    val epoch by store.epoch.collectAsState()
    var area by remember { mutableStateOf<JSON?>(null) }
    var entityIDs by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(config, epoch) {
        // Area name from the area registry; members = entities in the area directly or through their device.
        val areaID = config["area"].string ?: return@LaunchedEffect
        val c = store.connection
        val areas = runCatching { c.command(jsonOf("type" to "config/area_registry/list")) }.getOrNull().array.orEmpty()
        area = areas.firstOrNull { it["area_id"].string == areaID }
        val reg = runCatching { c.command(jsonOf("type" to "config/entity_registry/list_for_display")) }.getOrNull()["entities"].array.orEmpty()
        val devices = runCatching { c.command(jsonOf("type" to "config/device_registry/list")) }.getOrNull().array.orEmpty()
        entityIDs = AreaLogic.memberIDs(areaID, reg, devices)
    }
    val flow = remember(store, entityIDs) {
        combine(entityIDs.map { store.entity(it).flow }) { it.toList() }
    }
    val entities = flow.collectAsState(emptyList()).value.filter { it.exists }
    val toggles = AreaLogic.toggles(entities)
    val alerts = AreaLogic.alerts(entities)
    val summary = AreaLogic.summary(AreaLogic.temperature(entities), AreaLogic.humidity(entities))
    ActionArea(AreaLogic.actionConfig(config), null, defaultTap = "none") {
        Box(Modifier.fillMaxWidth().glass(palette)) {
            area["picture"].string?.let {
                HAImage(it, Modifier.matchParentSize(), diskCache = true)
                Box(Modifier.matchParentSize().background(palette.cardFill.copy(alpha = 0.65f)))
            }
            Column(Modifier.fillMaxWidth().heightIn(min = 90.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(area["name"].string ?: config["area"].string ?: "", style = Typo.sectionTitle, color = palette.primary)
                        summary?.let { Text(it, style = Typo.tileValue, color = palette.secondary) }
                    }
                    alerts.forEach { a ->
                        Box(Modifier.padding(start = 6.dp).glass(palette, CircleShape).padding(6.dp)) {
                            MdiIcon(Icons.mdiName(null, a), HAColor.red.color, 24.dp)
                        }
                    }
                }
                if (toggles.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val haptics = LocalHapticFeedback.current
                        toggles.forEach { t ->
                            val on = t.state == "on"
                            val tint = if (on) (Format.stateColor(t) ?: HAColor.amber).color else palette.secondary
                            Box(Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                                store.toggle(t); haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }) { GlyphCircle(Icons.mdiName(null, t), tint, 40.dp, filled = on) }
                        }
                    }
                }
            }
        }
    }
}
