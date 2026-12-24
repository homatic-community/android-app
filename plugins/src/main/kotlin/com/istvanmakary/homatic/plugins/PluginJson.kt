package com.istvanmakary.homatic.plugins

import com.istvanmakary.homatic.core.JSON
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.round

/*
 * Swift's `JSON` enum keeps `.number` and `.string` apart (a numeric string is no number); :core's `string` / `double`
 * accessors are lenient like the iOS ones. The plugin host checks types strictly, so it reads through these.
 */

/** A JSON string (not a number or bool that `string` would also convert). */
internal val JSON?.isStringValue: Boolean get() = this is JsonPrimitive && this !is JsonNull && isString

/** The text of a JSON string, null for anything else. */
internal val JSON?.strictString: String? get() = (this as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content

/** A finite JSON number (not a numeric string, not a bool). */
internal val JSON?.numberValue: Double?
    get() {
        val p = this as? JsonPrimitive ?: return null
        if (p is JsonNull || p.isString || p.booleanOrNull != null) return null
        return p.doubleOrNull?.takeIf { it.isFinite() }
    }

internal val JSON?.isBoolValue: Boolean get() = this is JsonPrimitive && this !is JsonNull && !isString && booleanOrNull != null

internal val JSON?.boolValue: Boolean? get() = if (isBoolValue) (this as JsonPrimitive).booleanOrNull else null

/** Structural equality where numbers compare by value (`1` equals `1.0`), like Swift's `JSON.number(Double)`. */
fun jsonEquals(a: JSON?, b: JSON?): Boolean {
    if (a == null || b == null) return a == null && b == null
    return when {
        a is JsonNull || b is JsonNull -> a is JsonNull && b is JsonNull
        a is JsonArray && b is JsonArray -> a.size == b.size && a.indices.all { jsonEquals(a[it], b[it]) }
        a is JsonObject && b is JsonObject -> a.keys == b.keys && a.keys.all { jsonEquals(a[it], b[it]) }
        a is JsonPrimitive && b is JsonPrimitive -> {
            if (a.isString || b.isString) a.isString && b.isString && a.content == b.content
            else if (a.booleanOrNull != null || b.booleanOrNull != null) a.booleanOrNull == b.booleanOrNull
            else a.doubleOrNull == b.doubleOrNull
        }
        else -> false
    }
}

/** `JSON.stringify`-like text: no whitespace, whole numbers without ".0", no `\/` escapes. */
fun JSON.compact(): String = StringBuilder().also { writeJson(this, it) }.toString()

private fun writeJson(j: JSON, out: StringBuilder) {
    when (j) {
        is JsonNull -> out.append("null")
        is JsonPrimitive -> when {
            j.isString -> out.append(j.toString())
            j.booleanOrNull != null -> out.append(j.content)
            else -> {
                val d = j.doubleOrNull
                if (d == null || !d.isFinite()) out.append("null")
                else if (round(d) == d && abs(d) < 1e15) out.append(d.toLong().toString()) else out.append(j.content)
            }
        }
        is JsonArray -> { out.append('['); j.forEachIndexed { i, v -> if (i > 0) out.append(','); writeJson(v, out) }; out.append(']') }
        is JsonObject -> {
            out.append('{')
            var first = true
            for ((k, v) in j) { if (!first) out.append(','); first = false; out.append(JsonPrimitive(k).toString()).append(':'); writeJson(v, out) }
            out.append('}')
        }
    }
}

/** UTF-8 bytes of `v` as JSON, written like `JSON.stringify`. */
internal fun jsonBytes(v: JSON): Int = v.compact().encodeToByteArray().size
