package com.istvanmakary.homatic.core.cards

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.lovelace.Visibility
import com.istvanmakary.homatic.core.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Pure logic of the picture cards (picture, picture-entity / -glance, picture-elements). */
object PictureCardsLogic {
    /** First letters of the first two words ("Kovács István" → "KI"): a person without a picture. */
    fun initials(name: String): String = name.split(' ').filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }

    /** picture-entity `aspect_ratio`: "1:1", "16x9", "16:9", "50%" (height / width) or a plain ratio ("1", "1.78") → width / height. Default 16:9. */
    fun ratio(config: JSON): Double {
        val s = config["aspect_ratio"].string ?: return 16.0 / 9
        if (s.endsWith("%")) s.dropLast(1).toDoubleOrNull()?.takeIf { it > 0 }?.let { return 100 / it }
        s.toDoubleOrNull()?.takeIf { it > 0 }?.let { return it }
        val n = s.split(':', 'x').filter { it.isNotEmpty() }.mapNotNull { it.toDoubleOrNull() }
        if (n.size == 2 && n[0] > 0 && n[1] > 0) return n[0] / n[1]
        return 16.0 / 9
    }

    /** picture card source: the `image_entity`'s picture, else `image` (string or `{media_content_id}`). */
    fun pictureSource(config: JSON, imageEntity: Entity?): String? =
        imageEntity?.attributes?.get("entity_picture").string ?: config["image"].string ?: config["image"]["media_content_id"].string

    /** `style.left` / `style.top` of an element as a fraction ("25%" → 0.25), `default` percent when absent or not a percentage. */
    fun percent(j: JSON?, default: Double): Double {
        val s = j.string
        if (s == null || !s.endsWith("%")) return default / 100
        return s.dropLast(1).toDoubleOrNull()?.let { it / 100 } ?: (default / 100)
    }

    /**
     * An element's CSS `transform` as HA applies it: the card centres every element with `translate(-50%, -50%)`, and a
     * `style.transform` *replaces* that (so `scale(0.7)` alone puts the box's top-left corner on left / top). Translations
     * are a fraction of the element's box ([tx], [ty]) plus px ([dx], [dy]); scales are about the box's centre.
     * Functions apply in CSS order (a translate after a scale is scaled); others (rotate, skew…) are ignored.
     */
    data class Transform(val sx: Double = 1.0, val sy: Double = 1.0, val tx: Double = 0.0, val ty: Double = 0.0, val dx: Double = 0.0, val dy: Double = 0.0)

    private val transformFn = Regex("""([a-zA-Z]+)\(([^)]*)\)""")

    fun transform(style: JSON?): Transform {
        val css = style["transform"].string?.trim()
        if (css.isNullOrEmpty()) return Transform(tx = -0.5, ty = -0.5)
        var t = Transform()
        for (m in transformFn.findAll(css)) {
            val args = m.groupValues[2].split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }
            fun len(i: Int): Pair<Double, Double> { // (fraction of the box, px)
                val a = args.getOrNull(i) ?: return 0.0 to 0.0
                if (a.endsWith("%")) return (a.dropLast(1).toDoubleOrNull() ?: 0.0) / 100 to 0.0
                return 0.0 to (a.removeSuffix("px").toDoubleOrNull() ?: 0.0)
            }
            fun num(i: Int): Double? = args.getOrNull(i)?.let { a -> if (a.endsWith("%")) a.dropLast(1).toDoubleOrNull()?.div(100) else a.toDoubleOrNull() }
            fun translate(x: Pair<Double, Double>, y: Pair<Double, Double>) {
                t = t.copy(tx = t.tx + t.sx * x.first, dx = t.dx + t.sx * x.second, ty = t.ty + t.sy * y.first, dy = t.dy + t.sy * y.second)
            }
            when (m.groupValues[1].lowercase()) {
                "translate" -> translate(len(0), len(1))
                "translatex" -> translate(len(0), 0.0 to 0.0)
                "translatey" -> translate(0.0 to 0.0, len(0))
                "scale" -> num(0)?.let { x -> t = t.copy(sx = t.sx * x, sy = t.sy * (num(1) ?: x)) }
                "scalex" -> num(0)?.let { t = t.copy(sx = t.sx * it) }
                "scaley" -> num(0)?.let { t = t.copy(sy = t.sy * it) }
            }
        }
        return t
    }

    /** An `image` element's `style.width` / `style.height` in dp: a percentage of `total` (the card's side, dp) or plain px; null when absent. */
    fun length(j: JSON?, total: Double): Double? {
        (j as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.let { return it }
        val s = j.string?.trim() ?: return null
        if (s.endsWith("%")) return s.dropLast(1).trim().toDoubleOrNull()?.let { total * it / 100 }
        return s.removeSuffix("px").trim().toDoubleOrNull()
    }

    /** An `image` element's `style.opacity` ("0.6" or 0.6), 1 when absent. */
    fun opacity(j: JSON?): Float = ((j as? JsonPrimitive)?.content?.trim()?.toFloatOrNull() ?: 1f).coerceIn(0f, 1f)

    /** Entity ids named by `conditional` elements' conditions (what a picture-elements card has to watch). */
    fun conditionalEntities(elements: JSON?): List<String> {
        val out = LinkedHashSet<String>()
        fun walkConds(x: JSON?) {
            when (x) {
                is JsonArray -> x.forEach(::walkConds)
                is JsonObject -> { (x["entity"] as? JsonPrimitive)?.takeIf { it.isString }?.let { out += it.content }; walkConds(x["conditions"]) }
                else -> {}
            }
        }
        fun walk(list: JSON?): Unit = list.array.orEmpty().forEach { el ->
            if (el["type"].string == "conditional") { walkConds(el["conditions"]); walk(el["elements"]) }
        }
        walk(elements)
        return out.toList()
    }

    /** Flattens `conditional` elements whose conditions hold (legacy conditions without `condition` are state conditions). */
    fun flatten(elements: JSON?, width: Double, entity: (String) -> Entity?): List<JSON> =
        elements.array.orEmpty().flatMap { el ->
            if (el["type"].string != "conditional") return@flatMap listOf(el)
            val conds = JsonArray(el["conditions"].array.orEmpty().map { c ->
                if (c["condition"] != null || c !is JsonObject) c else JsonObject(c + ("condition" to JsonPrimitive("state")))
            })
            if (Visibility.isVisible(conds, width, entity)) flatten(el["elements"], width, entity) else emptyList()
        }
}
