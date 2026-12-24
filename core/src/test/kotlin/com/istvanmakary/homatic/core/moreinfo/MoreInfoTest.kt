package com.istvanmakary.homatic.core.moreinfo

import com.istvanmakary.homatic.core.LogbookEntry
import com.istvanmakary.homatic.core.support.entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** The more-info sheet's decisions (iOS `MoreInfoSheet`, `EntityLogbook`): no iOS unit tests exist for them, these pin the Swift behaviour. */
class MoreInfoTest {
    private val utc = ZoneId.of("UTC")

    @Test fun historySectionByDomain() {
        assertEquals(MoreInfo.HistorySection.CLIMATE, MoreInfo.historySection(entity("climate.a", "heat")))
        assertEquals(MoreInfo.HistorySection.CLIMATE, MoreInfo.historySection(entity("humidifier.a")))
        assertEquals(MoreInfo.HistorySection.LINE, MoreInfo.historySection(entity("sensor.a", "1")))
        assertEquals(MoreInfo.HistorySection.STATISTICS_ONLY, MoreInfo.historySection(entity("light.a")))
        assertEquals(MoreInfo.HistorySection.NONE, MoreInfo.historySection(entity("camera.a")))
        assertEquals(MoreInfo.HistorySection.NONE, MoreInfo.historySection(entity("script.a")))
    }

    @Test fun logbookHiddenForNumericSensorsOnly() {
        assertFalse(MoreInfo.showsLogbook(entity("sensor.t", "21.5")))
        assertFalse(MoreInfo.showsLogbook(entity("sensor.t", "x", mapOf("unit_of_measurement" to "W"))))
        assertTrue(MoreInfo.showsLogbook(entity("sensor.s", "idle")))
        assertTrue(MoreInfo.showsLogbook(entity("light.l")))
    }

    @Test fun attributeRowsSkipHiddenAndSort() {
        val e = entity("fan.f", "on", mapOf("friendly_name" to "F", "zeta" to "z", "percentage_step" to 33.33, "supported_features" to 5, "options" to listOf("a")))
        assertEquals(listOf("Percentage step", "Zeta"), MoreInfo.attributeRows(e).map { it.first })
    }

    @Test fun positionNeedsBitFour() {
        assertTrue(MoreInfo.positionSupported(entity("cover.c", "open", mapOf("current_position" to 45, "supported_features" to 15))))
        assertFalse(MoreInfo.positionSupported(entity("cover.c", "open", mapOf("current_position" to 45, "supported_features" to 11))))
        assertFalse(MoreInfo.positionSupported(entity("cover.c", "open", mapOf("supported_features" to 15))))
    }

    @Test fun installOnlyWhenOnAndSupported() {
        assertTrue(MoreInfo.canInstall(entity("update.u", "on", mapOf("supported_features" to 29))))
        assertFalse(MoreInfo.canInstall(entity("update.u", "off", mapOf("supported_features" to 29))))
        assertFalse(MoreInfo.canInstall(entity("update.u", "on", mapOf("supported_features" to 28))))
    }

    @Test fun timerButtonsFollowState() {
        fun services(state: String) = MoreInfo.serviceItems(entity("timer.t", state))!!.map { it.service }
        assertEquals(listOf("pause", "cancel", "finish"), services("active"))
        assertEquals(listOf("start", "cancel"), services("paused"))
        assertEquals(listOf("start"), services("idle"))
        assertEquals(listOf("start", "pause", "return_to_base"), MoreInfo.serviceItems(entity("vacuum.v", "docked"))!!.map { it.service })
        assertNull(MoreInfo.serviceItems(entity("light.l")))
    }

