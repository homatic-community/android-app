package com.istvanmakary.homatic.core.cards

import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.support.entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

class InfoCardsLogicTest {
    private val now = Instant.parse("2026-12-01T09:41:00Z")
    private val utc = ZoneId.of("UTC")

    @Test fun iframeOnlyHttpAndCertificateOnlyForTheHaHost() {
        assertEquals(true, InfoCardsLogic.iframeAllowsScheme("https"))
        assertEquals(true, InfoCardsLogic.iframeAllowsScheme("http"))
        assertEquals(false, InfoCardsLogic.iframeAllowsScheme("intent"))
        assertEquals(false, InfoCardsLogic.iframeAllowsScheme("file"))
        assertEquals(false, InfoCardsLogic.iframeAllowsScheme(null))
        assertEquals(true, InfoCardsLogic.iframeAnswersCertificate("Ha.Example.org", "ha.example.org"))
        assertEquals(false, InfoCardsLogic.iframeAnswersCertificate("evil.example.org", "ha.example.org"))
        assertEquals(false, InfoCardsLogic.iframeAnswersCertificate("ha.example.org", null))
    }

    @Test fun filterWrapsEntitiesCard() {
        val w = InfoCardsLogic.filterWrapped(jsonOf("type" to "entity-filter"), listOf(json("light.a")))
        assertEquals("""{"type":"entities","entities":["light.a"]}""", w.toString())
        val c = InfoCardsLogic.filterWrapped(jsonOf("card" to jsonOf("type" to "glance")), listOf(json("light.a")))
        assertEquals("""{"type":"glance","entities":["light.a"]}""", c.toString())
    }

    @Test fun filterPassesByConditionsAndLegacy() {
        val l = entity("light.l", "on")
        val lookup = { _: String -> l }
        assertEquals(true, InfoCardsLogic.filterPasses(json("light.l"), jsonOf("conditions" to listOf(jsonOf("state" to "on"))), lookup))
        assertEquals(false, InfoCardsLogic.filterPasses(json("light.l"), jsonOf("state_filter" to listOf("off")), lookup))
        assertEquals(true, InfoCardsLogic.filterPasses(jsonOf("entity" to "light.l"), jsonOf(), lookup))
    }

    @Test fun alarmKeypad() {
        assertEquals("12", InfoCardsLogic.alarmKey("1", "2"))
        assertEquals("1", InfoCardsLogic.alarmKey("12", "⌫"))
        assertEquals("", InfoCardsLogic.alarmKey("12", "C"))
        assertEquals("12345678", InfoCardsLogic.alarmKey("12345678", "9"))
        assertEquals("●●○○", InfoCardsLogic.alarmCodeDots("12"))
        assertEquals("mdi:home", InfoCardsLogic.alarmIcon("armed_home"))
    }

    @Test fun calendarPeriod() {
        assertEquals("day", InfoCardsLogic.calendarPeriod(jsonOf("entity" to "x")))
        assertNull(InfoCardsLogic.calendarPeriod(jsonOf("period" to jsonOf("fixed_period" to jsonOf()))))
    }

    @Test fun statisticRanges() {
        val month = jsonOf("period" to jsonOf("calendar" to jsonOf("period" to "month")))
        assertEquals(Instant.parse("2026-12-01T00:00:00Z") to now, InfoCardsLogic.statisticRange(month, now, utc))
        val prev = jsonOf("period" to jsonOf("calendar" to jsonOf("period" to "month", "offset" to -1)))
        assertEquals(Instant.parse("2026-11-01T00:00:00Z") to Instant.parse("2026-12-01T00:00:00Z"), InfoCardsLogic.statisticRange(prev, now, utc))
        val week = jsonOf("period" to jsonOf("calendar" to jsonOf("period" to "week")))
        assertEquals(Instant.parse("2026-11-30T00:00:00Z") to now, InfoCardsLogic.statisticRange(week, now, utc, Locale("hu", "HU")))
        assertEquals(Instant.parse("2026-11-29T00:00:00Z") to now, InfoCardsLogic.statisticRange(week, now, utc, Locale.US))
        assertEquals(Instant.parse("2026-12-01T00:00:00Z") to now, InfoCardsLogic.statisticRange(jsonOf(), now, utc))
        val rolling = jsonOf("period" to jsonOf("rolling_window" to jsonOf("duration" to jsonOf("minutes" to 5))))
        assertEquals(Instant.parse("2026-12-01T08:41:00Z") to now, InfoCardsLogic.statisticRange(rolling, now, utc)) // at least 1 h
    }

