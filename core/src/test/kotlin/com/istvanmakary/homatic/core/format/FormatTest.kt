package com.istvanmakary.homatic.core.format

import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.L10n
import com.istvanmakary.homatic.core.support.XcstringsLocalizer
import com.istvanmakary.homatic.core.support.entity
import com.istvanmakary.homatic.core.support.pinnedNow
import com.istvanmakary.homatic.core.support.withLocale
import com.istvanmakary.homatic.core.tr
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue

/** Runs [block] in the language with its real translations (also English: the `state.*` keys need their en text). */
fun <T> inLanguage(lang: String, block: () -> T): T = withLocale(lang) {
    if (lang == "en") L10n.localizer = XcstringsLocalizer("en")
    block()
}

/** iOS `date(_:)`. */
fun date(iso: String): Instant = Iso8601.parse(iso)!!

/** The iOS test scheme runs in Hungarian (hu_HU) with the pinned clock: expected texts are the app's Hungarian ones. */
abstract class HuTest {
    private var savedClock: Instant? = null

    @BeforeEach fun pin() { savedClock = Clock.pinned; Clock.pinned = pinnedNow }
    @AfterEach fun unpin() { Clock.pinned = savedClock }

    fun <T> hu(block: () -> T): T = inLanguage("hu", block)
}

class FormatStateTextTest : HuTest() {
    @Test fun unavailableAndUnknown() = hu {
        assertEquals("Nem elérhető", Format.stateText(entity("light.x", "unavailable")))
        assertEquals(tr("Unknown"), Format.stateText(entity("light.x", "unknown")))
    }

    @Test fun binarySensorByDeviceClass() = hu {
        assertEquals("Nyitva", Format.stateText(entity("binary_sensor.d", "on", mapOf("device_class" to "door"))))
        assertEquals("Zárva", Format.stateText(entity("binary_sensor.d", "off", mapOf("device_class" to "window"))))
        assertEquals("Észlelve", Format.stateText(entity("binary_sensor.m", "on", mapOf("device_class" to "motion"))))
        assertEquals("Nincs észlelés", Format.stateText(entity("binary_sensor.m", "off", mapOf("device_class" to "occupancy"))))
        assertEquals(tr("Low"), Format.stateText(entity("binary_sensor.b", "on", mapOf("device_class" to "battery"))))
        assertEquals(tr("On"), Format.stateText(entity("binary_sensor.x", "on")))
        assertEquals(tr("Off"), Format.stateText(entity("binary_sensor.x", "off")))
    }

    @Test fun numbersWithUnitsAndPrecision() = hu {
        assertEquals("21.5 °C", Format.stateText(entity("sensor.t", "21.5", mapOf("unit_of_measurement" to "°C")))) // raw kept
        assertEquals("48%", Format.stateText(entity("sensor.h", "48", mapOf("unit_of_measurement" to "%"))))
        assertEquals("7", Format.stateText(entity("sensor.n", "7")))
        assertEquals("21,5 °C", Format.stateText(entity("sensor.t", "21.456", mapOf("unit_of_measurement" to "°C"), precision = 1)))
        assertEquals("3", Format.stateText(entity("input_number.n", "3")))
        // a number in a non-numeric domain is a word
        assertEquals("3", Format.stateText(entity("input_select.s", "3")))
    }

    @Test fun overrideState() = hu {
        val e = entity("light.x", "on")
        assertEquals("Ki", Format.stateText(e, state = "off"))
    }

    @Test fun timestampSensorIsRelative() = hu {
        val e = entity("sensor.ts", "2026-12-01T09:36:00Z", mapOf("device_class" to "timestamp"))
        assertEquals(Format.relative(date("2026-12-01T09:36:00Z")), Format.stateText(e))
        assertNotEquals(e.state, Format.stateText(e))
        assertEquals("5 perccel ezelőtt", Format.stateText(e))
    }

    @Test fun numberText() = hu {
        assertEquals("21.5", Format.numberText(21.5, raw = "21.5"))
        assertEquals("21,12", Format.numberText(21.123456, raw = "21.123456")) // float noise dropped (locale format)
        assertEquals("3", Format.numberText(3.0, raw = "3.0", precision = 0))
        assertEquals("3,00", Format.numberText(3.0, raw = "3", precision = 2))
    }

    @Test fun stateWordAndHumanize() = hu {
        assertEquals("Be", Format.stateWord("on"))
        assertEquals("Távol", Format.stateWord("not_home"))
        assertEquals("Some custom mode", Format.stateWord("some_custom_mode"))
        assertEquals("", Format.humanize(""))
        assertEquals("A b", Format.humanize("a_b"))
    }

