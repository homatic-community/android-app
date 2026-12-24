package com.istvanmakary.homatic.core.charts

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToLong

/** Seconds since the epoch as a Double (Swift's `timeIntervalSince1970`). */
val Instant.sec: Double get() = epochSecond + nano / 1e9

/** Inverse of [sec], nanosecond precise. */
fun instantOfSec(s: Double): Instant {
    val whole = floor(s)
    return Instant.ofEpochSecond(whole.toLong(), ((s - whole) * 1e9).roundToLong())
}

/** Seconds from `a` to `b` (Swift's `b.timeIntervalSince(a)`). */
fun secondsBetween(a: Instant, b: Instant): Double = b.sec - a.sec

fun Instant.plusSec(s: Double): Instant = instantOfSec(sec + s)

/** The calendar components the charts bucket by (Swift `Calendar.Component` subset). */
enum class CalUnit { YEAR, MONTH, WEEK_OF_YEAR, DAY, HOUR, MINUTE, SECOND }

/** Swift's `DateInterval`: `contains` includes both ends. */
data class TimeInterval(val start: Instant, val end: Instant) {
    val duration: Double get() = secondsBetween(start, end)
    operator fun contains(t: Instant): Boolean = !t.isBefore(start) && !t.isAfter(end)
}

/**
 * The bits of Swift's `Calendar.current` the charts use, on `java.time`: bucket intervals, stepping, day starts.
 * Weeks start on the locale's first weekday, like `Calendar`.
 */
class ChartCalendar(val zone: ZoneId = ZoneId.systemDefault(), val locale: Locale = Locale.getDefault()) {
    /** A locale without a region (the tests' plain `hu` / `en`) gets ISO weeks, Monday first. */
    private val firstDay: DayOfWeek get() = (if (locale.country.isEmpty()) WeekFields.ISO else WeekFields.of(locale)).firstDayOfWeek

    fun startOfDay(t: Instant): Instant = t.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()

    /** The unit's interval containing `t` (`dateInterval(of:for:)`). */
    fun interval(unit: CalUnit, t: Instant): TimeInterval {
        val z: ZonedDateTime = t.atZone(zone)
        val date = z.toLocalDate()
        val offset = z.offset.totalSeconds
        val start: Instant = when (unit) {
            CalUnit.YEAR -> date.withDayOfYear(1).atStartOfDay(zone).toInstant()
            CalUnit.MONTH -> date.withDayOfMonth(1).atStartOfDay(zone).toInstant()
            CalUnit.WEEK_OF_YEAR -> date.with(TemporalAdjusters.previousOrSame(firstDay)).atStartOfDay(zone).toInstant()
            CalUnit.DAY -> date.atStartOfDay(zone).toInstant()
            CalUnit.HOUR -> Instant.ofEpochSecond(Math.floorDiv(t.epochSecond + offset, 3600L) * 3600 - offset)
            CalUnit.MINUTE -> Instant.ofEpochSecond(Math.floorDiv(t.epochSecond, 60L) * 60)
            CalUnit.SECOND -> Instant.ofEpochSecond(t.epochSecond)
        }
        return TimeInterval(start, add(unit, 1, start))
    }

    fun start(unit: CalUnit, t: Instant): Instant = interval(unit, t).start

    /** `date(byAdding:value:to:)`: calendar units keep the local time of day, hours and below are absolute. */
    fun add(unit: CalUnit, value: Int, t: Instant): Instant = when (unit) {
        CalUnit.YEAR -> t.atZone(zone).plusYears(value.toLong()).toInstant()
        CalUnit.MONTH -> t.atZone(zone).plusMonths(value.toLong()).toInstant()
        CalUnit.WEEK_OF_YEAR -> t.atZone(zone).plusWeeks(value.toLong()).toInstant()
        CalUnit.DAY -> t.atZone(zone).plusDays(value.toLong()).toInstant()
        CalUnit.HOUR -> t.plusSeconds(3600L * value)
        CalUnit.MINUTE -> t.plusSeconds(60L * value)
        CalUnit.SECOND -> t.plusSeconds(value.toLong())
    }

    fun isSameDay(a: Instant, b: Instant): Boolean = a.atZone(zone).toLocalDate() == b.atZone(zone).toLocalDate()

    /** `isDate(_:equalTo:toGranularity:)`. */
    fun isSame(unit: CalUnit, a: Instant, b: Instant): Boolean = start(unit, a) == start(unit, b)
}

/**
 * Which date / time layout a chart label uses. The renderer maps it to a localized pattern (Swift `Date.FormatStyle`):
 * HOUR_MINUTE "14:20", WEEKDAY "Mon", MONTH_DAY "Dec 1", MONTH "Dec", YEAR "2026", HOUR "14",
 * MONTH_DAY_HOUR_MINUTE "Dec 1, 14:20", WEEKDAY_MONTH_DAY "Mon, Dec 1".
 */
enum class TimeFormat { HOUR_MINUTE, WEEKDAY, MONTH_DAY, MONTH, YEAR, HOUR, MONTH_DAY_HOUR_MINUTE, WEEKDAY_MONTH_DAY }

object ChartTime {
    /** Axis label format for a chart spanning `spanSeconds` (Swift `chartTimeFormat(span:)`). */
    fun axisFormat(spanSeconds: Double): TimeFormat = when {
        spanSeconds < 36 * 3600 -> TimeFormat.HOUR_MINUTE
        spanSeconds < 8 * 86400 -> TimeFormat.WEEKDAY
        spanSeconds < 40 * 86400 -> TimeFormat.MONTH_DAY
        else -> TimeFormat.MONTH
    }

    /**
     * Selection bubble date format: a [override] (e.g. just the year for yearly buckets) wins, daily bars show the
     * day, otherwise the span decides (more than 36 h: with the date).
     */
    fun bubbleFormat(spanSeconds: Double, dayOnly: Boolean = false, override: TimeFormat? = null): TimeFormat = when {
        override != null -> override
        dayOnly -> TimeFormat.WEEKDAY_MONTH_DAY
        spanSeconds > 36 * 3600 -> TimeFormat.MONTH_DAY_HOUR_MINUTE
        else -> TimeFormat.HOUR_MINUTE
    }

    /** Whether the axis label at `t` is drawn: the one right at the end would be cut off by the chart's edge. */
    fun labelFits(t: Instant, start: Instant, end: Instant): Boolean = secondsBetween(t, end) > secondsBetween(start, end) * 0.06

    /** "1h 30m" (hours and minutes only, narrow width; the Hungarian units are "ó" and "p"). */
    fun durationText(seconds: Double, locale: Locale = Locale.getDefault()): String {
        val total = Math.round(seconds)
        val h = total / 3600
        val m = Math.round((total % 3600) / 60.0)
        val hu = locale.language == "hu"
        val sep = if (hu) " " else ""
        val parts = buildList {
            if (h > 0) add("$h$sep${if (hu) "ó" else "h"}")
            if (m > 0 || h == 0L) add("$m$sep${if (hu) "p" else "m"}")
        }
        return parts.joinToString(" ")
    }
}
