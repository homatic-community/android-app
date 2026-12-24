package com.istvanmakary.homatic.ui.moreinfo

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.LogbookEntry
import com.istvanmakary.homatic.core.charts.TimeFormat
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.moreinfo.EntityLogbook
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.charts.ChartText
import com.istvanmakary.homatic.ui.charts.ChartLoading
import com.istvanmakary.homatic.ui.icons.EntityIcon
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.color
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The last `hours` of logbook entries for one entity. Owned by the more-info sheet, so scrolling rows in and out of
 * view does not reload it or reset the paging (iOS `LogbookModel`).
 */
@Stable
class LogbookModel {
    var entries by mutableStateOf<List<LogbookEntry>>(emptyList())
        private set
    var loaded by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var limit by mutableStateOf(EntityLogbook.PAGE_SIZE)

    suspend fun load(store: HAStore, entityID: String, hours: Double) {
        try {
            entries = store.logbook(entityID, hours)
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = !loaded
        }
        loaded = true
    }
}

/** "Napló (48 óra)": newest first, one section per day; each row says what happened and who / what did it. */
@Composable
internal fun EntityLogbookSections(entity: Entity, model: LogbookModel) {
    val title = tr("Logbook (48 hours)")
    when {
        !model.loaded -> ListSection(header = title) { row { ChartLoading(40.dp) } }
        model.entries.isEmpty() -> ListSection(header = title) {
            row {
                Text(
                    if (model.failed) tr("Couldn't load the logbook") else tr("No events in the last 48 hours"),
                    style = ListText.body, color = LocalPalette.current.secondary,
                )
            }
        }
        else -> {
            val days = EntityLogbook.days(model.entries, model.limit)
            val now = Clock.now()
            days.forEachIndexed { i, day ->
                val dayText = dayTitle(day.day, now)
                ListSection(header = if (i == 0) "$title · $dayText" else dayText) {
                    for (entry in day.entries) row(dividerInset = 76.dp) { LogbookRow(entity, entry) }
                    if (i == days.lastIndex && EntityLogbook.hasMore(model.entries, model.limit)) {
                        row { ButtonRow(tr("Show more")) { model.limit += EntityLogbook.PAGE_SIZE } }
                    }
                }
            }
        }
    }
}

private fun dayTitle(day: Instant, now: Instant): String = when (EntityLogbook.dayTitle(day, now)) {
    EntityLogbook.DayTitle.TODAY -> tr("Today")
    EntityLogbook.DayTitle.YESTERDAY -> tr("Yesterday")
    EntityLogbook.DayTitle.DATE -> {
        val locale = Locale.getDefault()
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMMdEEEE"), locale).format(day.atZone(ZoneId.systemDefault()))
    }
}

@Composable
private fun LogbookRow(entity: Entity, entry: LogbookEntry) {
    val store = LocalStore.current
    val palette = LocalPalette.current
    val past = EntityLogbook.pastEntity(entity, entry)
    val cause = EntityLogbook.cause(entry, store::personName) { store.entity(it).value.name }
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) {
            EntityIcon(null, past, Format.stateColor(past)?.color ?: palette.secondary, 24.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(EntityLogbook.what(entity, entry), style = ListText.body, color = palette.primary)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MdiIcon(cause.icon, palette.secondary, 14.dp)
                Text(cause.text, style = ListText.caption, color = palette.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(ChartText.time(TimeFormat.HOUR_MINUTE, entry.`when`), style = ListText.callout, color = palette.secondary)
    }
}
