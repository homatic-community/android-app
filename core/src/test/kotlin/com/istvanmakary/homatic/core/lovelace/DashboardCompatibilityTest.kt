package com.istvanmakary.homatic.core.lovelace

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.lovelace.DashboardCompatibility.Report
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DashboardCompatibilityTest {
    /** The types the tests use that the app renders natively (a subset of iOS `CardSupport.nativeTypes`). */
    private val native = setOf(
        "tile", "entities", "gauge", "button", "markdown", "heading", "custom:bubble-card", "vertical-stack", "horizontal-stack",
        "masonry", "grid", "conditional", "custom:layout-card",
    )

    private fun report(config: JSON) = DashboardCompatibility.report(config, native)
    private fun card(t: String) = jsonOf("type" to t)

    @Test fun telemetryParamsAreBucketsAndPublicNamesOnly() {
        val views = listOf(jsonOf("type" to "sections"), jsonOf(), jsonOf("type" to "sections"))
        val r = Report(total = 25, unsupported = mapOf("custom:kovacs-garazs-card" to 5), plugins = mapOf("custom:a" to 2), viaPlugin = mapOf("custom:b" to 1),
            incompatible = setOf("custom:kovacs-garazs-card"))
        assertEquals(
            mapOf("views" to "3", "layouts" to "masonry,sections", "strategy" to "none", "cards" to "10-99", "coverage" to "80",
                "plugins" to "2", "viaPlugin" to "1"),
            r.loadedParams(views, null),
        )
        assertEquals("map", r.loadedParams(views, "map")["strategy"])
        assertEquals(mapOf("cardType" to "custom:(other)", "status" to "incompatible"), r.unsupportedParams("custom:kovacs-garazs-card"))
        assertEquals(mapOf("cardType" to "distribution", "status" to "none"), r.unsupportedParams("distribution"))
    }

    @Test fun countsLeafCardsInsideContainers() {
        val config = jsonOf("views" to listOf(jsonOf("cards" to listOf(
            card("tile"),
            jsonOf("type" to "vertical-stack", "cards" to listOf(
                card("entities"),
                jsonOf("type" to "horizontal-stack", "cards" to listOf(card("custom:foo-card"), card("gauge"))),
            )),
            jsonOf("type" to "conditional", "card" to card("custom:foo-card")),
            jsonOf("type" to "custom:layout-card", "cards" to listOf(jsonOf("type" to "grid", "cards" to listOf(card("button"))))),
        ))))
        val r = report(config)
        assertEquals(6, r.total)
        assertEquals(mapOf("custom:foo-card" to 2), r.unsupported)
        assertEquals(4, r.supported)
        assertEquals(66, r.percent)
        assertEquals("foo-card ×2", r.unsupportedText)
    }

    @Test fun sectionsHeadersAndPopups() {
        val config = jsonOf("views" to listOf(jsonOf(
            "type" to "sections", "header" to jsonOf("card" to card("markdown")),
            "sections" to listOf(
                jsonOf("cards" to listOf(card("heading"), jsonOf("type" to "custom:bubble-card", "card_type" to "pop-up"), card("custom:bubble-card"))),
                jsonOf("cards" to listOf(card("custom:bar-card"), card("custom:aaa-card"))),
            ),
        )))
        val r = report(config)
        assertEquals(5, r.total)
        assertEquals(mapOf("custom:bar-card" to 1, "custom:aaa-card" to 1), r.unsupported)
        assertEquals("aaa-card, bar-card", r.unsupportedText)
    }

    @Test fun emptyAndFullDashboards() {
        assertEquals(Report(), report(jsonOf("strategy" to jsonOf("type" to "original-states"))))
        assertEquals(100, Report().percent)
        assertEquals(95, Report(total = 44, unsupported = mapOf("x" to 2)).percent)
        assertEquals(99, Report(total = 200, unsupported = mapOf("x" to 1)).percent)
    }

    @Test fun everyNativeTypeIsSupported() {
        for (t in native - DashboardCompatibility.containers) {
            val r = report(jsonOf("views" to listOf(jsonOf("cards" to listOf(card(t))))))
            assertTrue(r.unsupported.isEmpty(), t)
        }
    }

    @Test fun pluginStatuses() {
        val config = jsonOf("views" to listOf(jsonOf("cards" to listOf(
            card("custom:a"), card("custom:a"), card("custom:b"), card("custom:c"), card("custom:d"), card("custom:e"), card("tile"),
        ))))
        val r = DashboardCompatibility.report(config, native) {
            when (it) {
                "custom:a" -> DashboardCompatibility.CardStatus.Installed
                "custom:b" -> DashboardCompatibility.CardStatus.Available
                "custom:c" -> DashboardCompatibility.CardStatus.Incompatible
                "custom:d" -> DashboardCompatibility.CardStatus.Blocked
                else -> DashboardCompatibility.CardStatus.Unsupported
            }
        }
        assertEquals(mapOf("custom:a" to 2), r.plugins)
        assertEquals(mapOf("custom:b" to 1), r.viaPlugin)
        assertEquals(mapOf("custom:c" to 1, "custom:d" to 1, "custom:e" to 1), r.unsupported)
        assertEquals(setOf("custom:c"), r.incompatible)
        assertEquals("b", r.viaPluginText)
        assertEquals(7, r.total)
    }
}
