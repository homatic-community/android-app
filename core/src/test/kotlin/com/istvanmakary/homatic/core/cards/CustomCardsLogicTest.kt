package com.istvanmakary.homatic.core.cards

import com.istvanmakary.homatic.core.charts.ChartColors
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.support.entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class CustomCardsLogicTest {
    @Test fun jsTemplatesAreSkipped() {
        assertNull(CustomCardsLogic.text(json("[[[ return entity.state ]]]")))
        assertEquals("Zárva", CustomCardsLogic.text(json("Zárva")))
        assertNull(CustomCardsLogic.text(null))
    }

    @Test fun firstMatchingStateOverrideWins() {
        val config = jsonOf(
            "state" to listOf(
                jsonOf("value" to "locked", "name" to "Zárva"),
                jsonOf("value" to "unlocked", "name" to "Nyitva"),
                jsonOf("operator" to "default", "name" to "?"),
            ),
        )
        assertEquals("Nyitva", CustomCardsLogic.stateOverride(config, entity("lock.a", "unlocked"))["name"].string)
        assertEquals("?", CustomCardsLogic.stateOverride(config, entity("lock.a", "jammed"))["name"].string)
        assertNull(CustomCardsLogic.stateOverride(jsonOf("state" to listOf(jsonOf("value" to "on"))), entity("light.a", "off")))
    }

    @Test fun colorTypeCard() {
        assertEquals(true, CustomCardsLogic.tintsCardSurface(jsonOf("color_type" to "label-card")))
        assertEquals(false, CustomCardsLogic.tintsCardSurface(jsonOf("color_type" to "icon")))
    }

    @Test fun layoutKinds() {
        fun l(type: String?, cols: String? = null) =
            CustomCardsLogic.layout(jsonOf("layout_type" to type, "layout" to cols?.let { jsonOf("grid-template-columns" to it) }))
        assertEquals(CustomCardsLogic.Layout.Horizontal, l("custom:horizontal-layout"))
        assertEquals(CustomCardsLogic.Layout.Grid, l("custom:grid-layout", "1fr 1fr"))
        assertEquals(CustomCardsLogic.Layout.Vertical, l("custom:grid-layout", "1fr"))
        assertEquals(CustomCardsLogic.Layout.Vertical, l("custom:grid-layout"))
        assertEquals(CustomCardsLogic.Layout.Vertical, l(null))
    }

    @Test fun gridColumns() {
        fun c(t: String) = CustomCardsLogic.gridColumns(jsonOf("layout" to jsonOf("grid-template-columns" to t)))
        assertEquals(3, c("repeat(3, 1fr)"))
        assertEquals(2, c("1fr 1fr"))
        assertEquals(3, c("100px  1fr 2fr"))
    }

    @Test fun miniGraphColors() {
        val config = jsonOf(
            "line_color" to "red",
            "entities" to listOf(jsonOf("entity" to "sensor.a"), jsonOf("entity" to "sensor.b", "color" to "#2196f3"), "sensor.c"),
        )
        val c = CustomCardsLogic.miniGraphColors(config, 3)
        assertEquals(ChartColors.cssColor("red"), c[0])
        assertEquals(ChartColors.cssColor("#2196f3"), c[1])
        assertEquals(c[0], c[2])
        assertEquals(ChartColors.paletteColor(1), CustomCardsLogic.miniGraphColors(jsonOf(), 2)[1])
    }

    @Test fun miniGraphShowFlags() {
        assertEquals(true, CustomCardsLogic.showsGraph(jsonOf()))
        assertEquals(false, CustomCardsLogic.showsGraph(jsonOf("show" to jsonOf("graph" to false))))
        assertEquals(false, CustomCardsLogic.showsGraph(jsonOf("show" to jsonOf("graph" to "false"))))
        assertEquals(false, CustomCardsLogic.shows(jsonOf("show" to jsonOf("legend" to false)), "legend"))
        assertEquals(true, CustomCardsLogic.shows(jsonOf(), "legend"))
    }
}
