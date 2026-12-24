package com.istvanmakary.homatic.core.lovelace

import com.istvanmakary.homatic.core.DashboardInfo
import com.istvanmakary.homatic.core.DashboardOrder
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.EntityService
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.displayString
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.support.ParityVectors
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Runs `fixtures/parity/{visibility,actions,dashboard}.json`: the iOS test cases, shared with `ParityLovelaceTests.swift`. */
class ParityLovelaceTest {
    private fun run(area: String, eval: (ParityVectors.Case) -> Any?) {
        val v = ParityVectors.load(area)
        assertTrue(v.cases.isNotEmpty(), "$area has no cases")
        val failures = v.cases.mapNotNull { c ->
            val actual = json(c.run { eval(c) })
            if (ParityVectors.equal(actual, c.expected, c.tolerance)) null else "${c.name} [${c.fn}]: expected ${c.expected}, got $actual"
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test fun visibility() = run("visibility") { c ->
        val lookup = { id: String -> c.entities[id] }
        val width = c.input["width"].double ?: 400.0
        when (c.fn) {
            "check" -> Visibility.check(c.input["c"]!!, width, lookup)
            "isVisible" -> Visibility.isVisible(c.input["conditions"], width, lookup)
            "isShown" -> Visibility.isShown(c.input["card"]!!, width, lookup)
            "mediaQuery" -> Visibility.mediaQuery(c.input["query"].string ?: "", width)
            else -> error("unknown fn ${c.fn}")
        }
    }

    @Test fun actions() = run("actions") { c ->
        when (c.fn) {
            "sourceKey" -> Actions.sourceKey(c.input["config"]!!, c.input["entityID"].string)
            "sameKey" -> Actions.sourceKey(c.input["a"]!!, null) == Actions.sourceKey(c.input["b"]!!, null)
            "isToggleable" -> Actions.isToggleable(c.input["domain"].string!!)
            "indexPopups" -> Actions.indexPopups(c.input["config"]!!).keys.sorted()
            "resolve" -> resolve(c)
            else -> error("unknown fn ${c.fn}")
        }
    }

    /** Resolves the action and "performs" it on the context's entities: the effects iOS's mock store + dashboard context show. */
    private fun resolve(c: ParityVectors.Case): Map<String, Any?> {
        val i = c.input
        val r = Actions.resolve(i["action"]?.takeIf { it !is kotlinx.serialization.json.JsonNull }, i["defaultAction"].string ?: "none",
            i["entityID"].string, i["icon"].string) { c.entities[it] }
        val confirmed = r.confirmation == null || i["confirm"].bool == true
        var moreInfo: Actions.Plan.MoreInfo? = null
        var popup: String? = null
        var navigate: String? = null
        val calls = mutableListOf<String>()
        if (confirmed) when (val p = r.plan) {
            is Actions.Plan.Toggle -> {
                val e = c.entities[p.entityID] ?: Entity(p.entityID)
                val s = EntityService.toggle(e.domain, e.state)
                calls += "${s.domain}.${s.service} ${p.entityID}"
            }
            is Actions.Plan.MoreInfo -> moreInfo = p
            is Actions.Plan.Popup -> popup = p.hash
            is Actions.Plan.Navigate -> navigate = p.path
            is Actions.Plan.CallService -> {
                val target = p.data["entity_id"]
                val ids = target.array?.mapNotNull { it.string } ?: listOfNotNull(target.string)
                val args = p.data.filterKeys { it != "entity_id" }.entries.sortedBy { it.key }.joinToString("") { " ${it.key}=${it.value.displayString}" }
                calls += "${p.domain}.${p.service} ${ids.joinToString(",")}$args"
            }
            is Actions.Plan.OpenUrl, Actions.Plan.None -> {}
        }
        return mapOf(
            "confirmation" to r.confirmation, "moreInfoEntity" to moreInfo?.entityID, "moreInfoIcon" to moreInfo?.icon,
            "presentedPopup" to popup, "navigateToPath" to navigate, "calls" to calls,
        )
    }

    private fun dashboards(j: JSON?): List<DashboardInfo> = j.array.orEmpty().map { d ->
        val path = d["urlPath"].string
        DashboardInfo(path, path ?: "Áttekintés", null, d["showInSidebar"].bool ?: true,
            if (d["kind"].string == "music") DashboardInfo.Kind.music else DashboardInfo.Kind.lovelace)
    }

    @Test fun dashboard() = run("dashboard") { c ->
        val i = c.input
        when (c.fn) {
            "order.ids" -> DashboardOrder.ids(i["raw"].string ?: "")
            "order.apply" -> DashboardOrder.apply(dashboards(i["dashboards"]), i["raw"].string ?: "").map { it.id }
            "order.tabs" -> DashboardOrder.tabs(dashboards(i["dashboards"])).map { it.id }
            "compat.report" -> {
                val native = i["native"].array.orEmpty().mapNotNull { it.string }.toSet()
                val r = DashboardCompatibility.report(i["config"]!!, native)
                mapOf(
                    "total" to r.total, "supported" to r.supported, "percent" to r.percent, "unsupported" to r.unsupported,
                    "plugins" to r.plugins, "viaPlugin" to r.viaPlugin, "incompatible" to r.incompatible.sorted(),
                    "unsupportedText" to r.unsupportedText, "viaPluginText" to r.viaPluginText,
                )
            }
            "compat.percent" -> DashboardCompatibility.Report(i["total"].int ?: 0, i["unsupported"].obj.orEmpty().mapValues { it.value.int ?: 0 }).percent
            else -> error("unknown fn ${c.fn}")
        }
    }
}
