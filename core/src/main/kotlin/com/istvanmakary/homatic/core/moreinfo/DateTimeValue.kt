package com.istvanmakary.homatic.core.moreinfo

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.json
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** input_datetime / date / time / datetime: which parts the entity has, the state as a wall-clock time and the service call (iOS `DateTimeControl`). */
object DateTimeValue {
    data class Parts(val date: Boolean, val time: Boolean)

    /** What the picker shows. */
    fun parts(e: Entity): Parts = when (e.domain) {
        "date" -> Parts(date = true, time = false)
        "time" -> Parts(date = false, time = true)
        "datetime" -> Parts(date = true, time = true)
        else -> Parts(e.attributes["has_date"].bool ?: true, e.attributes["has_time"].bool ?: false)
    }

    private val dateF = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val timeF = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val bothF = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    /**
     * The state as a local date-time: HA sends local wall time, except `datetime` (ISO, with offset). A time alone is
     * today at that time (`today`), so the picker shows it.
     */
    fun parse(e: Entity, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): LocalDateTime? = try {
        val s = e.state
        val (hasDate, hasTime) = parts(e)
        when {
            e.domain == "datetime" -> java.time.OffsetDateTime.parse(s).atZoneSameInstant(zone).toLocalDateTime()
            hasDate && hasTime -> LocalDateTime.parse(s, bothF)
            hasDate -> LocalDate.parse(s, dateF).atStartOfDay()
            else -> LocalTime.parse(s, timeF).atDate(today)
        }
    } catch (_: DateTimeParseException) {
        null
    }

    /** The service to call for a picked value: (domain, service, data). */
    fun call(e: Entity, picked: LocalDateTime, zone: ZoneId = ZoneId.systemDefault()): Triple<String, String, Map<String, JSON>> {
        val (hasDate, hasTime) = parts(e)
        return when (e.domain) {
            "date" -> Triple("date", "set_value", mapOf("date" to json(dateF.format(picked))))
            "time" -> Triple("time", "set_value", mapOf("time" to json(timeF.format(picked))))
            "datetime" -> Triple(
                "datetime", "set_value",
                mapOf("datetime" to json(DateTimeFormatter.ISO_INSTANT.format(picked.atZone(zone).toInstant()))),
            )
            else -> Triple(
                "input_datetime", "set_datetime",
                if (hasDate && hasTime) mapOf("datetime" to json(bothF.format(picked)))
                else if (hasDate) mapOf("date" to json(dateF.format(picked)))
                else mapOf("time" to json(timeF.format(picked))),
            )
        }
    }
}
