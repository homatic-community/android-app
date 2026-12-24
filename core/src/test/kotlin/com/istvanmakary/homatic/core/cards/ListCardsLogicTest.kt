package com.istvanmakary.homatic.core.cards

import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.support.entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class ListCardsLogicTest {
    private val zone = ZoneId.of("Europe/Budapest")
    private val hu = Locale.forLanguageTag("hu")
    private val en = Locale.ENGLISH

    @Test fun dateTexts() {
        assertEquals("dec. 2.", ListDateText.monthDay(LocalDate.of(2026, 12, 2), hu))
        assertEquals("december 3., csütörtök", ListDateText.weekdayMonthDay(LocalDate.of(2026, 12, 3), hu))
        assertEquals("Thursday, December 3", ListDateText.weekdayMonthDay(LocalDate.of(2026, 12, 3), en))
        assertEquals("dec. 2.", ListDateText.due("2026-12-02", zone, hu))
        assertEquals("sometime", ListDateText.due("sometime", zone, hu))
        assertEquals("dec. 2., 10:00", ListDateText.due("2026-12-02T10:00:00+01:00", zone, hu))
    }

    @Test fun todoSplitAndData() {
        val items = listOf(jsonOf("uid" to "1", "status" to "needs_action"), jsonOf("uid" to "2", "status" to "completed"))
        val (open, done) = TodoLogic.split(items)
        assertEquals(1, open.size)
        assertEquals("2", done[0]["uid"].string)
        assertEquals("todo.shopping_list", TodoLogic.entityID(jsonOf("type" to "shopping-list")))
        assertNull(TodoLogic.addData("   "))
        assertEquals("milk", TodoLogic.addData(" milk ")!!["item"].string)
        assertEquals("completed", TodoLogic.toggleData("1", false)["status"].string)
        assertEquals("needs_action", TodoLogic.toggleData("1", true)["status"].string)
    }

    @Test fun calendarEventsGroupedByDay() {
        val resp = json(mapOf("calendar.a" to mapOf("events" to listOf(
            mapOf("summary" to "B", "start" to "2026-12-02T07:00:00+01:00", "end" to "2026-12-02T07:30:00+01:00"),
            mapOf("summary" to "A", "start" to "2026-12-01T18:00:00+01:00", "end" to "2026-12-01T19:30:00+01:00", "location" to "Hall"),
            mapOf("summary" to "Day", "start" to "2026-12-02", "end" to "2026-12-03"),
            mapOf("summary" to "bad", "start" to "x", "end" to "y"),
        ))))
        val ev = CalendarLogic.events("calendar.a", resp, zone)
        assertEquals(3, ev.size)
        val days = CalendarLogic.byDay(ev, zone)
        assertEquals(listOf(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2)), days.map { it.first })
        assertEquals(listOf("Day", "B"), days[1].second.map { it.summary })
        assertEquals("18:00 – 19:30 · Hall", CalendarLogic.timeText(days[0].second[0], zone, hu))
        assertEquals(true, days[1].second[0].allDay)
    }

    @Test fun calendarWindow() {
        val (s, e) = CalendarLogic.window(jsonOf("days_to_show" to 2), Instant.parse("2026-12-01T09:41:00Z"), zone)
        assertEquals(Instant.parse("2026-11-30T23:00:00Z"), s)
        assertEquals(Instant.parse("2026-12-02T23:00:00Z"), e)
        assertEquals(0, CalendarLogic.colorIndex("x", listOf("a")))
        assertEquals(1, CalendarLogic.colorIndex("b", listOf("a", "b")))
    }

    @Test fun areaMembers() {
        val reg = listOf(
            jsonOf("ei" to "light.a", "ai" to "k"), jsonOf("ei" to "light.b", "di" to "d1"),
            jsonOf("ei" to "light.c", "di" to "d1", "ai" to "other"), jsonOf("ei" to "light.d", "ai" to "k", "hb" to true),
        )
        val devices = listOf(jsonOf("id" to "d1", "area_id" to "k"))
        assertEquals(listOf("light.a", "light.b"), AreaLogic.memberIDs("k", reg, devices))
    }

    @Test fun areaSummaryAndGroups() {
        val es = listOf(
            entity("sensor.t1", "21", mapOf("device_class" to "temperature")), entity("sensor.t2", "22", mapOf("device_class" to "temperature")),
            entity("sensor.h", "48", mapOf("device_class" to "humidity")), entity("light.l", "on"),
            entity("binary_sensor.m", "on", mapOf("device_class" to "motion")), entity("binary_sensor.x", "on", mapOf("device_class" to "battery")),
        )
        assertEquals(21.5, AreaLogic.temperature(es))
        assertEquals(listOf("light.l"), AreaLogic.toggles(es).map { it.id })
        assertEquals(listOf("binary_sensor.m"), AreaLogic.alerts(es).map { it.id })
        assertNull(AreaLogic.summary(null, null))
        assertEquals("48 %", AreaLogic.summary(null, 48.0))
        val nav = AreaLogic.actionConfig(jsonOf("area" to "k", "navigation_path" to "/x"))
        assertEquals("navigate", nav["tap_action"]["action"].string)
    }

    @Test fun templateHelpers() {
        assertEquals(false, TemplateLogic.isTemplate("Nappali"))
        assertEquals(true, TemplateLogic.isTemplate("{{ 1 }}"))
        assertEquals(emptyMap<String, Any>(), TemplateLogic.variables(null))
        assertEquals("light.a", TemplateLogic.variables("light.a")["config"]["entity"].string)
    }

    @Test fun autoEntitiesItems() {
        val tiles = jsonOf("type" to "custom:auto-entities")
        val fromText = TemplateLogic.autoEntitiesItems(tiles, json("light.a, light.b, junk"))
        assertEquals(listOf("light.a", "light.b"), fromText.map { it["entity"].string })
        assertEquals("tile", fromText[0]["type"].string)
        val fromJson = TemplateLogic.autoEntitiesItems(tiles, json("[\"light.c\"]"))
        assertEquals(listOf("light.c"), fromJson.map { it["entity"].string })
        val fromArray = TemplateLogic.autoEntitiesItems(tiles, json(listOf(mapOf("entity" to "light.d", "name" to "D"), mapOf("type" to "button"))))
        assertEquals("D", fromArray[0]["name"].string)
        assertEquals("button", fromArray[1]["type"].string)
        val wrapped = jsonOf("card" to mapOf("type" to "entities", "title" to "T"))
        val items = TemplateLogic.autoEntitiesItems(wrapped, json(listOf("light.e")))
        assertEquals("light.e", items[0].string)
        val w = TemplateLogic.wrapperConfig(wrapped, items)!!
        assertEquals("T", w["title"].string)
        assertEquals(1, w["entities"].array!!.size)
        assertNull(TemplateLogic.wrapperConfig(tiles, items))
        assertEquals(0, TemplateLogic.autoEntitiesItems(tiles, null).size)
    }
}
