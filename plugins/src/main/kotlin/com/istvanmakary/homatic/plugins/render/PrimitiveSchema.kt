package com.istvanmakary.homatic.plugins.render

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.boolValue
import com.istvanmakary.homatic.plugins.isStringValue
import com.istvanmakary.homatic.plugins.jsonBytes
import com.istvanmakary.homatic.plugins.numberValue
import com.istvanmakary.homatic.plugins.runtime.PluginError
import com.istvanmakary.homatic.plugins.runtime.SchemaLimits
import com.istvanmakary.homatic.plugins.strictString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import com.istvanmakary.homatic.core.double as jsonDouble

/** Limits the data requests read beyond the protocol ones (from the schema's `limits`, with the iOS defaults). */
val SchemaLimits.maxHistoryDays: Int get() = this["maxHistoryDays"] ?: 31
val SchemaLimits.maxHistoryEntities: Int get() = this["maxHistoryEntities"] ?: 16
val SchemaLimits.maxHistoryPoints: Int get() = this["maxHistoryPoints"] ?: 1000
val SchemaLimits.maxStatisticsRows: Int get() = this["maxStatisticsRows"] ?: 1000
val SchemaLimits.maxLogbookEntries: Int get() = this["maxLogbookEntries"] ?: 500
val SchemaLimits.maxCalendarDays: Int get() = this["maxCalendarDays"] ?: 62
val SchemaLimits.maxCalendarEvents: Int get() = this["maxCalendarEvents"] ?: 500
val SchemaLimits.maxTemplateLength: Int get() = this["maxTemplateLength"] ?: 4096
val SchemaLimits.maxTemplateResult: Int get() = this["maxTemplateResult"] ?: 4096
val SchemaLimits.maxChartPoints: Int get() = this["maxChartPoints"] ?: 2000
val SchemaLimits.maxChartSeries: Int get() = this["maxChartSeries"] ?: 8
val SchemaLimits.maxChartBytes: Int get() = this["maxChartBytes"] ?: 98_304
val SchemaLimits.maxPathBytes: Int get() = this["maxPathBytes"] ?: 8192
val SchemaLimits.maxPickerOptions: Int get() = this["maxPickerOptions"] ?: 50
val SchemaLimits.maxImageBytes: Int get() = this["maxImageBytes"] ?: 2_097_152
val SchemaLimits.minNowIntervalMs: Int get() = this["minNowIntervalMs"] ?: 1000

/**
 * `primitives.schema.json` from the SDK (copied by `scripts/sync-runtime.mjs`): which node types exist, their props
 * and the protocol limits. Every op is validated against it before the tree changes.
 */
class PrimitiveSchema(text: String) {
    enum class Children { none, text, nodes }

    /** An anchored, ASCII-only pattern from the SDK (JS regex syntax subset), compiled once. */
    class Pattern(val source: String) {
        // JS `$` (no `m` flag) only matches at the very end; Java's also before a final line terminator.
        private val re: Regex? = runCatching {
            Regex(if (source.endsWith("$") && !source.endsWith("\\$")) source.dropLast(1) + "\\z" else source)
        }.getOrNull()

        /** Whether the pattern matches somewhere in `s` (the SDK's patterns are anchored, like `RegExp.test`). */
        fun matches(s: String): Boolean = re?.containsMatchIn(s) == true
    }

    /** The shape of a `data` prop (a JSON-Schema subset; see `DataShape` in the SDK's primitives.spec.ts). */
    sealed interface Shape {
        data class Number(val min: Double?, val max: Double?, val nullable: Boolean) : Shape
        class Str(val maxLength: Int, val pattern: Pattern?) : Shape
        data object Bool : Shape
        data object Color : Shape
        data class Enum(val values: Set<String>) : Shape
        data class Array(val item: Shape, val maxItems: Int) : Shape
        data class Object(val fields: Map<String, Shape>, val required: List<String>) : Shape
    }

    sealed interface Prop {
        data class Number(val min: Double, val max: Double) : Prop
        class Str(val maxLength: Int, val pattern: Pattern?) : Prop
        data class Enum(val values: Set<String>) : Prop
        data object Bool : Prop
        data object Callback : Prop
        /** A colour token, `#rrggbb[aa]`, or one of `extra` (e.g. "none"). */
        data class Color(val extra: Set<String>) : Prop
        /** Structured JSON: at most `maxBytes` of JSON, then `shape`, then `total` (summed array lengths under a key). */
        class Data(val maxBytes: Int, val shape: Shape, val total: Pair<String, Int>?) : Prop