    @Test fun targetStepperRangeAndText() {
        val climate = entity("climate.c", "cool", mapOf("temperature" to 24))
        val t = TargetSpec.of(climate)!!
        assertEquals(5.0, t.min)
        assertEquals(35.0, t.max)
        assertEquals(24.5, t.increased())
        assertEquals("24.0 °C", t.text(locale = java.util.Locale.ROOT))
        assertEquals(35.0, TargetSpec.of(climate, local = 34.8)!!.increased())
        val hum = TargetSpec.of(entity("humidifier.h", "on", mapOf("humidity" to 55, "min_humidity" to 30, "max_humidity" to 80)), "humidity")!!
        assertEquals("55 %", hum.text(locale = java.util.Locale.ROOT))
        assertEquals(30.0, TargetSpec.of(entity("humidifier.h", "on", mapOf("humidity" to 30, "min_humidity" to 30)), "humidity")!!.decreased())
        assertNull(TargetSpec.of(entity("climate.c", "off")))
    }

    @Test fun alarmModesByFeatures() {
        assertEquals(listOf("arm_home", "arm_away", "arm_night"), AlarmModes.available(entity("alarm_control_panel.a", "disarmed", mapOf("supported_features" to 7))))
        assertEquals(listOf("arm_home", "arm_away"), AlarmModes.available(entity("alarm_control_panel.a", "disarmed")))
        assertEquals(listOf("arm_vacation"), AlarmModes.available(entity("alarm_control_panel.a", "disarmed", mapOf("supported_features" to 32))))
        assertTrue(AlarmModes.available(entity("alarm_control_panel.a", "armed_away", mapOf("supported_features" to 7))).isEmpty())
        assertTrue(AlarmModes.armed("pending"))
        assertFalse(AlarmModes.armed("disarmed"))
    }

    @Test fun textValueNeverShowsPasswords() {
        val pw = entity("text.p", "secret", mapOf("mode" to "password", "max" to 4))
        assertEquals("", TextValue.initial(pw))
        assertEquals("abcd", TextValue.clamp("abcdef", pw))
        assertEquals("Watering", TextValue.initial(entity("text.t", "Watering")))
        assertEquals("", TextValue.initial(entity("text.t", "unknown")))
        assertEquals(255, TextValue.maxLength(entity("text.t", "x")))
    }

    @Test fun numberSpecDefaults() {
        assertEquals(NumberSpec(5.0, 0.0, 100.0, 1.0), NumberSpec.of(entity("input_number.n", "5")))
        assertEquals(NumberSpec(2.0, 2.0, 9.0, 0.5), NumberSpec.of(entity("number.n", "unknown", mapOf("min" to 2, "max" to 9, "step" to 0.5))))
        assertEquals(9.0, NumberSpec.of(entity("number.n", "8", mapOf("max" to 9))).clamp(12.0))
    }

    @Test fun brightnessPercentRounds() {
        assertEquals(50.0, Brightness.percent(entity("light.l", "on", mapOf("brightness" to 128))))
        assertEquals(0.0, Brightness.percent(entity("light.l", "off")))
        assertEquals(33.0, PercentSlider.step(33.33).let { Math.floor(it) })
        assertEquals(1.0, PercentSlider.step(0.2))
    }

    private fun entry(
        state: String? = "on", at: Long = 1_000, user: String? = null, type: String? = null, domain: String? = null,
        entityID: String? = null, name: String? = null, cs: String? = null, message: String? = null,
    ) = LogbookEntry(
        `when` = Instant.ofEpochSecond(at), entityID = "light.l", state = state, message = message, contextUserID = user,
        contextEventType = type, contextDomain = domain, contextService = null, contextEntityID = entityID, contextName = name, contextState = cs,
    )

    private fun cause(e: LogbookEntry) = EntityLogbook.cause(e, { if (it == "u1") "István" else null }, { "Name of $it" })

    @Test fun causeOrder() {
        assertEquals(EntityLogbook.Cause("István", EntityLogbook.CauseKind.PERSON), cause(entry(user = "u1", domain = "automation")))
        assertEquals("User", cause(entry(user = "gone")).text)
        assertEquals(EntityLogbook.Cause("Esti", EntityLogbook.CauseKind.AUTOMATION), cause(entry(domain = "automation", name = "Esti")))
        assertEquals("Automation", cause(entry(domain = "automation")).text)
        assertEquals(EntityLogbook.CauseKind.SCRIPT, cause(entry(entityID = "script.x")).kind)
        assertEquals("Name of script.x", cause(entry(entityID = "script.x")).text)
        assertEquals("Reggel", cause(entry(domain = "scheduler", name = "Scheduler -> Reggel")).text)
        assertEquals(EntityLogbook.Cause("Home Assistant", EntityLogbook.CauseKind.SERVICE), cause(entry(type = "call_service")))
        assertEquals(EntityLogbook.Cause("Name of light.g", EntityLogbook.CauseKind.LINK), cause(entry(entityID = "light.g", cs = "on")))
        assertEquals(EntityLogbook.CauseKind.DEVICE, cause(entry(name = "Shelly")).kind)
        assertEquals(EntityLogbook.CauseKind.MANUAL, cause(entry()).kind)
    }

