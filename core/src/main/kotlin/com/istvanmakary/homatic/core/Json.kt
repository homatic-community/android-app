package com.istvanmakary.homatic.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.round

/**
 * Lovelace configs and HA messages are schemaless: they stay `JsonElement`s (no intermediate model), read through
 * these helpers. Semantics match the iOS `JSON` enum, so the parity vectors read the same on both sides.
 */
typealias JSON = JsonElement

val HAJson = Json { ignoreUnknownKeys = true; isLenient = false; explicitNulls = false }

fun parseJson(text: String): JSON = HAJson.parseToJsonElement(text)

operator fun JSON?.get(key: String): JSON? = (this as? JsonObject)?.get(key)
operator fun JSON?.get(index: Int): JSON? = (this as? JsonArray)?.getOrNull(index)

/** Strings as is, whole numbers without ".0", bools as "true"/"false"; null for objects, arrays and null. */
val JSON?.string: String?
    get() {
        val p = this as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        if (p.isString) return p.content
        p.booleanOrNull?.let { return it.toString() }
        val d = p.doubleOrNull ?: return p.content
        return numberText(d)
    }

/** Numbers, and strings that parse as one. */
val JSON?.double: Double?
    get() {
        val p = this as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        if (p.isString) return swiftDouble(p.content)
        if (p.booleanOrNull != null) return null
        return p.doubleOrNull
    }

val JSON?.int: Int? get() = double?.let { if (it.isNaN()) null else it.toInt() }
val JSON?.long: Long? get() = double?.let { if (it.isNaN()) null else it.toLong() }

val JSON?.bool: Boolean?
    get() {
        val p = this as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        if (p.isString) return when (p.content) { "true" -> true; "false" -> false; else -> null }
        return p.booleanOrNull
    }

val JSON?.array: List<JSON>? get() = this as? JsonArray
val JSON?.obj: Map<String, JSON>? get() = this as? JsonObject
val JSON?.isNull: Boolean get() = this is JsonNull

/** Display text for attribute values. */
val JSON?.displayString: String
    get() = when (this) {
        null, is JsonNull -> "–"
        is JsonArray -> joinToString(", ") { it.displayString }
        is JsonObject -> "{…}"
        else -> string ?: ""
    }

/** Swift's `String(Double)`: "21" for whole numbers (below 1e15), otherwise the shortest round-trip text. */
fun numberText(d: Double): String =
    if (round(d) == d && abs(d) < 1e15) d.toLong().toString() else d.toString()

// Builders: `jsonOf("type" to "call_service", "id" to 3)`.
fun json(v: Any?): JSON = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is String -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is Int -> JsonPrimitive(v)
    is Long -> JsonPrimitive(v)
    is Double -> if (round(v) == v && abs(v) < 1e15) JsonPrimitive(v.toLong()) else JsonPrimitive(v)
    is Float -> json(v.toDouble())
    is Number -> JsonPrimitive(v)
    is Map<*, *> -> JsonObject(v.entries.associate { (k, x) -> k.toString() to json(x) })
    is Iterable<*> -> JsonArray(v.map { json(it) })
    is Array<*> -> JsonArray(v.map { json(it) })
    else -> error("not JSON: ${v::class}")
}

fun jsonOf(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (k, v) -> k to json(v) })

fun JsonObject.with(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(this + pairs.associate { (k, v) -> k to json(v) })

/**
 * Swift's `Double(String)`: decimal / exponent / hex-float text, "inf", "nan"; no surrounding spaces and none of Java's
 * "1d" / "1f" suffixes. HA states are parsed with this everywhere, so "12 kWh" or " 5" are not numbers on either side.
 */
fun swiftDouble(s: String): Double? {
    if (s.isEmpty() || !SWIFT_DOUBLE.matches(s)) return null
    return when (s.lowercase().trimStart('+', '-')) {
        "inf", "infinity" -> if (s.startsWith("-")) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
        "nan" -> Double.NaN
        // Java wants a binary exponent on hex floats ("0x10p0"); Swift doesn't.
        else -> (if (s.contains('x', ignoreCase = true) && !s.contains('p', ignoreCase = true)) s + "p0" else s).toDoubleOrNull()
    }
}

private val SWIFT_DOUBLE = Regex("[+-]?((\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?|0[xX][0-9a-fA-F]+(\\.[0-9a-fA-F]*)?([pP][+-]?\\d+)?|(?i:inf|infinity|nan))")
