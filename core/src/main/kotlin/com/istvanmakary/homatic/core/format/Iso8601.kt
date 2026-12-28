package com.istvanmakary.homatic.core.format

import java.time.Instant
import java.time.LocalDate

/**
 * Swift's `ISO8601DateFormatter().date(from:)` with its default options (internet date-time): `yyyy-MM-dd'T'HH:mm:ss`
 * plus `Z` or a `±HH`, `±HHMM`, `±HH:MM` offset. No fractional seconds and no zone-less text (both are nil there, so HA
 * timestamps with microseconds stay plain words). Out-of-range fields roll over like Foundation (hour 24, Feb 30).
 * `fractional`: also with fractional seconds (`.withFractionalSeconds` as a second try), for state timestamps.
 */
object Iso8601 {
    private val RE = Regex("(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2}):(\\d{2})(Z|[+-]\\d{2}(?::?\\d{2})?)")
    private val FRACTION = Regex("(\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2})\\.(\\d+)(.*)")

    fun parse(s: String, fractional: Boolean = false): Instant? {
        if (fractional) {
            FRACTION.matchEntire(s)?.let { m ->
                val (base, digits, zone) = m.destructured
                val nanos = (digits + "000000000").take(9).toLong()
                return parse(base + zone)?.plusNanos(nanos)
            }
        }
        val m = RE.matchEntire(s) ?: return null
        val g = m.groupValues
        val month = g[2].toInt()
        if (month !in 1..12) return null
        val day = LocalDate.of(g[1].toInt(), month, 1).plusDays(g[3].toLong() - 1)
        var secs = day.toEpochDay() * 86400 + g[4].toLong() * 3600 + g[5].toLong() * 60 + g[6].toLong()
        val z = g[7]
        if (z != "Z") {
            val digits = z.substring(1).replace(":", "")
            val off = digits.substring(0, 2).toLong() * 3600 + (if (digits.length > 2) digits.substring(2).toLong() * 60 else 0)
            secs -= if (z[0] == '-') -off else off
        }
        return Instant.ofEpochSecond(secs)
    }
}