    @Test fun whatIsStateOrHumanizedMessage() {
        val l = entity("light.l", "on")
        assertEquals(com.istvanmakary.homatic.core.format.Format.stateText(l, "on"), EntityLogbook.what(l, entry(state = "on")))
        assertEquals("Turned on triggered", EntityLogbook.what(l, entry(state = null, message = "turned_on triggered")))
        assertEquals("off", EntityLogbook.pastEntity(l, entry(state = "off")).state)
    }

    @Test fun daysGroupNewestFirstAndPage() {
        val day = 86_400L
        val entries = (0 until 5).map { entry(at = 10 * day - it * 30_000L) }
        val shown = EntityLogbook.days(entries, 3, utc)
        assertEquals(listOf(3), shown.map { it.entries.size }.let { listOf(it.sum()) })
        assertTrue(shown.zipWithNext().all { (a, b) -> a.day > b.day })
        assertTrue(EntityLogbook.hasMore(entries, 3))
        assertFalse(EntityLogbook.hasMore(entries, 5))
        val now = Instant.parse("2026-12-01T09:41:00Z")
        assertEquals(EntityLogbook.DayTitle.TODAY, EntityLogbook.dayTitle(Instant.parse("2026-12-01T00:00:00Z"), now, utc))
        assertEquals(EntityLogbook.DayTitle.YESTERDAY, EntityLogbook.dayTitle(Instant.parse("2026-11-30T00:00:00Z"), now, utc))
        assertEquals(EntityLogbook.DayTitle.DATE, EntityLogbook.dayTitle(Instant.parse("2026-11-29T00:00:00Z"), now, utc))
    }

    @Test fun dateTimePartsParseAndCall() {
        val today = LocalDate.of(2026, 12, 1)
        val date = entity("date.d", "2026-01-01")
        assertEquals(LocalDateTime.of(2026, 1, 1, 0, 0), DateTimeValue.parse(date, today, utc))
        val time = entity("time.t", "08:25:00")
        assertEquals(LocalDateTime.of(2026, 12, 1, 8, 25), DateTimeValue.parse(time, today, utc))
        val both = entity("input_datetime.b", "2026-12-02 06:30:00", mapOf("has_date" to true, "has_time" to true))
        assertEquals(DateTimeValue.Parts(true, true), DateTimeValue.parts(both))
        assertEquals(LocalDateTime.of(2026, 12, 2, 6, 30), DateTimeValue.parse(both, today, utc))
        assertEquals(DateTimeValue.Parts(true, false), DateTimeValue.parts(entity("input_datetime.d", "2026-01-01")))
        assertNull(DateTimeValue.parse(entity("time.t", "unknown"), today, utc))
        val picked = LocalDateTime.of(2026, 12, 2, 7, 5, 9)
        assertEquals("time", DateTimeValue.call(time, picked, utc).third.keys.single())
        val call = DateTimeValue.call(both, picked, utc)
        assertEquals("input_datetime" to "set_datetime", call.first to call.second)
        assertEquals("2026-12-02 07:05:09", (call.third["datetime"] as kotlinx.serialization.json.JsonPrimitive).content)
        val dt = DateTimeValue.call(entity("datetime.x", "2026-12-02T05:30:00+00:00"), picked, utc)
        assertEquals("2026-12-02T07:05:09Z", (dt.third["datetime"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertEquals(LocalDateTime.of(2026, 12, 2, 5, 30), DateTimeValue.parse(entity("datetime.x", "2026-12-02T05:30:00+00:00"), today, utc))
    }
}