    @Test fun englishWords() = inLanguage("en") {
        assertEquals("On", Format.stateWord("on"))
        assertEquals("Away", Format.stateWord("not_home"))
        assertEquals("Clear", Format.stateText(entity("binary_sensor.m", "off", mapOf("device_class" to "occupancy"))))
        assertEquals("21.5 °C", Format.stateText(entity("sensor.t", "21.456", mapOf("unit_of_measurement" to "°C"), precision = 1)))
    }
}

class FormatAttributeTest : HuTest() {
    @Test fun attributeText() = hu {
        val c = entity("climate.n", "heat", mapOf("current_temperature" to 21.5, "temperature" to 22, "preset_mode" to "none",
            "hvac_action" to "heating", "fan_modes" to listOf("auto", "low")))
        assertEquals("21.5 °C", Format.attributeText(c, "current_temperature"))
        assertEquals("22 °C", Format.attributeText(c, "target_temperature"))
        assertEquals("Kézi", Format.attributeText(c, "preset_mode"))
        assertNull(Format.attributeText(c, "missing"))
        assertEquals(Format.stateText(c), Format.attributeText(c, "state"))
        assertEquals("50%", Format.attributeText(entity("light.l", "on", mapOf("brightness" to 128)), "brightness"))
        assertEquals("33%", Format.attributeText(entity("media_player.m", "on", mapOf("volume_level" to 0.33)), "volume_level"))
        assertEquals("40%", Format.attributeText(entity("cover.c", "open", mapOf("current_position" to 40)), "current_position"))
        assertNull(Format.attributeText(entity("light.l", "on", mapOf("x" to null)), "x"))
    }

    @Test fun tileSecondary() = hu {
        assertEquals("100%", Format.tileSecondary(entity("light.l", "on", mapOf("brightness" to 255))))
        assertEquals("Ki", Format.tileSecondary(entity("light.l", "off")))
        assertEquals("Nyitva · 40%", Format.tileSecondary(entity("cover.c", "open", mapOf("current_position" to 40))))
        assertEquals(Format.stateWord("closed"), Format.tileSecondary(entity("cover.c", "closed", mapOf("current_position" to 0))))
        val climate = entity("climate.c", "heat", mapOf("current_temperature" to 20, "hvac_action" to "heating"))
        assertEquals("20 °C · ${Format.stateWord("heating")}", Format.tileSecondary(climate))
        val player = entity("media_player.m", "playing", mapOf("media_title" to "Song"))
        assertEquals("${Format.stateWord("playing")} · Song", Format.tileSecondary(player))
        assertEquals("Nem elérhető", Format.tileSecondary(entity("light.l", "unavailable")))
    }
}

class FormatActivityTest {
    @ParameterizedTest
    @CsvSource(
        "light.x,on,true", "light.x,off,false", "switch.x,unavailable,false",
        "cover.x,closed,false", "cover.x,opening,true", "lock.x,locked,false", "lock.x,unlocked,true",
        "person.x,not_home,false", "person.x,work,true", "media_player.x,idle,false",
        "media_player.x,playing,true", "timer.x,active,true", "timer.x,idle,false",
        "vacuum.x,docked,false", "vacuum.x,cleaning,true", "alarm_control_panel.x,disarmed,false",
        "alarm_control_panel.x,armed_away,true", "sensor.x,12,true", "scene.x,2026-01-01,true",
        "script.x,off,false", "script.x,on,true", "camera.x,idle,false", "camera.x,streaming,true",
    )
    fun isActive(id: String, state: String, expected: Boolean) {
        assertEquals(expected, Format.isActive(entity(id, state)))
    }

    @Test fun climateFollowsHvacAction() {
        assertTrue(Format.isActive(entity("climate.x", "heat", mapOf("hvac_action" to "heating"))))
        assertTrue(!Format.isActive(entity("climate.x", "heat", mapOf("hvac_action" to "idle"))))
        assertTrue(Format.isActive(entity("climate.x", "heat"))) // no action reported: state decides
        assertTrue(!Format.isActive(entity("climate.x", "off")))
    }

    @Test fun tintsCardOnlyForStatefulDomains() {
        assertTrue(Format.tintsCard(entity("light.x", "on")))
        assertTrue(!Format.tintsCard(entity("sensor.x", "5")))
        assertTrue(!Format.tintsCard(entity("light.x", "off")))
    }
}

