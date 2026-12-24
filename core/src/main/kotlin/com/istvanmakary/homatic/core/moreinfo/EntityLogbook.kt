package com.istvanmakary.homatic.core.moreinfo

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.LogbookEntry
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.tr
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The entity logbook of the more-info sheet (iOS `EntityLogbook.swift`): newest first, one section per day; each row
 * says what happened and who / what did it.
 */
object EntityLogbook {
    const val PAGE_SIZE = 50

    /** The window the sheet asks for. */
    const val HOURS = 48.0

    /** Who or what did it: icon kind and text. */
    enum class CauseKind { PERSON, AUTOMATION, SCRIPT, SCHEDULER, SERVICE, LINK, DEVICE, MANUAL }

    data class Cause(val text: String, val kind: CauseKind) {
        /** MDI counterpart of the SF Symbol the iOS row uses. */
        val icon: String
            get() = when (kind) {
                CauseKind.PERSON -> "mdi:account"
                CauseKind.AUTOMATION -> "mdi:cog-transfer-outline"
                CauseKind.SCRIPT -> "mdi:script-text-outline"
                CauseKind.SCHEDULER -> "mdi:calendar-clock"
                CauseKind.SERVICE -> "mdi:home-outline"
                CauseKind.LINK -> "mdi:link-variant"
                CauseKind.DEVICE -> "mdi:gesture-tap-button"
                CauseKind.MANUAL -> "mdi:gesture-tap"
            }
    }

    /** What the row says: the state as text, or the humanized event message. */
    fun what(entity: Entity, entry: LogbookEntry): String =
        entry.state?.let { Format.stateText(entity, it) } ?: Format.humanize(entry.message ?: tr("Event"))

    /** The entity as it was then: past state, no live attributes. */
    fun pastEntity(entity: Entity, entry: LogbookEntry): Entity = entity.snapshot(entry.state ?: entity.state)

    /**
     * A person, then an automation / script / scheduler, then a device or other entity. `personName` resolves a user id,
     * `entityName` another entity's name.
     */
    fun cause(entry: LogbookEntry, personName: (String) -> String?, entityName: (String) -> String): Cause {
        entry.contextUserID?.let { return Cause(personName(it) ?: tr("User"), CauseKind.PERSON) }
        val name = entry.contextName ?: entry.contextEntityID?.let(entityName)
        when (entry.contextDomain ?: entry.contextEntityID?.substringBefore('.', "")?.takeIf { it.isNotEmpty() }) {
            "automation" -> return Cause(name ?: tr("Automation"), CauseKind.AUTOMATION)
            "script" -> return Cause(name ?: tr("Script"), CauseKind.SCRIPT)
            "scheduler" -> return Cause((name ?: tr("Scheduler")).replace("Scheduler -> ", ""), CauseKind.SCHEDULER)
        }
        if (entry.contextEventType == "call_service") return Cause("Home Assistant", CauseKind.SERVICE)
        // Caused by another entity's state change (group member, linked light...).
        if (entry.contextState != null && entry.contextEntityID != null) return Cause(entityName(entry.contextEntityID!!), CauseKind.LINK)
        if (name != null) return Cause(name, CauseKind.DEVICE)
        return Cause(tr("Manual / device"), CauseKind.MANUAL)
    }

    /** One day section: its start of day and rows. */
    data class Day(val day: Instant, val entries: List<LogbookEntry>)

    /** The first `limit` entries grouped by calendar day, newest day first. */
    fun days(entries: List<LogbookEntry>, limit: Int, zone: ZoneId = ZoneId.systemDefault()): List<Day> =
        entries.take(limit).groupBy { it.`when`.atZone(zone).toLocalDate() }.entries
            .sortedByDescending { it.key }.map { (d, l) -> Day(d.atStartOfDay(zone).toInstant(), l) }

    /** Whether "Show more" belongs under the last day: more entries exist than are shown. */
    fun hasMore(entries: List<LogbookEntry>, limit: Int): Boolean = entries.size > limit

    enum class DayTitle { TODAY, YESTERDAY, DATE }

    fun dayTitle(day: Instant, now: Instant, zone: ZoneId = ZoneId.systemDefault()): DayTitle {
        val d: LocalDate = day.atZone(zone).toLocalDate()
        val today = now.atZone(zone).toLocalDate()
        return when (d) {
            today -> DayTitle.TODAY
            today.minusDays(1) -> DayTitle.YESTERDAY
            else -> DayTitle.DATE
        }
    }
}
