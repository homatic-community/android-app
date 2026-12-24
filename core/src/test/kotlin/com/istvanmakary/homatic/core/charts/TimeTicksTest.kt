package com.istvanmakary.homatic.core.charts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class TimeTicksTest {
    private val zone = ZoneId.of("Europe/Budapest")
    private val cal = ChartCalendar(zone)
    private fun local(s: String): Instant = LocalDateTime.parse(s.replace(' ', 'T')).atZone(zone).toInstant()
    private fun hours(ts: List<Instant>) = ts.map { it.atZone(zone).hour }

    @Test fun dayWindowGetsSixHourTicks() {
        val t = TimeTicks.ticks(local("2026-12-01 10:41"), local("2026-12-02 10:41"), 5, cal)
        assertEquals(listOf(12, 18, 0, 6), hours(t))
    }

    @Test fun twelveHoursGetTwoHourTicks() {
        val t = TimeTicks.ticks(local("2026-12-01 00:00"), local("2026-12-01 10:00"), 5, cal)
        assertEquals(listOf(0, 2, 4, 6, 8, 10), hours(t))
    }

    @Test fun monthWindowGetsWeeklyTicksOnMondays() {
        val t = TimeTicks.ticks(local("2026-11-01 10:00"), local("2026-12-01 10:00"), 5, cal)
        assertEquals(listOf(2, 9, 16, 23, 30), t.map { it.atZone(zone).dayOfMonth })
        assertTrue(t.all { it.atZone(zone).dayOfWeek.value == 1 })
    }

    @Test fun yearWindowGetsMonthOrQuarterTicks() {
        val t = TimeTicks.ticks(local("2025-12-01 00:00"), local("2026-12-01 00:00"), 5, cal)
        assertEquals(listOf(1, 4, 7, 10), t.map { it.atZone(zone).monthValue })
    }

    @Test fun emptyWindowHasNoTicks() {
        assertTrue(TimeTicks.ticks(local("2026-12-01 10:00"), local("2026-12-01 10:00"), 5, cal).isEmpty())
    }
}