        val isData: Boolean get() = this is Data
    }

    class Primitive(val children: Children, val props: Map<String, Prop>)

    val protocolVersion: Int
    val primitives: Map<String, Primitive>
    val limits: SchemaLimits
    val colorTokens: Set<String>

    init {
        val j = parseJson(text)
        protocolVersion = j["protocol"].int ?: throw PluginError.Invalid("bad primitives schema")
        val prims = j["primitives"].obj ?: throw PluginError.Invalid("bad primitives schema")
        colorTokens = j["colorTokens"].array.orEmpty().mapNotNull { it.string }.toSet()
        primitives = prims.mapValues { (name, def) ->
            val props = def["properties"].obj.orEmpty().mapValues { (k, d) -> prop(d, "$name.$k") }
            Primitive(def["x-children"].string?.let { s -> Children.entries.firstOrNull { it.name == s } } ?: Children.none, props)
        }
        limits = SchemaLimits.from(j)
    }

    /** Nil when `props` fit `type`; otherwise why not. Same rules as `checkProps` in @homatic/testing (tree.ts). */
    fun check(type: String, props: Map<String, JSON>): String? {
        val p = primitives[type] ?: return "unknown primitive $type"
        val sized = LinkedHashMap<String, JSON>()
        for ((k, v) in props) {
            val spec = p.props[k] ?: return "$type: unknown prop $k"
            check(spec, v, "$type.$k")?.let { return it }
            if (!spec.isData) sized[k] = v
        }
        if (jsonBytes(JsonObject(sized)) > limits.maxPropBytes) return "$type: props over ${limits.maxPropBytes} bytes"
        return null
    }

    fun isColor(v: JSON, extra: Set<String> = emptySet()): Boolean {
        val s = v.strictString ?: return false
        return s in colorTokens || s in extra || HEX_COLOR.matches(s)
    }

    private fun check(spec: Prop, v: JSON, at: String): String? = when (spec) {
        is Prop.Number -> v.numberValue.let { n ->
            if (n == null) "$at: wrong type" else if (n < spec.min || n > spec.max) "$at: $n out of range" else null
        }
        is Prop.Str -> {
            val s = v.strictString
            if (s == null) "$at: wrong type"
            else if (s.length > spec.maxLength) "$at: longer than ${spec.maxLength}"
            else if (spec.pattern != null && !spec.pattern.matches(s)) "$at: doesn't match the pattern" else null
        }
        is Prop.Enum -> {
            val s = v.strictString
            if (s == null) "$at: wrong type" else if (s in spec.values) null else "$at: $s not allowed"
        }
        Prop.Bool -> if (v.boolValue != null) null else "$at: wrong type"
        Prop.Callback -> {
            val o = v as? JsonObject
            val cb = o?.get("\$cb").numberValue
            if (o == null) "$at: wrong type" else if (o.size != 1 || cb == null || cb < 1 || Math.rint(cb) != cb) "$at: bad callback" else null
        }
        is Prop.Color -> {
            val s = v.strictString
            if (s == null) "$at: wrong type" else if (isColor(v, spec.extra)) null else "$at: $s is not a colour"
        }
        is Prop.Data -> {
            val bytes = jsonBytes(v)
            if (bytes > spec.maxBytes) "$at: $bytes bytes, over ${spec.maxBytes}"
            else check(spec.shape, v, at) ?: spec.total?.let { (key, max) ->
                val n = count(v, key)
                if (n > max) "$at: $n $key values in total, over $max" else null
            }
        }
    }

    private fun check(shape: Shape, v: JSON, at: String): String? = when (shape) {
        is Shape.Number -> when {
            v is kotlinx.serialization.json.JsonNull -> if (shape.nullable) null else "$at: wrong type"
            v.numberValue == null -> "$at: wrong type"
            else -> {
                val n = v.numberValue!!
                if (shape.min != null && n < shape.min) "$at: $n out of range"
                else if (shape.max != null && n > shape.max) "$at: $n out of range" else null
            }
        }
        is Shape.Str -> {
            val s = v.strictString
            if (s == null) "$at: wrong type"
            else if (s.length > shape.maxLength) "$at: longer than ${shape.maxLength}"
            else if (shape.pattern != null && !shape.pattern.matches(s)) "$at: doesn't match the pattern" else null
        }
        Shape.Bool -> if (v.boolValue != null) null else "$at: wrong type"
        Shape.Color -> if (isColor(v)) null else "$at: not a colour"
        is Shape.Enum -> if (v.strictString?.let { it in shape.values } == true) null else "$at: not allowed"
        is Shape.Array -> {
            val a = v as? JsonArray
            if (a == null) "$at: wrong type"
            else if (a.size > shape.maxItems) "$at: more than ${shape.maxItems} items"
            else a.withIndex().firstNotNullOfOrNull { (i, x) -> check(shape.item, x, "$at[$i]") }
        }
        is Shape.Object -> {
            val o = v as? JsonObject
            if (o == null) "$at: wrong type"
            else {
                var err: String? = null
                for ((k, x) in o) {
                    val f = shape.fields[k]
                    err = if (f == null) "$at: unknown key $k" else check(f, x, "$at.$k")
                    if (err != null) break
                }
                err ?: shape.required.firstOrNull { o[it] == null }?.let { "$at: missing $it" }
            }
        }
    }

