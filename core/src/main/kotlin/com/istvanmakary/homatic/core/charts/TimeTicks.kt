package com.istvanmakary.homatic.core.charts

import java.time.Instant

/**
 * Round time-axis tick positions for a window (Swift Charts' `AxisMarks(values: .automatic(desiredCount:))` on dates):
 * the smallest "calendar-round" step that gives at most about `desired` intervals, aligned to local time (hours to
 * midnight, days to midnight, weeks to the first weekday, months / years to their first day).
 */
object TimeTicks {
    private data class Step(val unit: CalUnit, val n: Int, val approxSeconds: Double)

    private val STEPS = listOf(
        Step(CalUnit.MINUTE, 1, 60.0), Step(CalUnit.MINUTE, 5, 300.0), Step(CalUnit.MINUTE, 10, 600.0),
        Step(CalUnit.MINUTE, 15, 900.0), Step(CalUnit.MINUTE, 30, 1800.0),
        Step(CalUnit.HOUR, 1, 3600.0), Step(CalUnit.HOUR, 2, 7200.0), Step(CalUnit.HOUR, 3, 10800.0),
        Step(CalUnit.HOUR, 6, 21600.0), Step(CalUnit.HOUR, 12, 43200.0),
        Step(CalUnit.DAY, 1, 86400.0), Step(CalUnit.DAY, 2, 172800.0), Step(CalUnit.WEEK_OF_YEAR, 1, 604800.0),
        Step(CalUnit.WEEK_OF_YEAR, 2, 1209600.0), Step(CalUnit.MONTH, 1, 2_629_800.0), Step(CalUnit.MONTH, 3, 7_889_400.0),
        Step(CalUnit.MONTH, 6, 15_778_800.0), Step(CalUnit.YEAR, 1, 31_557_600.0),
    )

    /** Tick instants within start...end (inclusive), ascending; empty for an empty window. */
    fun ticks(start: Instant, end: Instant, desired: Int = 5, cal: ChartCalendar = ChartCalendar()): List<Instant> {
        val span = secondsBetween(start, end)
        if (span <= 0 || desired <= 0) return emptyList()
        val raw = span / desired
        val step = STEPS.firstOrNull { it.approxSeconds >= raw * 0.999 } ?: STEPS.last()
        val out = ArrayList<Instant>()
        var t = firstTick(start, step, cal)
        var guard = 0
        while (t <= end && guard++ < 500) {
            if (t >= start) out.add(t)
            t = next(t, step, cal)
        }
        return out
    }

    /** The first aligned tick at or after `start`'s unit boundary (may be before `start`; callers filter). */
    private fun firstTick(start: Instant, step: Step, cal: ChartCalendar): Instant {
        val base = cal.start(step.unit, start)
        return when (step.unit) {
            CalUnit.MINUTE -> {
                val z = base.atZone(cal.zone)
                base.minusSeconds((z.minute % step.n) * 60L)
            }
            CalUnit.HOUR -> {
                val z = base.atZone(cal.zone)
                base.minusSeconds((z.hour % step.n) * 3600L)
            }
            CalUnit.MONTH -> {
                val m = base.atZone(cal.zone).monthValue - 1
                cal.add(CalUnit.MONTH, -(m % step.n), base)
            }
            else -> base
        }
    }

    private fun next(t: Instant, step: Step, cal: ChartCalendar): Instant = cal.add(step.unit, step.n, t)
}
