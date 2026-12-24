package com.istvanmakary.homatic.core.cards

import com.istvanmakary.homatic.core.charts.ChartColors
import com.istvanmakary.homatic.core.charts.EntityRef
import com.istvanmakary.homatic.core.charts.entityList
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.support.entity
import com.istvanmakary.homatic.core.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

/**
 * Port of iOS `CardHelpersTests.swift`. `DialTests` live in `charts/DialTest` (the dial math is in `charts`).
 * Not ported: nothing but the SwiftUI side (the tests are all logic).
 */
class CardConfigTest {
    @Test fun entityListAcceptsStringsAndObjects() {
        val l = entityList(json(listOf("light.a", mapOf("entity" to "light.b", "name" to "B"), mapOf("type" to "divider"))))
        assertEquals(listOf("light.a", "light.b"), l.map { it.id })
        assertEquals(listOf(null, "B"), l.map { it.name })
        assertTrue(entityList(null).isEmpty())
        assertEquals(listOf(EntityRef("light.a", null)), entityList(json(listOf("light.a"))))
    }

    @Test fun tileFeatures() {
        val cfg = json(mapOf("entity" to "light.l", "features" to listOf(mapOf("type" to "light-brightness"), mapOf("type" to "unsupported-thing"))))
        assertEquals(listOf("light-brightness"), TileFeatures.list(cfg).mapNotNull { it["type"].string })
        val mushroom = json(mapOf("entity" to "light.l", "show_brightness_control" to true))
        assertEquals(listOf("light-brightness"), TileFeatures.list(mushroom).mapNotNull { it["type"].string })
        assertTrue(TileFeatures.list(json(mapOf("entity" to "switch.s", "show_brightness_control" to true))).isEmpty())
        val player = json(mapOf("entity" to "media_player.m", "show_volume_control" to true))
        assertEquals(1, TileFeatures.list(player, entity("media_player.m", "playing")).size)
        assertTrue(TileFeatures.list(player, entity("media_player.m", "off")).isEmpty())
        assertTrue(TileFeatures.list(player, entity("media_player.m", "standby")).isEmpty())
    }

    @Test fun pluginFeaturesNeedAPlugin() {
        val cfg = json(mapOf("features" to listOf(mapOf("type" to "custom:my-feature"))))
        assertTrue(TileFeatures.list(cfg).isEmpty())
        assertEquals(1, TileFeatures.list(cfg, pluginFeature = { it == "custom:my-feature" }).size)
    }
}

class SliderSpecTest {
    @Test fun readsTheEntity() {
        val light = SliderSpec.of(jsonOf("type" to "light-brightness"))!!
        assertEquals(0.2, light.read(entity("light.l", "on", mapOf("brightness" to 51))))
        assertEquals(1.0, light.read(entity("light.l", "on"))) // on without brightness = full
        assertEquals(0.0, light.read(entity("light.l", "off", mapOf("brightness" to 51))))
        assertTrue(light.live && light.step == 0.05)
        val vol = SliderSpec.of(jsonOf("type" to "media-player-volume-slider"))!!
        assertEquals(0.4, vol.read(entity("media_player.m", "on", mapOf("volume_level" to 0.4))))
        val cover = SliderSpec.of(jsonOf("type" to "cover-position"))!!
        assertEquals(0.3, cover.read(entity("cover.c", "open", mapOf("current_position" to 30))))
        assertFalse(cover.live) // the motor must not stop-start while dragging
        assertNull(SliderSpec.of(jsonOf("type" to "nope")))
    }

    @Test fun writesTheRightService() {
        val light = SliderSpec.of(jsonOf("type" to "light-brightness"))!!
        val l = entity("light.l", "on", mapOf("brightness" to 255))
        val calls = listOf(
            light.write(l, 0.426), light.write(l, 0.004), light.write(l, 0.011),
            SliderSpec.of(jsonOf("type" to "media-player-volume-slider"))!!.write(entity("media_player.m", "playing"), 0.333),
            SliderSpec.of(jsonOf("type" to "cover-position"))!!.write(entity("cover.c", "open"), 0.25),
        ).map { it.line() }
        assertEquals(listOf("light.turn_on light.l brightness_pct=43", "light.turn_off light.l",
            "light.turn_on light.l brightness_pct=1", "media_player.volume_set media_player.m volume_level=0.33",
            "cover.set_cover_position cover.c position=25"), calls)
    }
}

class SliderModelTest {
    private fun test(block: suspend CoroutineScope.(SliderModel) -> Unit) = runBlocking {
        val m = SliderModel(this)
        block(m)
        coroutineContext.cancelChildren() // the 4 s / 3 s timers
    }

    @Test fun localValueIsClampedAndWins() = test { m ->
        assertEquals(0.3, m.value(0.3))
        m.set(1.4)
        assertEquals(1.0, m.value(0.3))
        m.set(-1.0)
        assertEquals(0.0, m.value(0.3))
    }

    @Test fun commitSendsTheLatestValueOnce() = test { m ->
        val sent = mutableListOf<Double>()
        m.set(0.2)
        m.commit(after = 0.05) { sent.add(it) }
        m.set(0.4)
        m.commit(after = 0.05) { sent.add(it) } // debounced: replaces the first
        delay(250)
        assertEquals(listOf(0.4), sent)
        assertEquals(0.4, m.local) // held until HA reports it
    }

    @Test fun entityChangeDropsTheLocalValueOnlyWhenIdle() = test { m ->
        m.set(0.5)
        m.entityChanged()
        assertEquals(0.5, m.local) // not sent yet
        m.adjusting = true
        m.entityChanged()
        assertEquals(0.5, m.local)
    }

