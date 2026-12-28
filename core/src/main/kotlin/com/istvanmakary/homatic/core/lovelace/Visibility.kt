package com.istvanmakary.homatic.core.lovelace

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.string

/**
 * Card / section / badge `visibility` and conditional-card `conditions`.
 *
 * `entity` looks an entity up by id; null reads as the "unavailable" placeholder, like the store's `entity(id)` on
 * iOS. `width` is the screen width in dp.
 */
object Visibility {
    fun isVisible(conditions: JSON?, width: Double, entity: (String) -> Entity?): Boolean {
        val list = conditions.array ?: return true
        return list.all { check(it, width, entity) }
    }

    /**
     * Whether a card renders at all: its `visibility`, and a conditional card's `conditions`.
     * Hidden cards are left out of grid layouts, like in HA.
     */
    fun isShown(card: JSON, width: Double, entity: (String) -> Entity?): Boolean =
        isVisible(card["visibility"], width, entity) &&
            (card["type"].string != "conditional" || isVisible(card["conditions"], width, entity))

    fun check(c: JSON, width: Double, entity: (String) -> Entity?): Boolean {
        fun lookup(id: String) = entity(id) ?: Entity(id)
        val kind = c["condition"].string ?: if (c["entity"] != null) "state" else ""
        return when (kind) {
            "screen" -> mediaQuery(c["media_query"].string ?: "", width)
            "view_columns" -> {
                // The sections view's column count at this width (`ViewRenderer`'s without the view's max).
                val n = (width / 340).toInt().coerceIn(1, 4)
                val lo = c["min"].int
                val hi = c["max"].int
                (lo == null || n >= lo) && (hi == null || n <= hi)
            }
            "state" -> {
                val id = c["entity"].string ?: return true
                val s = lookup(id).state
                val want = c["state"]
                val not = c["state_not"]
                when {
                    want != null -> s in values(want)
                    not != null -> s !in values(not)
                    else -> true
                }
            }
            "numeric_state" -> {
                val id = c["entity"].string ?: return false
                val v = lookup(id).numericState ?: return false
                val a = c["above"].double
                if (a != null && !(v > a)) return false
                val b = c["below"].double
                if (b != null && !(v < b)) return false
                true
            }
            "and" -> c["conditions"].array.orEmpty().all { check(it, width, entity) }
            "or" -> c["conditions"].array.orEmpty().any { check(it, width, entity) }
            "not" -> !c["conditions"].array.orEmpty().all { check(it, width, entity) }
            else -> true // user / location conditions: show
        }
    }

    private fun values(j: JSON): List<String> = j.array?.mapNotNull { it.string } ?: listOfNotNull(j.string)

    private val MEDIA_QUERY = Regex("""\((min|max)-width:\s*(\d+)px\)""")

    /** Supports the (min-width: Npx) / (max-width: Npx) queries HA's screen condition generates. */
    fun mediaQuery(q: String, width: Double): Boolean =
        MEDIA_QUERY.findAll(q).all { m ->
            val n = (m.groupValues[2].toIntOrNull() ?: 0).toDouble()
            if (m.groupValues[1] == "min") width >= n else width <= n
        }
}
