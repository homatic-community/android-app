package com.istvanmakary.homatic.core.exposure

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.HAJson
import com.istvanmakary.homatic.core.format.Icons
import com.istvanmakary.homatic.core.tr
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.text.Normalizer

/** Entity groups of "Assistant, widgets & shortcuts"; one "all" switch each (iOS `SiriCategory`). */
data class ExposureCategory(val id: String, val titleKey: String, val icon: String, val domains: Set<String>) {
    val title: String get() = tr(titleKey)

    companion object {
        val all: List<ExposureCategory> = listOf(
            ExposureCategory("light", "Lights", "mdi:lightbulb-outline", setOf("light")),
            ExposureCategory("switch", "Switches", "mdi:power", setOf("switch", "input_boolean")),
            ExposureCategory("fan", "Fans", "mdi:fan", setOf("fan")),
            ExposureCategory("cover", "Covers and gates", "mdi:blinds", setOf("cover")),
            ExposureCategory("lock", "Locks", "mdi:lock-outline", setOf("lock")),
            ExposureCategory("climate", "Climate", "mdi:thermostat", setOf("climate")),
            ExposureCategory("media_player", "Media players", "mdi:speaker", setOf("media_player")),
            ExposureCategory("scene", "Scenes", "mdi:palette-outline", setOf("scene")),
            ExposureCategory("script", "Scripts", "mdi:script-text-outline", setOf("script")),
            ExposureCategory("button", "Buttons", "mdi:gesture-tap-button", setOf("button", "input_button")),
            ExposureCategory("sensor", "Sensors", "mdi:chart-line", setOf("sensor", "binary_sensor")),
        )

        fun of(entityID: String): ExposureCategory? {
            val domain = entityID.substringBefore('.')
            return all.firstOrNull { domain in it.domains }
        }
    }
}

/**
 * Which entities the assistant, widgets, tiles, controls and shortcuts may use (iOS `SiriExposure`). Nothing until the
 * user turns it on. A category's "all" covers entities added to HA later too; single entities can be taken out of it,
 * or picked without it. Stored only on this device; HA isn't touched.
 */
@Serializable
data class Exposure(
    /** Categories with "all" on. */
    val allCategories: Set<String> = emptySet(),
    /** On, in a category without "all". */
    val included: Set<String> = emptySet(),
    /** Off, in a category with "all". */
    val excluded: Set<String> = emptySet(),
) {
    fun isExposed(entityID: String): Boolean {
        val c = ExposureCategory.of(entityID) ?: return false
        return if (c.id in allCategories) entityID !in excluded else entityID in included
    }

    /** "All" on / off: the category's single-entity choices are dropped either way. */
    fun setAll(on: Boolean, category: ExposureCategory): Exposure {
        val inCategory = { id: String -> ExposureCategory.of(id) == category }
        return Exposure(
            allCategories = if (on) allCategories + category.id else allCategories - category.id,
            included = included.filterNot(inCategory).toSet(),
            excluded = excluded.filterNot(inCategory).toSet(),
        )
    }

    fun set(on: Boolean, entityID: String): Exposure {
        val c = ExposureCategory.of(entityID) ?: return this
        return if (c.id in allCategories) copy(excluded = if (on) excluded - entityID else excluded + entityID)
        else copy(included = if (on) included + entityID else included - entityID)
    }

    fun encode(): String = HAJson.encodeToString(serializer(), this)

    companion object {
        fun decode(text: String): Exposure? = runCatching { HAJson.decodeFromString(serializer(), text) }.getOrNull()

        /** The saved choice (none yet, or unreadable: nothing exposed). */
        fun load(file: File): Exposure = runCatching { decode(file.readText()) }.getOrNull() ?: Exposure()
    }
}

/**
 * The entities the assistant / widget pickers can pick from, saved after every connect: listing them must be fast and
 * work without the app (or the server) being up. Only names, ids and icons – no states, no secrets (iOS `EntityCatalog`).
 */
object EntityCatalog {
    @Serializable
    data class Item(val id: String, val name: String, /** `mdi:` icon name. */ val icon: String) {
        val domain: String get() = id.substringBefore('.')

        companion object {
            /** Null for domains the assistant has nothing to do with. */
            fun of(e: Entity): Item? {
                if (e.domain !in domains) return null
                // The resting state's icon: a light switching on must not count as a catalog change.
                val resting = e.snapshot(if (e.domain == "lock") "locked" else "off")
                return Item(e.id, e.name, Icons.mdiName(e.icon, resting))
            }
        }
    }