    @Test fun entityChangeAfterSendClears() = test { m ->
        m.set(0.5)
        m.commit { }
        delay(50)
        m.entityChanged()
        assertNull(m.local)
    }

    @Test fun liveSendIsThrottledAndSkipsRepeats() = test { m ->
        val sent = mutableListOf<Double>()
        m.adjusting = true
        m.set(0.1)
        m.sendLive(every = 0.05) { sent.add(it) }
        m.set(0.2)
        m.sendLive(every = 0.05) { sent.add(it) } // a send is already scheduled: ignored
        delay(200)
        assertEquals(listOf(0.2), sent)
        m.sendLive(every = 0.05) { sent.add(it) } // same value: not sent again
        delay(150)
        assertEquals(listOf(0.2), sent)
        m.adjusting = false
        m.set(0.3)
        m.sendLive(every = 0.05) { sent.add(it) } // not dragging any more
        delay(150)
        assertEquals(listOf(0.2), sent)
    }

    @Test fun steppers() = test { m ->
        m.showSteppers()
        assertTrue(m.steppers)
        m.hideSteppers()
        assertFalse(m.steppers)
    }
}

class ListCardTest {
    private val zone = ZoneId.of("Europe/Budapest")

    @Test fun calendarDates() {
        val timed = CalendarDates.parse("2026-12-08T07:00:00+01:00", zone)
        assertTrue(timed?.first == Instant.parse("2026-12-08T06:00:00Z") && timed?.second == false)
        val allDay = CalendarDates.parse("2026-12-08", zone)
        assertEquals(true, allDay?.second)
        assertEquals(Instant.parse("2026-12-07T23:00:00Z"), allDay!!.first) // 2026-12-08 00:00 local
        assertNull(CalendarDates.parse("holnap", zone))
    }

    @Test fun todoDue() {
        assertEquals(TodoDue.Raw("valamikor"), TodoDue.parse("valamikor", zone))
        assertEquals(TodoDue.Day(Instant.parse("2026-12-23T23:00:00Z")), TodoDue.parse("2026-12-24", zone))
        assertEquals(TodoDue.DateTime(Instant.parse("2026-12-24T18:00:00Z")), TodoDue.parse("2026-12-24T18:00:00Z", zone))
    }
}

class EntityFilterTest {
    private fun cond(vararg p: Pair<String, Any?>) = jsonOf(*p)

    @Test fun conditions() {
        val t = entity("sensor.t", "21")
        assertTrue(EntityFilter.condition(cond("condition" to "numeric_state", "above" to 20, "below" to 22), t))
        assertFalse(EntityFilter.condition(cond("condition" to "numeric_state", "above" to 21), t))
        assertFalse(EntityFilter.condition(cond("condition" to "numeric_state", "below" to 21), t))
        assertFalse(EntityFilter.condition(cond("condition" to "numeric_state", "above" to 0), entity("light.l", "on")))
        val l = entity("light.l", "on")
        assertTrue(EntityFilter.condition(cond("condition" to "state", "state" to "on"), l))
        assertTrue(EntityFilter.condition(cond("state" to listOf("off", "on")), l))
        assertFalse(EntityFilter.condition(cond("state_not" to "on"), l))
        assertTrue(EntityFilter.condition(cond(), l))
    }

    @Test fun legacyFilters() {
        val l = entity("light.l", "on", mapOf("brightness" to 100, "mode" to "auto"))
        assertTrue(EntityFilter.legacy(json("on"), l))
        assertFalse(EntityFilter.legacy(json("off"), l))
        assertTrue(EntityFilter.legacy(cond("attribute" to "brightness", "value" to 50, "operator" to ">"), l))
        assertFalse(EntityFilter.legacy(cond("attribute" to "brightness", "value" to 100, "operator" to "<"), l))
        assertTrue(EntityFilter.legacy(cond("attribute" to "brightness", "value" to 100, "operator" to "<="), l))
        assertTrue(EntityFilter.legacy(cond("attribute" to "brightness", "value" to 99, "operator" to "!="), l))
        assertTrue(EntityFilter.legacy(cond("value" to "o.", "operator" to "regex"), l))
        assertFalse(EntityFilter.legacy(cond("value" to "(", "operator" to "regex"), l)) // invalid regex: no match
        assertTrue(EntityFilter.legacy(cond("value" to listOf("off", "on"), "operator" to "in"), l))
        assertTrue(EntityFilter.legacy(cond("value" to listOf("off"), "operator" to "not in"), l))
        assertTrue(EntityFilter.legacy(cond("attribute" to "mode", "value" to "auto"), l))
        assertTrue(EntityFilter.legacy(cond("attribute" to "mode", "value" to "eco", "operator" to "!="), l))
    }
}

class InfoCardTest {
    @Test fun cssColors() {
        assertEquals(ChartColors.hex(0xFF9800), ChartColors.cssColor("#ff9800"))
        assertEquals(ChartColors.RED, ChartColors.cssColor("red"))
        assertNull(ChartColors.cssColor("var(--accent-color)"))
    }

    @Test fun alarmPanel() {
        assertEquals(tr("Arm home"), AlarmPanel.label("arm_home"))
        assertEquals("Arm something", AlarmPanel.label("arm_something"))
        assertEquals(ChartColors.GREEN, AlarmPanel.color("disarmed"))
        assertEquals(ChartColors.RED, AlarmPanel.color("armed_away"))
        assertEquals(ChartColors.ORANGE, AlarmPanel.color("pending"))
        assertNull(AlarmPanel.color("unknown"))
        assertEquals("moon.fill", AlarmPanel.symbol("armed_night"))
        assertEquals("lock.shield.fill", AlarmPanel.symbol("armed_away"))
        assertNotNull(AlarmPanel.symbol("x"))
    }
}
