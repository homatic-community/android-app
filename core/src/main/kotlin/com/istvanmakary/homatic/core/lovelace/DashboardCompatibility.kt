package com.istvanmakary.homatic.core.lovelace

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.telemetry.TelemetryShape

/**
 * How much of a Lovelace dashboard renders natively: leaf cards in views, sections, view headers and container
 * cards (stacks, grid, conditional, layout-card), counted against the native card types. The rest shows the
 * "not implemented" placeholder.
 */
object DashboardCompatibility {
    /** What a card type resolves to on this server (iOS `PluginHost.CardStatus`, without the plugin payloads). */
    enum class CardStatus { Native, Installed, Blocked, Available, Incompatible, Unsupported }

    data class Report(
        val total: Int = 0,
        /** Card type → how many of them have no native implementation, no installed plugin and none to install. */
        val unsupported: Map<String, Int> = emptyMap(),
        /** Card types rendered by an installed community plugin, and how many. */
        val plugins: Map<String, Int> = emptyMap(),
        /**
         * Card types a community plugin offers (installed on the dashboard's first open, with consent), and how
         * many. Counted as supported.
         */
        val viaPlugin: Map<String, Int> = emptyMap(),
        /** Of [unsupported]: types the registry knows, but not for this app version. */
        val incompatible: Set<String> = emptySet(),
    ) {
        val supported: Int get() = total - unsupported.values.sum()

        /** Rounded down, so a single missing card never shows as 100%. */
        val percent: Int get() = if (total == 0) 100 else supported * 100 / total

        /** "button-card ×2, foo-card" – most frequent first, without the `custom:` prefix. */
        val unsupportedText: String get() = text(unsupported)
        val viaPluginText: String get() = text(viaPlugin)

        /** `Dashboard.loaded` parameters (iOS `DashboardScreen.reportUsage`): shape and coverage buckets, never names or ids. */
        fun loadedParams(views: List<JSON>, strategy: String?): Map<String, String> = mapOf(
            "views" to views.size.toString(),
            "layouts" to views.map { it["type"].string ?: "masonry" }.toSortedSet().joinToString(","),
            "strategy" to (strategy ?: "none"),
            "cards" to TelemetryShape.bucket(total),
            "coverage" to (percent / 10 * 10).toString(),
            "plugins" to plugins.values.sum().toString(),
            "viaPlugin" to viaPlugin.values.sum().toString(),
        )

        /** `Dashboard.unsupportedCard` parameters for one unsupported type: only the public type name, never a private one. */
        fun unsupportedParams(type: String): Map<String, String> = mapOf(
            "cardType" to TelemetryShape.cardType(type),
            "status" to if (type in incompatible) "incompatible" else "none",
        )

        private fun text(types: Map<String, Int>): String =
            types.entries.sortedWith(compareBy({ -it.value }, { it.key })).joinToString(", ") { (t, n) ->
                val name = t.removePrefix("custom:")
                if (n > 1) "$name ×$n" else name
            }
    }

    /** Cards whose children are rendered as cards of their own (counted instead of the container). */
    val containers = setOf("vertical-stack", "horizontal-stack", "masonry", "grid", "conditional", "custom:layout-card")

    /**
     * Card status per type: native / installed plugin / available / incompatible / unsupported. Without `plugins`
     * every non-native type counts as unsupported. `nativeTypes`: the app's `CardSupport.nativeTypes`.
     */
    fun report(config: JSON, nativeTypes: Set<String>, plugins: ((String) -> CardStatus)? = null): Report {
        var total = 0
        val unsupported = LinkedHashMap<String, Int>()
        val installed = LinkedHashMap<String, Int>()
        val via = LinkedHashMap<String, Int>()
        val incompatible = LinkedHashSet<String>()
        forEachCard(config) { card ->
            val type = card["type"].string ?: ""
            total++
            if (type in nativeTypes) return@forEachCard
            when (plugins?.invoke(type)) {
                CardStatus.Installed -> installed.merge(type, 1, Int::plus)
                CardStatus.Available -> via.merge(type, 1, Int::plus)
                CardStatus.Incompatible -> { unsupported.merge(type, 1, Int::plus); incompatible += type }
                else -> unsupported.merge(type, 1, Int::plus)
            }
        }
        return Report(total, unsupported, installed, via, incompatible)
    }

    /** Every leaf card of a dashboard (views, sections, view headers, inside containers), in order. */
    fun forEachCard(config: JSON, body: (JSON) -> Unit) {
        fun add(card: JSON) {
            val type = card["type"].string ?: ""
            // Bubble pop-ups are sheets opened by `#hash` links, not cards on the page (as in `ViewRenderer`).
            if (type == "custom:bubble-card" && card["card_type"].string == "pop-up") return
            if (type in containers) {
                card["cards"].array.orEmpty().forEach(::add)
                card["card"]?.let(::add)
                return
            }
            body(card)
        }
        for (view in config["views"].array.orEmpty()) {
            view["header"]["card"]?.let(::add)
            view["cards"].array.orEmpty().forEach(::add)
            for (section in view["sections"].array.orEmpty()) section["cards"].array.orEmpty().forEach(::add)
        }
    }
}
