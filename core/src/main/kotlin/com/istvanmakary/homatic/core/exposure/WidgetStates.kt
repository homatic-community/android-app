package com.istvanmakary.homatic.core.exposure

import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.HAJson
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.format.Icons
import com.istvanmakary.homatic.core.tr
import kotlinx.serialization.Serializable
import java.io.File
import java.time.Instant

/** Why a widget shows cached or no data. */
enum class WidgetStatus {
    Live,
    /** The server couldn't be reached: last known states. */
    Offline,
    SignedOut,
}

/**
 * An entity's last known state, as the widgets draw it. Kept in the cache file ([WidgetStateCache]) so a widget renders
 * at once – and offline – before (or without) asking the server (iOS `WidgetEntityState`).
 */
@Serializable
data class WidgetEntityState(
    val id: String,
    val state: String,
    val attributes: Map<String, JSON> = emptyMap(),
    /** Epoch milliseconds. */
    val lastChanged: Long = 0,
    val displayPrecision: Int? = null,
    /** When it came from the server (or the app's socket), epoch milliseconds. */
    val fetched: Long = 0,
) {
    constructor(e: Entity, fetched: Instant = Clock.now()) :
        this(e.id, e.state, e.attributes, e.lastChanged.toEpochMilli(), e.displayPrecision, fetched.toEpochMilli())

    /** An entity for the shared formatting ([Format], [Icons]). */
    val entity: Entity
        get() = Entity(id, state, attributes, Instant.ofEpochMilli(lastChanged), Instant.ofEpochMilli(lastChanged), exists = true, displayPrecision = displayPrecision)
}

object WidgetDomains {
    /** On / off from a widget, tile or control. */
    val toggles: Set<String> = setOf("light", "switch", "input_boolean", "fan", "lock", "cover", "media_player", "climate", "siren", "humidifier", "automation")
    /** Run with a tap. */
    val actions: Set<String> = setOf("scene", "script", "button", "input_button")
    /** Turning these "on" opens something (`EntityService.isSensitive`): their actions need authentication. */
    val guarded: Set<String> = setOf("lock", "cover")
}

/** What a widget tile shows: the cached state if any, else the catalog's name and icon (iOS `WidgetItem`). */
data class WidgetItem(
    val id: String,
    val name: String,
    /** `mdi:` icon name. */
    val icon: String,
    val state: WidgetEntityState?,
    /** Turned off in the exposure list: no state, no action. */
    val enabled: Boolean = true,
) {
    val domain: String get() = id.substringBefore('.')

    /** Toggle semantics: on = what `EntityService.turnOn` leads to (light on, lock unlocked, cover open). */
    val isOn: Boolean
        get() {
            val e = state?.entity ?: return false
            if (e.domain == "climate") return !e.isUnavailable && e.state != "off"
            return Format.isActive(e)
        }

    val isUnavailable: Boolean get() = state?.entity?.isUnavailable ?: true

    /** Scenes, scripts, buttons: a tap runs them, there is no on / off. */
    val isAction: Boolean get() = domain in WidgetDomains.actions

    /** Unlocking a lock / opening a cover: only after authentication. */
    val isGuarded: Boolean get() = domain in WidgetDomains.guarded

    /** The state's text for a tile: "Not turned on" for a disabled entity, "–" without a state. */
    val valueText: String
        get() = if (!enabled) tr("Not turned on") else state?.let { Format.stateText(it.entity) } ?: "–"

    /** Second line of a switches tile. Scenes / scripts / buttons: their state is the last run's time – say what a tap does. */
    val switchSecondary: String
        get() {
            if (!enabled) return tr("Not turned on")
            val e = state?.entity ?: return "–"
            if (isAction && !e.isUnavailable && !(e.domain == "script" && e.state == "on")) return tr("Tap to run")
            return Format.tileSecondary(e)
        }

    /** 0…1 for a gauge (lock screen / ring): percentages (humidity, battery, position), else null. */
    val fraction: Double?
        get() {
            val e = state?.entity ?: return null
            if (e.unit == "%") e.numericState?.let { return (it / 100).coerceIn(0.0, 1.0) }
            e.attributes["current_position"].double?.let { return (it / 100).coerceIn(0.0, 1.0) }
            return null
        }

    companion object {
        /** The catalog item with the cached state; a live name and icon win over the catalog's. */
        fun of(item: EntityCatalog.Item, state: WidgetEntityState?, enabled: Boolean = true): WidgetItem {
            if (!enabled) return WidgetItem(item.id, item.name, item.icon, null, false)
            val e = state?.entity ?: return WidgetItem(item.id, item.name, item.icon, null, true)
            return WidgetItem(item.id, e.name, Icons.mdiName(null, e), state, true)
        }
    }
}

/**
 * `widget-states.json`: the last known state of every entity a widget / tile / control shows. A widget adds the
 * entities it is asked for; the app keeps them current while its socket is up (`WidgetSync`). Entities no widget asked
 * for in three days are dropped.
 */
class WidgetStateCache(private val file: File) {
    @Serializable
    private data class Stored(
        val states: Map<String, WidgetEntityState> = emptyMap(),
        /** When a widget last asked for the entity (epoch ms). */
        val requested: Map<String, Long> = emptyMap(),
    )

    private fun read(): Stored =
        runCatching { HAJson.decodeFromString(Stored.serializer(), file.readText()) }.getOrNull() ?: Stored()

    private fun write(s: Stored) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(HAJson.encodeToString(Stored.serializer(), s))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }

    @Synchronized fun load(): Map<String, WidgetEntityState> = read().states

    /** The entities some widget has asked for recently (what the app keeps current). */
    @Synchronized fun tracked(): Set<String> = read().requested.keys

    /** A widget wants these: tracked from now on. */
    @Synchronized
    fun request(ids: Collection<String>, now: Instant = Clock.now()) {
        val f = read()
        val t = now.toEpochMilli()
        val requested = (f.requested + ids.associateWith { t }).filterValues { t - it < KEEP_MS }
        write(Stored(f.states.filterKeys { it in requested }, requested))
    }

    /** New states for tracked entities (others are ignored). */
    @Synchronized
    fun store(states: Collection<WidgetEntityState>) {
        if (states.isEmpty()) return
        val f = read()
        write(f.copy(states = f.states + states.filter { it.id in f.requested }.associateBy { it.id }))
    }

    /** Right after a widget action, before the server's answer is in. */
    @Synchronized
    fun optimistic(id: String, state: String, now: Instant = Clock.now()) {
        val f = read()
        val s = f.states[id] ?: return
        write(f.copy(states = f.states + (id to s.copy(state = state, lastChanged = now.toEpochMilli()))))
    }

    /** Sign out: nothing of the old account stays on the home screen. */
    @Synchronized fun clear() { file.delete() }

    companion object {
        const val KEEP_MS = 3L * 24 * 3600 * 1000

        /** The state a plain on / off leads to; null where it isn't known in advance (climate mode, media). */
        fun optimisticState(domain: String, on: Boolean): String? = when (domain) {
            "lock" -> if (on) "unlocking" else "locking"
            "cover" -> if (on) "opening" else "closing"
            "climate", "media_player" -> null
            else -> if (on) "on" else "off"
        }
    }
}
