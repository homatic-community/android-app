package com.istvanmakary.homatic.plugins.registry

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.jsonOf
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.security.MessageDigest
import kotlin.math.abs

/**
 * The registry's signed byte format (homatic-plugins/registry/lib.mjs is the reference; test vectors pin it):
 * canonical JSON = keys sorted by UTF-16 code units, no whitespace, strings escaped like `JSON.stringify`,
 * integers only. Artifact signature over canonical `{id, kid, sha256, size, version}`; index signature over the
 * exact bytes of index.json (which is itself canonical).
 */
object Canonical {
    class NotCanonicalizable : Exception("not canonicalizable")

    fun encode(j: JSON): String = StringBuilder().also { write(j, it) }.toString()

    private fun write(j: JSON, out: StringBuilder) {
        when (j) {
            is JsonNull -> out.append("null")
            is JsonPrimitive -> when {
                j.isString -> string(j.content, out)
                j.booleanOrNull != null -> out.append(j.content)
                else -> {
                    val n = j.doubleOrNull ?: throw NotCanonicalizable()
                    if (Math.rint(n) != n || abs(n) > 9_007_199_254_740_991.0) throw NotCanonicalizable()
                    out.append(n.toLong())
                }
            }
            is JsonArray -> { out.append('['); j.forEachIndexed { i, v -> if (i > 0) out.append(','); write(v, out) }; out.append(']') }
            is JsonObject -> {
                out.append('{')
                // String.compareTo is by UTF-16 code units
                j.keys.sorted().forEachIndexed { i, k -> if (i > 0) out.append(','); string(k, out); out.append(':'); write(j.getValue(k), out) }
                out.append('}')
            }
        }
    }

    private fun string(s: String, out: StringBuilder) {
        out.append('"')
        for (c in s) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (c.code < 0x20) out.append("\\u%04x".format(c.code)) else out.append(c)
            }
        }
        out.append('"')
    }
}

object PluginSignature {
    fun artifactPayload(id: String, version: String, sha256: String, size: Int, kid: String): ByteArray =
        Canonical.encode(jsonOf("id" to id, "kid" to kid, "sha256" to sha256, "size" to size, "version" to version)).encodeToByteArray()

    fun verify(data: ByteArray, signature: String, key: ByteArray): Boolean {
        val sig = Ed25519.base64(signature) ?: return false
        return sig.size == 64 && Ed25519.verify(key, data, sig)
    }

    fun sha256Hex(d: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(d).joinToString("") { "%02x".format(it) }
}