    @Test fun statisticBucketsAndValues() {
        assertEquals("hour", InfoCardsLogic.statisticBucket(now.minusSeconds(3600), now))
        assertEquals("day", InfoCardsLogic.statisticBucket(now.minusSeconds(5 * 86400), now))
        assertEquals("month", InfoCardsLogic.statisticBucket(now.minusSeconds(60 * 86400), now))
        assertEquals(6.0, InfoCardsLogic.statisticValue("change", listOf(1.0, 2.0, 3.0)))
        assertEquals(2.0, InfoCardsLogic.statisticValue("mean", listOf(1.0, 2.0, 3.0)))
        assertEquals(1.0, InfoCardsLogic.statisticValue("min", listOf(2.0, 1.0)))
        assertEquals(2.0, InfoCardsLogic.statisticValue("max", listOf(2.0, 1.0)))
        assertNull(InfoCardsLogic.statisticValue("mean", emptyList()))
        assertEquals(1, InfoCardsLogic.statisticPrecision(12.3))
        assertEquals(0, InfoCardsLogic.statisticPrecision(-120.0))
    }

    @Test fun iframeRatioAndUrl() {
        assertEquals(2.0, InfoCardsLogic.iframeRatio(jsonOf()))
        assertEquals(2.0, InfoCardsLogic.iframeRatio(jsonOf("aspect_ratio" to "50%")))
        assertEquals(16.0 / 9, InfoCardsLogic.iframeRatio(jsonOf("aspect_ratio" to "16:9")))
        assertEquals(4.0 / 3, InfoCardsLogic.iframeRatio(jsonOf("aspect_ratio" to "4x3")))
        assertEquals(2.0, InfoCardsLogic.iframeRatio(jsonOf("aspect_ratio" to "junk")))
        assertNull(InfoCardsLogic.iframeURL(jsonOf("url" to "javascript:alert(1)")))
        assertEquals("https://a.b", InfoCardsLogic.iframeURL(jsonOf("url" to "https://a.b")))
    }

    @Test fun clock() {
        assertEquals("09:41:00", InfoCardsLogic.clockText(jsonOf("show_seconds" to true), now, utc, Locale.US))
        assertEquals("9:41 AM", InfoCardsLogic.clockText(jsonOf("time_format" to "12"), now, utc, Locale.US))
        assertEquals("10:41", InfoCardsLogic.clockText(jsonOf("time_zone" to "Europe/Budapest"), now, utc, Locale.US))
        assertEquals("09:41", InfoCardsLogic.clockText(jsonOf("time_zone" to "Nope/Zone"), now, utc, Locale.US))
        assertEquals("Tuesday, December 1", InfoCardsLogic.clockDate(jsonOf(), now, utc, Locale.US))
        assertEquals(64, InfoCardsLogic.clockFontSize("large"))
        assertEquals(true, InfoCardsLogic.clockShowsDate(jsonOf("clock_size" to "large")))
        assertEquals(false, InfoCardsLogic.clockShowsDate(jsonOf()))
    }

    @Test fun plantReadings() {
        val e = entity("plant.p", "ok", mapOf("moisture" to 42, "problem" to "moisture low", "unit_of_measurement_dict" to mapOf("moisture" to "pct")))
        assertEquals("42 pct", InfoCardsLogic.plantReadingText(e, InfoCardsLogic.plantReadings[0]))
        assertEquals("– °C", InfoCardsLogic.plantReadingText(e, InfoCardsLogic.plantReadings[1]))
        assertEquals(true, InfoCardsLogic.plantHasProblem(e))
        assertEquals(false, InfoCardsLogic.plantHasProblem(entity("plant.p", "ok", mapOf("problem" to "none"))))
    }

    @Test fun distribution() {
        assertEquals(listOf(0.25, 0.75, 0.0), InfoCardsLogic.distributionFractions(listOf(1.0, 3.0, null)))
        assertEquals(listOf(0.0), InfoCardsLogic.distributionFractions(listOf(0.0)))
        assertEquals(true, InfoCardsLogic.distributionCollapsible(jsonOf(), 5))
        assertEquals(false, InfoCardsLogic.distributionCollapsible(jsonOf("expand_legend" to true), 5))
        assertEquals(false, InfoCardsLogic.distributionCollapsible(jsonOf(), 4))
    }

    @Test fun mapRegion() {
        val r = InfoCardsLogic.mapRegion(jsonOf(), listOf(47.0 to 19.0, 47.2 to 19.4))
        assertEquals(47.1, r.lat, 1e-9); assertEquals(19.2, r.lon, 1e-9)
        assertEquals(0.3, r.latSpan, 1e-9); assertEquals(0.6, r.lonSpan, 1e-9)
        assertEquals(0.02, InfoCardsLogic.mapRegion(jsonOf(), listOf(1.0 to 1.0)).latSpan, 1e-9)
    }
}