    companion object {
        const val textType = "#text"
        val HEX_COLOR = Pattern("^#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?$")
        private const val colorRef = "#/\$defs/color"

        /** The bundled schema ([PluginResources]); a broken bundle is a build error, so this throws. */
        val bundled: PrimitiveSchema by lazy { PrimitiveSchema(PluginResources.schemaText) }

        private fun prop(d: JSON, at: String): Prop {
            if (d["\$ref"].string == "#/\$defs/callback") return Prop.Callback
            when (d["x-kind"].string) {
                "color" -> return Prop.Color(d["anyOf"].array.orEmpty().flatMap { it["enum"].array.orEmpty().mapNotNull { e -> e.string } }.toSet())
                "data" -> {
                    val max = d["x-maxBytes"].int ?: throw PluginError.Invalid("data prop $at without x-maxBytes")
                    val t = d["x-total"]
                    val total = if (t != null && t["key"].string != null && t["max"].int != null) t["key"].string!! to t["max"].int!! else null
                    return Prop.Data(max, shape(d, at), total)
                }
            }
            return when (d["type"].string) {
                "number" -> Prop.Number(d["minimum"].jsonDouble ?: Double.NEGATIVE_INFINITY, d["maximum"].jsonDouble ?: Double.POSITIVE_INFINITY)
                "boolean" -> Prop.Bool
                "string" -> d["enum"].array?.let { e -> Prop.Enum(e.mapNotNull { it.string }.toSet()) }
                    ?: Prop.Str(d["maxLength"].int ?: 200, d["pattern"].string?.let(::Pattern))
                else -> throw PluginError.Invalid("unsupported prop $at")
            }
        }

        private fun shape(d: JSON, at: String): Shape {
            if (d["\$ref"].string == colorRef) return Shape.Color
            var type = d["type"].string
            var nullable = false
            d["type"].array?.mapNotNull { it.string }?.let { types ->
                nullable = "null" in types
                type = types.firstOrNull { it != "null" }
            }
            return when (type) {
                "number", "integer" -> Shape.Number(d["minimum"].jsonDouble, d["maximum"].jsonDouble, nullable)
                "boolean" -> Shape.Bool
                "string" -> d["enum"].array?.let { e -> Shape.Enum(e.mapNotNull { it.string }.toSet()) }
                    ?: Shape.Str(d["maxLength"].int ?: throw PluginError.Invalid("unbounded string in $at"), d["pattern"].string?.let(::Pattern))
                "array" -> {
                    val max = d["maxItems"].int
                    val items = d["items"]
                    if (max == null || items == null) throw PluginError.Invalid("unbounded array in $at")
                    Shape.Array(shape(items, "$at[]"), max)
                }
                "object" -> Shape.Object(d["properties"].obj.orEmpty().mapValues { (k, v) -> shape(v, "$at.$k") },
                    d["required"].array.orEmpty().mapNotNull { it.string })
                else -> throw PluginError.Invalid("unsupported shape in $at")
            }
        }

        /** Summed length of every array found under `key`, at any depth (Chart: all `y` values). */
        fun count(v: JSON, key: String): Int = when (v) {
            is JsonArray -> v.sumOf { count(it, key) }
            is JsonObject -> v.entries.sumOf { (k, x) -> if (k == key && x is JsonArray) x.size else count(x, key) }
            else -> 0
        }

        /** UTF-8 bytes of `v` as JSON, written like `JSON.stringify` (no `\/` escapes). */
        fun jsonBytes(v: JSON): Int = com.istvanmakary.homatic.plugins.jsonBytes(v)
    }
}