class FormatColorTest {
    @Test fun lockAndAlarmColorsIgnoreActivity() {
        assertEquals(HAColor.green, Format.domainColor(entity("lock.x", "locked")))
        assertEquals(HAColor.red, Format.domainColor(entity("lock.x", "jammed")))
        assertEquals(HAColor.orange, Format.domainColor(entity("lock.x", "unlocking")))
        assertEquals(HAColor.red, Format.domainColor(entity("alarm_control_panel.x", "triggered")))
        assertEquals(HAColor.green, Format.domainColor(entity("alarm_control_panel.x", "armed_night")))
        assertEquals(HAColor.orange, Format.domainColor(entity("alarm_control_panel.x", "pending")))
        assertNull(Format.domainColor(entity("alarm_control_panel.x", "disarmed")))
    }

    @Test fun batteryLevels() {
        fun b(s: String) = Format.domainColor(entity("sensor.b", s, mapOf("device_class" to "battery")))
        assertEquals(HAColor.green, b("80"))
        assertEquals(HAColor.orange, b("50"))
        assertEquals(HAColor.red, b("10"))
        assertNull(b("n/a"))
    }

    @Test fun activeDomainColors() {
        assertEquals(HAColor.amber, Format.domainColor(entity("light.x", "on")))
        assertNull(Format.domainColor(entity("light.x", "off")))
        assertEquals(HAColor.blue, Format.domainColor(entity("climate.x", "cool", mapOf("hvac_action" to "cooling"))))
        assertEquals(HAColor.deepOrange, Format.domainColor(entity("climate.x", "heat", mapOf("hvac_action" to "heating"))))
        assertEquals(HAColor.red, Format.domainColor(entity("binary_sensor.x", "on", mapOf("device_class" to "smoke"))))
        assertEquals(HAColor.amber, Format.domainColor(entity("binary_sensor.x", "on", mapOf("device_class" to "door"))))
        assertEquals(HAColor.green, Format.domainColor(entity("person.x", "home")))
        assertEquals(HAColor.blue, Format.domainColor(entity("person.x", "work")))
        assertEquals(HAColor.purple, Format.domainColor(entity("cover.x", "open")))
        assertNull(Format.domainColor(entity("sensor.x", "1")))
    }

    @Test fun configuredColors() {
        val on = entity("light.x", "on")
        val off = entity("light.x", "off")
        assertEquals(HAColor.red, Format.stateColor(on, config = "red"))
        assertNull(Format.stateColor(off, config = "red"))
        assertNull(Format.stateColor(on, config = "none"))
        assertEquals(HAColor.amber, Format.stateColor(on, config = "state"))
        assertEquals(HAColor.red, Format.badgeColor(off, config = "red")) // badges: always
        assertNull(Format.badgeColor(off, config = "none"))
        assertEquals(HAColor.amber, Format.domainColorWhenOn(off))
        assertNull(Format.domainColorWhenOn(entity("sensor.x", "1")))
    }

    @Test fun namedColors() {
        assertEquals(HAColor.teal, Format.namedColor("teal"))
        assertEquals(HAColor.hex(0xFF0000), Format.namedColor("#FF0000"))
        assertNull(Format.namedColor("#F00")) // short hex unsupported
        assertEquals(Rgba(1.0, 0.0, 0.0), Format.namedColor("rgb(255, 0, 0)"))
        assertNull(Format.namedColor("rgb(1,2)"))
        assertNull(Format.namedColor("no-such-colour"))
    }

    @Test fun colourEncoding() {
        assertEquals("#F44336", HAColor.red.hex)
        assertEquals(0xFFF44336.toInt(), HAColor.red.argb)
        assertEquals(Theme.accent, Format.namedColor("primary"))
    }
}

/** What the Java formatters would get wrong against Apple's ICU (the reason for [LocaleFormat]). */
class LocaleFormatTest : HuTest() {
    @Test fun huNumbers() = hu {
        assertEquals("21,12", LocaleFormat.number(21.123456, 0, 2))
        assertEquals("1234,5", LocaleFormat.number(1234.5, 0, 2)) // hu: min. grouping digits 2
        assertEquals("12 345,68", LocaleFormat.number(12345.678, 0, 2))
        assertEquals("1 234 567,89", LocaleFormat.number(1234567.891, 0, 2))
        assertEquals("10 000", LocaleFormat.fixed(9999.5, 0))
        assertEquals("1 000 000", LocaleFormat.number(1e6, 0, 2))
        assertEquals("1 000 000,00", LocaleFormat.fixed(1e6, 2))
    }

