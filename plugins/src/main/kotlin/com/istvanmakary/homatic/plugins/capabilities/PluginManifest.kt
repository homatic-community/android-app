package com.istvanmakary.homatic.plugins.capabilities

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.render.PluginText
import com.istvanmakary.homatic.plugins.runtime.PluginError
import kotlinx.serialization.json.JsonObject

/**
 * `manifest.json` (schema: homatic-sdk/schemas/manifest.schema.json). Strings from it are untrusted: shown
 * through `PluginText.sanitize`, never as markdown.
 */
class PluginManifest(j: JSON) {
    val id: String
    val name: String
    val version: String
    val description: String
    val author: String
    val license: String
    val source: String
    val cardTypes: List<String>
    val rowTypes: List<String>
    val featureTypes: List<String>
    val sdk: String
    /** Kept as JSON: compared exactly against the signed index entry, and flattened for consent. */
    val permissions: JSON

    init {
        fun s(k: String, max: Int): String {
            val v = j[k].string
            if (v.isNullOrEmpty() || PluginText.count(v) > max) throw PluginError.Invalid("manifest $k")
            return v
        }
        id = s("id", 40)
        if (!ID.matches(id)) throw PluginError.Invalid("manifest id")
        name = s("name", 40)
        version = s("version", 20)
        if (SemVer(version) == null) throw PluginError.Invalid("manifest version")
        description = s("description", 280)
        author = j["author"]["name"].string ?: j["author"].string ?: "?"
        license = s("license", 40)
        source = s("source", 200)
        if (!source.startsWith("https://")) throw PluginError.Invalid("manifest source")
        cardTypes = types(j, "cardTypes")
        if (cardTypes.isEmpty()) throw PluginError.Invalid("manifest cardTypes")
        rowTypes = types(j, "rowTypes")
        featureTypes = types(j, "featureTypes")
        sdk = s("sdk", 40)
        permissions = j["permissions"] ?: JsonObject(emptyMap())
    }

    val storageCap: Int get() = minOf(permissions["storage"].int ?: 0, 65_536)
    val services: List<String> get() = permissions["services"].array.orEmpty().mapNotNull { it.string }
    val integrations: List<String> get() = permissions["integrations"].array.orEmpty().mapNotNull { it.string }

    private fun types(j: JSON, key: String) = j[key].array.orEmpty().mapNotNull { it.string }.filter { it.startsWith("custom:") }

    companion object {
        private val ID = Regex("^[a-z][a-z0-9-]{1,39}$")
    }
}

/** x.y.z, and the range forms manifests use (exact, ^, ~, comparators). */
data class SemVer(val major: Int, val minor: Int, val patch: Int) : Comparable<SemVer> {
    override fun toString() = "$major.$minor.$patch"

    override fun compareTo(other: SemVer): Int =
        compareValuesBy(this, other, SemVer::major, SemVer::minor, SemVer::patch)

    /** `range` like "^0.1.0", "~1.2.0", ">=0.1.0 <0.3.0", "1.0.0". Unparseable → false. */
    fun satisfies(range: String): Boolean {
        var ok = true
        var any = false
        for (part in range.split(' ').filter { it.isNotEmpty() }) {
            any = true
            var p = part
            if (p.startsWith("^")) {
                val v = SemVer(p.drop(1))
                if (v != null) {
                    val upper = if (v.major > 0) SemVer(v.major + 1, 0, 0) else if (v.minor > 0) SemVer(0, v.minor + 1, 0) else SemVer(0, 0, v.patch + 1)
                    ok = ok && this >= v && this < upper
                    continue
                }
            }
            if (p.startsWith("~")) {
                val v = SemVer(p.drop(1))
                if (v != null) {
                    ok = ok && this >= v && this < SemVer(v.major, v.minor + 1, 0)
                    continue
                }
            }
            var op = "="
            for (o in listOf(">=", "<=", ">", "<", "=")) if (p.startsWith(o)) { op = o; p = p.drop(o.length); break }
            val v = SemVer(p) ?: return false
            ok = ok && when (op) {
                ">=" -> this >= v
                "<=" -> this <= v
                ">" -> this > v
                "<" -> this < v
                else -> this == v
            }
        }
        return any && ok
    }

    companion object {
        /** "x.y.z" (surrounding spaces allowed), else null. */
        operator fun invoke(s: String): SemVer? {
            val p = s.trim(' ', '\t').split('.').map { it.toIntOrNull()?.takeIf { n -> n >= 0 && it.all { c -> c.isDigit() } } }
            if (p.size != 3) return null
            val (a, b, c) = p
            if (a == null || b == null || c == null) return null
            return SemVer(a, b, c)
        }
    }
}