    /** Everything the settings offer; which of them may be used is [Exposure]. */
    val domains: Set<String> = ExposureCategory.all.flatMap { it.domains }.toSet()

    fun encode(items: List<Item>): String = HAJson.encodeToString(ListSerializer(Item.serializer()), items)

    fun decode(text: String): List<Item>? = runCatching { HAJson.decodeFromString(ListSerializer(Item.serializer()), text) }.getOrNull()

    /** Case-, accent- and separator-blind: "Nappali lámpa", "nappali lampa" and "nappali_lampa" are the same. */
    fun fold(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").replace('_', ' ')

    /** Every word of `query` in the name or the entity id; exact and prefix matches first. */
    fun search(query: String, items: List<Item>): List<Item> {
        val q = fold(query).trim()
        val words = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return items
        fun rank(i: Item): Int? {
            val name = fold(i.name); val id = fold(i.id)
            if (!words.all { name.contains(it) || id.contains(it) }) return null
            return if (name == q) 0 else if (name.startsWith(q)) 1 else 2
        }
        return items.mapNotNull { i -> rank(i)?.let { i to it } }.sortedBy { it.second }.map { it.first }
    }

    /** Sensors and binary sensors first, then the rest (iOS `SensorEntityQuery`). */
    fun sensorsFirst(items: List<Item>): List<Item> {
        val sensors = setOf("sensor", "binary_sensor")
        return items.filter { it.domain in sensors } + items.filter { it.domain !in sensors }
    }

    /** The catalog of the current states, sorted by id (what the app saves after a connect). */
    fun items(entities: Iterable<Entity>, isSecondary: (String) -> Boolean = { false }): List<Item> =
        entities.filter { !isSecondary(it.id) }.mapNotNull(Item::of).sortedBy { it.id }
}

/** The catalog file (`filesDir/catalog.json`): written only when something changed. */
class CatalogFile(private val file: File) {
    @Volatile private var cached: List<EntityCatalog.Item>? = null

    fun load(): List<EntityCatalog.Item> =
        cached ?: (runCatching { EntityCatalog.decode(file.readText()) }.getOrNull() ?: emptyList()).also { cached = it }

    /** Writes only when something changed; true if it did. */
    @Synchronized
    fun save(items: List<EntityCatalog.Item>): Boolean {
        if (items == load()) return false
        cached = items
        runCatching { file.parentFile?.mkdirs(); file.writeText(EntityCatalog.encode(items)) }
        return true
    }

    /** Sign out: the next account's entities come with its first connect. */
    @Synchronized
    fun clear() { cached = emptyList(); file.delete() }
}

/**
 * The shortcut variants of an entity, like the iOS Siri intents (`EntityIntents.swift`): Toggle, Turn On, Turn Off, Open or
 * Unlock (locks and covers only), Run (scenes, scripts, buttons). Ids are the trampoline's kinds.
 */
object ShortcutVariants {
    const val TOGGLE = "toggle"
    const val ON = "on"
    const val OFF = "off"

    /** What a shortcut of `domain` can do, the default (plain tap) first. Empty: no shortcuts for the domain. */
    fun of(domain: String): List<String> = when {
        domain in WidgetDomains.actions -> listOf(TOGGLE)
        // "On" of a lock / cover is Open or Unlock (iOS `OpenEntityIntent`); "off" locks / closes.
        domain in WidgetDomains.toggles -> listOf(TOGGLE, ON, OFF)
        else -> emptyList()
    }

    /** `entity:<id>` for the toggle (as before variants existed), `entity:<id>:<kind>` for the others. */
    fun shortcutID(entityID: String, kind: String) = if (kind == TOGGLE) "entity:$entityID" else "entity:$entityID:$kind"

    /** The entity id and kind back from a shortcut id; null for ids that aren't ours. */
    fun parse(shortcutID: String): Pair<String, String>? {
        if (!shortcutID.startsWith("entity:")) return null
        val parts = shortcutID.removePrefix("entity:").split(':')
        val kind = parts.getOrNull(1) ?: TOGGLE
        return if (parts.size <= 2 && parts[0].isNotEmpty() && kind in setOf(TOGGLE, ON, OFF)) parts[0] to kind else null
    }
}
