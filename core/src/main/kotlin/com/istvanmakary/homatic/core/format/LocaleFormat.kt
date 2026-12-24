package com.istvanmakary.homatic.core.format

import com.istvanmakary.homatic.core.Clock
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Locale number and relative-time text equal to what Apple's ICU produces on iOS (the Java formatters differ in
 * rounding and grouping, so these are explicit):
 * - rounding is half-even on the *shortest decimal text* of the double (`2.675` -> `2.68`; `DecimalFormat` would use the
 *   binary value and give `2.67`);
 * - grouping uses the locale's separator (hu: U+00A0) in threes, and languages with "minimum grouping digits 2"
 *   (hu, pl, es, ...) leave four-digit numbers ungrouped (`1234,5`, `12 345,5`);
 * - a value that rounds to zero keeps its sign (`-0`), like ICU.
 */
object LocaleFormat {
    private val minTwoGrouping = setOf("hu", "pl", "es", "pt", "bg", "et", "lv")

    /** `n.formatted(.number.precision(.fractionLength(min...max)))` in the default locale. */
    fun number(n: Double, minFraction: Int, maxFraction: Int, locale: Locale = Locale.getDefault()): String {
        val sym = DecimalFormatSymbols.getInstance(locale)
        if (n.isNaN()) return "NaN"
        if (n.isInfinite()) return (if (n < 0) sym.minusSign.toString() else "") + sym.infinity
        val negative = n < 0 || (n == 0.0 && 1 / n < 0)
        var d = BigDecimal(java.lang.Double.toString(kotlin.math.abs(n))).setScale(maxFraction, RoundingMode.HALF_EVEN)
        // trim trailing zeros down to minFraction
        var scale = maxFraction
        while (scale > minFraction && d.unscaledValue().mod(java.math.BigInteger.TEN).signum() == 0) {
            scale--; d = d.setScale(scale)
        }
        val plain = d.toPlainString()
        val intPart = plain.substringBefore('.')
        val frac = if (plain.contains('.')) plain.substringAfter('.') else ""
        val minGroup = if (locale.language in minTwoGrouping) 2 else 1
        val grouped = if (intPart.length >= 3 + minGroup) {
            intPart.reversed().chunked(3).reversed().joinToString(sym.groupingSeparator.toString()) { it.reversed() }
        } else intPart
        return (if (negative) sym.minusSign.toString() else "") + grouped + (if (frac.isNotEmpty()) sym.decimalSeparator + frac else "")
    }

    /** `n.formatted(.number.precision(.fractionLength(p)))`. */
    fun fixed(n: Double, fraction: Int): String = number(n, fraction, fraction)

    /**
     * `RelativeDateTimeFormatter` with `.named` style: "5 perccel ezelőtt" / "5 minutes ago", "tegnap" / "yesterday", ...
     * The unit is the largest non-zero calendar component of `now` → `d` (year, month, week, day, hour, minute, second;
     * sub-second parts are cut), in the system zone. Texts for hu and en (any other language: en), as ICU gives them.
     */
    fun relative(d: Instant, now: Instant = Clock.now(), zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        val from = ZonedDateTime.ofInstant(now, zone)
        val to = ZonedDateTime.ofInstant(d, zone)
        for (unit in listOf(ChronoUnit.YEARS, ChronoUnit.MONTHS, ChronoUnit.WEEKS, ChronoUnit.DAYS, ChronoUnit.HOURS, ChronoUnit.MINUTES, ChronoUnit.SECONDS)) {
            val v = unit.between(from, to)
            if (v != 0L) return phrase(unit, v, locale.language == "hu")
        }
        return if (locale.language == "hu") "most" else "now"
    }

    private fun phrase(unit: ChronoUnit, v: Long, hu: Boolean): String {
        val n = kotlin.math.abs(v)
        val past = v < 0
        if (hu) {
            val special = when (unit) {
                ChronoUnit.DAYS -> mapOf(-2L to "tegnapelőtt", -1L to "tegnap", 1L to "holnap", 2L to "holnapután")[v]
                ChronoUnit.WEEKS -> mapOf(-1L to "előző hét", 1L to "következő hét")[v]
                ChronoUnit.MONTHS -> mapOf(-1L to "előző hónap", 1L to "következő hónap")[v]
                ChronoUnit.YEARS -> mapOf(-1L to "előző év", 1L to "következő év")[v]
                else -> null
            }
            if (special != null) return special
            // noun, "ago" form (instrumental), future form
            val (noun, ago) = when (unit) {
                ChronoUnit.SECONDS -> "másodperc" to "másodperccel"
                ChronoUnit.MINUTES -> "perc" to "perccel"
                ChronoUnit.HOURS -> "óra" to "órával"
                ChronoUnit.DAYS -> "nap" to "nappal"
                ChronoUnit.WEEKS -> "hét" to "héttel"
                ChronoUnit.MONTHS -> "hónap" to "hónappal"
                else -> "év" to "évvel"
            }
            return if (past) "$n $ago ezelőtt" else "$n $noun múlva"
        }
        val special = when (unit) {
            ChronoUnit.DAYS -> mapOf(-1L to "yesterday", 1L to "tomorrow")[v]
            ChronoUnit.WEEKS -> mapOf(-1L to "last week", 1L to "next week")[v]
            ChronoUnit.MONTHS -> mapOf(-1L to "last month", 1L to "next month")[v]
            ChronoUnit.YEARS -> mapOf(-1L to "last year", 1L to "next year")[v]
            else -> null
        }
        if (special != null) return special
        val noun = when (unit) {
            ChronoUnit.SECONDS -> "second"; ChronoUnit.MINUTES -> "minute"; ChronoUnit.HOURS -> "hour"
            ChronoUnit.DAYS -> "day"; ChronoUnit.WEEKS -> "week"; ChronoUnit.MONTHS -> "month"; else -> "year"
        } + (if (n == 1L) "" else "s")
        return if (past) "$n $noun ago" else "in $n $noun"
    }
}
