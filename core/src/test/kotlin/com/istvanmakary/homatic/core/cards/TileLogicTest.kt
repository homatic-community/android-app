package com.istvanmakary.homatic.core.cards

import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.support.entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TileLogicTest {
    @Test fun layoutFlags() {
        assertTrue(TileLogic.vertical(jsonOf("layout" to "vertical")))
        assertTrue(TileLogic.inline(jsonOf("features_position" to "inline")))
        assertFalse(TileLogic.inline(jsonOf("features_position" to "inline", "vertical" to true)))
        assertFalse(TileLogic.showsSecondary(jsonOf("hide_state" to true)))
        assertFalse(TileLogic.showsSecondary(jsonOf("secondary_info" to "none")))
        assertFalse(TileLogic.showsIcon(jsonOf("icon_type" to "none")))
    }

    @Test fun buttonIconSize() {
        assertEquals(26.0, TileLogic.buttonIconSize(jsonOf()), 0.0)
        assertEquals(28.0, TileLogic.buttonIconSize(jsonOf("icon_height" to "40px")), 1e-9)
        assertEquals(42.0, TileLogic.buttonIconSize(jsonOf("icon_height" to "60px")), 1e-9)
        assertEquals(60.0, TileLogic.buttonIconSize(jsonOf("icon_height" to "200px")), 0.0)
        assertEquals(26.0, TileLogic.buttonIconSize(jsonOf("icon_height" to "px")), 0.0)
    }

    @Test fun aspectRatio() {
        assertEquals(16.0 / 9, TileLogic.aspectRatio(null), 1e-9)
        assertEquals(1.0, TileLogic.aspectRatio("1:1"), 1e-9)
        assertEquals(16.0 / 9, TileLogic.aspectRatio("16x9"), 1e-9)
        assertEquals(2.0, TileLogic.aspectRatio("50%"), 1e-9)
        assertEquals(16.0 / 9, TileLogic.aspectRatio("wide"), 1e-9)
    }

    @Test fun secondaryStateContent() {
        val e = entity("sensor.t", "21.5", mapOf("battery" to 80, "unit_of_measurement" to "°C"))
        assertEquals("21.5 °C", TileLogic.secondary(jsonOf(), e).replace(' ', ' '))
        val c = TileLogic.secondary(jsonOf("state_content" to listOf("state", "battery")), e)
        assertTrue(c.contains(" · "))
    }

    @Test fun mediaAndGauge() {
        assertEquals("Song · Artist", TileLogic.mediaSubtitle(entity("media_player.m", "playing", mapOf("media_title" to "Song", "media_artist" to "Artist"))))
        assertTrue(TileLogic.mediaOn(entity("media_player.m", "paused")))
        assertFalse(TileLogic.mediaOn(entity("media_player.m", "standby")))
        assertEquals(0.5, TileLogic.gaugeFraction(20.0, 10.0, 30.0), 1e-9)
        assertEquals(1.0, TileLogic.gaugeFraction(50.0, 10.0, 30.0), 1e-9)
        assertEquals(0.0, TileLogic.gaugeFraction(10.0, 10.0, 10.0), 1e-9)
        assertEquals("43 %", TileLogic.percentText(0.426))
    }
}
