package com.istvanmakary.homatic.core.support

import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.L10n
import com.istvanmakary.homatic.core.Localizer
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.io.File
import java.time.Instant
import java.util.Locale
import kotlin.math.abs

/** The iOS test scheme's pinned clock (`HA_NOW`). */
val pinnedNow: Instant = Instant.parse("2026-12-01T09:41:00Z")

/** Shared assets straight from the sibling iOS checkout (`homatic.fixtures` system property, set by Gradle). */
object Fixtures {
    val dir = File(System.getProperty("homatic.fixtures") ?: error("homatic.fixtures not set"))
    fun file(name: String) = File(dir, name)
    fun text(name: String) = file(name).readText()
    fun json(name: String): JSON = parseJson(text(name))
}

/** A live-looking entity for the formatting / logic tests (iOS `entity(_:_:_:precision:)`). */
fun entity(id: String, state: String = "on", attributes: Map<String, Any?> = emptyMap(), precision: Int? = null): Entity =
    Entity(id = id, state = state, attributes = attributes.mapValues { com.istvanmakary.homatic.core.json(it.value) }, exists = true, displayPrecision = precision)

/**
 * The real translations, read from `ios-app/Shared/Localizable.xcstrings` (what the app's generated strings.xml holds),
 * so hu expectations in tests and parity vectors match the shipped text.
 */
class XcstringsLocalizer(private val lang: String) : Localizer {
    private val table: Map<String, JSON> by lazy {
        parseJson(File(Fixtures.dir.parentFile, "Shared/Localizable.xcstrings").readText())["strings"].obj.orEmpty()
    }

    override fun localize(key: String, args: List<Any?>): String? {
        val loc = table[key]?.get("localizations")?.get(lang) ?: return null
        val plural = loc["variations"]["plural"]
        val template = if (plural != null) {
            val n = (args.firstOrNull() as? Number)?.toLong()
            (if (n == 1L) plural["one"] else null ?: plural["other"])["stringUnit"]["value"].string
        } else loc["stringUnit"]["value"].string
        return template?.let { L10n.formatKey(it, args) }
    }
}

/** Runs `block` with the app's locale (formatting + translations) as in the given language. */
fun <T> withLocale(lang: String, block: () -> T): T {
    val oldLocale = Locale.getDefault()
    val oldL = L10n.localizer
    Locale.setDefault(Locale.forLanguageTag(lang))
    // en too: keys like `state.on` carry their English text in the xcstrings, not the key itself.
    L10n.localizer = XcstringsLocalizer(lang)
    try { return block() } finally { Locale.setDefault(oldLocale); L10n.localizer = oldL }
}

/** Shared iOS ↔ Android test vectors (`ios-app/fixtures/parity/<area>.json`, format in its README). */
class ParityVectors(val area: String, val cases: List<Case>) {
    data class Case(val name: String, val fn: String, val input: JSON, val expected: JSON, val context: JSON, val tolerance: Double) {
        val locale: String get() = context["locale"].string ?: "en"
        val now: Instant get() = context["now"].string?.let(Instant::parse) ?: pinnedNow

        /** The context's entities as live-looking snapshots. */
        val entities: Map<String, Entity> get() = context["entities"].obj.orEmpty().mapValues { (id, s) ->
            val lc = s["lc"].string?.let(Instant::parse) ?: Instant.EPOCH
            Entity(id = id, state = s["s"].string ?: "unknown", attributes = s["a"].obj ?: emptyMap(), exists = true,
                displayPrecision = s["dp"].int, lastChanged = lc, lastUpdated = s["lu"].string?.let(Instant::parse) ?: lc)
        }

        /** Runs `block` with this case's locale and clock pinned. */
        fun <T> run(block: () -> T): T {
            val old = Clock.pinned
            Clock.pinned = now
            try { return withLocale(locale, block) } finally { Clock.pinned = old }
        }
    }

    companion object {
        fun load(area: String): ParityVectors {
            val root = Fixtures.json("parity/$area.json")
            val base = root["context"] ?: JsonObject(emptyMap())
            val tol = root["tolerance"].double ?: 1e-9
            return ParityVectors(root["area"].string ?: area, root["cases"].array.orEmpty().map { c ->
                Case(c["name"].string ?: "?", c["fn"].string ?: "", c["input"] ?: JsonNull, c["expected"] ?: JsonNull,
                    merge(base, c["context"] ?: JsonObject(emptyMap())), c["tolerance"].double ?: tol)
            })
        }

        /** Case context over file context; `entities` merge per id. */
        fun merge(a: JSON, b: JSON): JSON {
            val out = a.obj.orEmpty().toMutableMap()
            for ((k, v) in b.obj.orEmpty()) {
                out[k] = if (k == "entities") JsonObject(out[k].obj.orEmpty() + v.obj.orEmpty()) else v
            }
            return JsonObject(out)
        }

        /** Deep equality with a numeric tolerance (ints and doubles compare as numbers). */
        fun equal(a: JSON?, b: JSON?, tolerance: Double): Boolean = when {
            a is JsonPrimitive && b is JsonPrimitive && !a.isString && !b.isString && a.booleanOrNull == null && b.booleanOrNull == null
                && a.doubleOrNull != null && b.doubleOrNull != null -> abs(a.doubleOrNull!! - b.doubleOrNull!!) <= tolerance
            a is JsonArray && b is JsonArray -> a.size == b.size && a.indices.all { equal(a[it], b[it], tolerance) }
            a is JsonObject && b is JsonObject -> a.keys == b.keys && a.keys.all { equal(a[it], b[it], tolerance) }
            else -> a == b
        }
    }
}