    @Test fun roundingIsHalfEvenOnTheShortestText() = hu {
        assertEquals("2,68", LocaleFormat.number(2.675, 0, 2)) // DecimalFormat: 2,67 (binary value)
        assertEquals("0,12", LocaleFormat.number(0.125, 0, 2))
        assertEquals("3", LocaleFormat.fixed(2.675, 0))
        assertEquals("-0", LocaleFormat.number(-0.001, 0, 2)) // sign kept like ICU
        assertEquals("-3", LocaleFormat.number(-3.0, 0, 2))
        assertEquals("-3,00", LocaleFormat.fixed(-3.0, 2))
    }

    @Test fun enNumbers() = inLanguage("en") {
        assertEquals("1,234.5", LocaleFormat.number(1234.5, 0, 2))
        assertEquals("1,234,567.89", LocaleFormat.number(1234567.891, 0, 2))
        assertEquals("21.12", LocaleFormat.number(21.123456, 0, 2))
    }

    @Test fun relativeHu() = hu {
        fun r(secs: Long) = LocaleFormat.relative(pinnedNow.plusSeconds(secs), pinnedNow)
        assertEquals("most", r(0))
        assertEquals("1 másodperccel ezelőtt", r(-1))
        assertEquals("1 perccel ezelőtt", r(-90))
        assertEquals("5 perccel ezelőtt", r(-300))
        assertEquals("59 perccel ezelőtt", r(-3599))
        assertEquals("1 órával ezelőtt", r(-3600))
        assertEquals("22 órával ezelőtt", r(-80000))
        assertEquals("tegnap", r(-86400))
        assertEquals("tegnapelőtt", r(-172800))
        assertEquals("3 nappal ezelőtt", r(-259200))
        assertEquals("előző hét", r(-604800))
        assertEquals("2 héttel ezelőtt", r(-1209600))
        assertEquals("előző hónap", r(-2592000))
        assertEquals("előző hónap", r(-5184000))
        assertEquals("előző év", r(-31536000))
        assertEquals("2 évvel ezelőtt", r(-63072000))
        assertEquals("30 másodperc múlva", r(30))
        assertEquals("5 perc múlva", r(300))
        assertEquals("1 óra múlva", r(3600))
        assertEquals("holnap", r(86400))
        assertEquals("holnapután", r(172800))
        assertEquals("következő hét", r(604800))
        assertEquals("4 hét múlva", r(2592000)) // 30 days from 1 Dec: not yet a month
        assertEquals("következő év", r(31536000))
        assertEquals("most", LocaleFormat.relative(pinnedNow.plusMillis(400), pinnedNow))
        assertEquals("most", LocaleFormat.relative(pinnedNow.minusMillis(600), pinnedNow))
    }

    @Test fun relativeEn() = inLanguage("en") {
        fun r(secs: Long) = LocaleFormat.relative(pinnedNow.plusSeconds(secs), pinnedNow)
        assertEquals("now", r(0))
        assertEquals("1 second ago", r(-1))
        assertEquals("5 minutes ago", r(-300))
        assertEquals("1 hour ago", r(-3600))
        assertEquals("yesterday", r(-86400))
        assertEquals("2 days ago", r(-172800))
        assertEquals("last week", r(-604800))
        assertEquals("last month", r(-2592000))
        assertEquals("last year", r(-31536000))
        assertEquals("in 30 seconds", r(30))
        assertEquals("tomorrow", r(86400))
        assertEquals("in 2 days", r(172800))
        assertEquals("in 4 weeks", r(2592000))
        assertEquals("in 2 months", r(75L * 86400))
    }

    @Test fun iso8601LikeFoundation() {
        assertEquals(Instant.parse("2026-12-01T09:36:00Z"), Iso8601.parse("2026-12-01T09:36:00Z"))
        assertEquals(Instant.parse("2026-12-01T08:36:00Z"), Iso8601.parse("2026-12-01T09:36:00+01:00"))
        assertEquals(Instant.parse("2026-12-01T08:36:00Z"), Iso8601.parse("2026-12-01T09:36:00+0100"))
        assertNull(Iso8601.parse("2026-12-01T09:36:00.123Z")) // no fractional seconds, like ISO8601DateFormatter's default
        assertNull(Iso8601.parse("2026-12-01T09:36:00")) // no zone
        assertNull(Iso8601.parse("2026-12-01"))
        assertEquals(Instant.parse("2026-12-02T00:00:00Z"), Iso8601.parse("2026-12-01T24:00:00Z"))
    }
}
