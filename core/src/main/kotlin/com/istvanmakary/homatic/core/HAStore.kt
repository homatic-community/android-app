package com.istvanmakary.homatic.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.UUID

/** One long-term statistics row. */
data class StatPoint(val start: Instant, val end: Instant, val values: Map<String, Double>) {
    operator fun get(type: String): Double? = values[type]
    val mean get() = values["mean"]
    val min get() = values["min"]
    val max get() = values["max"]
    val change get() = values["change"]

    companion object {
        fun from(j: JSON): StatPoint? {
            val s = j["start"].double ?: return null
            val e = j["end"].double ?: s
            val v = listOf("mean", "min", "max", "change", "sum", "state").mapNotNull { k -> j[k].double?.let { k to it } }.toMap()
            return StatPoint(Instant.ofEpochMilli(s.toLong()), Instant.ofEpochMilli(e.toLong()), v)
        }
    }
}

/** One `logbook/get_events` row: a state change (`state`) or an event (`message`), plus what caused it. */
data class LogbookEntry(
    val id: String = UUID.randomUUID().toString(),
    val `when`: Instant,
    val entityID: String?,
    val state: String?,
    val message: String?,
    val contextUserID: String?,
    val contextEventType: String?,
    val contextDomain: String?,
    val contextService: String?,
    val contextEntityID: String?,
    /** Automation / scheduler / device name of the cause. */
    val contextName: String?,
    val contextState: String?,
) {
    companion object {
        fun from(j: JSON): LogbookEntry? {
            val t = j["when"].double ?: return null
            return LogbookEntry(
                `when` = epochSeconds(t), entityID = j["entity_id"].string, state = j["state"].string, message = j["message"].string,
                contextUserID = j["context_user_id"].string, contextEventType = j["context_event_type"].string,
                contextDomain = j["context_domain"].string, contextService = j["context_service"].string,
                contextEntityID = j["context_entity_id"].string,
                contextName = j["context_entity_id_name"].string ?: j["context_name"].string, contextState = j["context_state"].string,
            )
        }
    }
}

/** A user action that failed: shown as a snackbar. */
data class ActionError(val title: String, val message: String, val autoDismiss: Boolean = true, val id: String = UUID.randomUUID().toString())

data class DashboardInfo(
    val urlPath: String?,
    val title: String,
    val icon: String?,
    val showInSidebar: Boolean = true,
    val kind: Kind = Kind.lovelace,
) {
    enum class Kind { lovelace, music }
    val id: String get() = if (kind == Kind.music) "_music" else urlPath ?: "_default"
}

fun epochSeconds(t: Double): Instant = Instant.ofEpochSecond(t.toLong(), ((t - t.toLong()) * 1e9).toLong())

private val iso = DateTimeFormatter.ISO_INSTANT

/**
 * Entities, dashboards, the signed-in user and the data queries (history, statistics, logbook) on top of [HAConnection].
 * Mutated only on the connection's confined dispatcher. UI-only parts (music, cameras, plugins, widget sync) hang off
 * the hooks below and live in their own modules.
 */
class HAStore(val connection: HAConnection) {
    private val entities = HashMap<String, EntityModel>()

    private val _epoch = MutableStateFlow(0)
    /** Bumped on every successful (re)connect; views key their subscriptions on it. */
    val epoch: StateFlow<Int> = _epoch.asStateFlow()
    private val _configVersions = MutableStateFlow<Map<String, Int>>(emptyMap())
    /** Bumped per dashboard when HA reports a saved config (lovelace_updated): the screen reloads itself. */
    val configVersions: StateFlow<Map<String, Int>> = _configVersions.asStateFlow()
    private val _dashboards = MutableStateFlow<List<DashboardInfo>>(emptyList())
    val dashboards: StateFlow<List<DashboardInfo>> = _dashboards.asStateFlow()
    private val _entityIDs = MutableStateFlow<List<String>>(emptyList())
    val entityIDs: StateFlow<List<String>> = _entityIDs.asStateFlow()

    data class User(val id: String?, val name: String, val isAdmin: Boolean, val isOwner: Boolean) {
        val role: String get() = if (isOwner) tr("Owner") else if (isAdmin) tr("Administrator") else tr("User")
    }
    private val _user = MutableStateFlow(User(null, "", isAdmin = false, isOwner = false))
    val user: StateFlow<User> = _user.asStateFlow()

    /** Music Assistant: config entry, its `media_player`s, and each player's "favourite current song" button. */
    data class MusicInfo(val entryID: String? = null, val players: List<String> = emptyList(), val favouriteButton: Map<String, String> = emptyMap(), val addonSlug: String? = null) {
        /** The native Music screen is offered: MA is loaded and has players. */
        val available: Boolean get() = entryID != null && players.isNotEmpty()
    }
    private val _music = MutableStateFlow(MusicInfo())
    val music: StateFlow<MusicInfo> = _music.asStateFlow()

    private val _slow = MutableStateFlow<Set<String>>(emptySet())
    /** Action sources whose call has been running for over 300 ms: their card shows a spinner. */
    val slow: StateFlow<Set<String>> = _slow.asStateFlow()
    private val _toast = MutableStateFlow<ActionError?>(null)
    /** The last failed action (one snackbar at a time). */
    val toast: StateFlow<ActionError?> = _toast.asStateFlow()
    private val inFlight = HashMap<String, Int>()
    /** Hidden or diagnostic / config entities (registry): left out of the shortcut / widget catalog. */
    private var secondaryEntities: Set<String> = emptySet()

    /** Entity registry rows that plugins look entities up by (`entities.devices` grants, `useDevice`). */
    data class RegistryEntry(val deviceID: String?, val translationKey: String?, val platform: String?)

    /** entity id → its registry device, translation key and integration (from `list_for_display`). */
    @Volatile var registry: Map<String, RegistryEntry> = emptyMap(); private set

    /** After every connect (catalog save, widget sync). */
    var onSynced: (suspend (HAStore) -> Unit)? = null
    /** Entities that changed (widget sync, ongoing notification). */
    var onChanged: ((List<String>) -> Unit)? = null
    /** Haptic / sound for a failed action. */
    var onActionFailed: (() -> Unit)? = null

    init { connection.onConnected = { didConnect() } }

    val credentials: Credentials get() = connection.credentials

    fun start() = connection.start()

    fun dismissToast() { _toast.value = null }

    /** Hard refresh: new connection, fresh states, dashboard list, configs. Waits up to 10 s for the new epoch. */
    suspend fun hardRefresh() {
        val old = _epoch.value
        connection.restart()
        withTimeoutOrNull(10_000) { _epoch.first { it != old } }
    }

    /** Always returns a model (placeholder until data arrives) so views can collect it. */
    fun entity(id: String): EntityModel = synchronized(entities) { entities.getOrPut(id) { EntityModel(id) } }

    fun isSecondary(id: String) = id in secondaryEntities

    fun existingEntity(id: String): Entity? = synchronized(entities) { entities[id] }?.value?.takeIf { it.exists }

    fun allEntities(): List<Entity> = synchronized(entities) { entities.values.map { it.value } }.filter { it.exists }

    private suspend fun didConnect() {
        try {
            connection.subscribe(jsonOf("type" to "subscribe_entities")) { applyEntityEvent(it) }
        } catch (e: CancellationException) { throw e } catch (e: Throwable) {
            AppLog.connection.error("subscribe_entities failed: ${e.message}")
        }
        runCatching {
            connection.subscribe(jsonOf("type" to "subscribe_events", "event_type" to "lovelace_updated")) { ev ->
                val key = ev["data"]["url_path"].string ?: "lovelace"
                _configVersions.update { it + (key to ((it[key] ?: 0) + 1)) }
            }
        }
        loadCurrentUser()
        loadDisplayPrecision()
        loadDashboards()
        _epoch.update { it + 1 }
        onSynced?.invoke(this)
    }

    /** Compressed state format: a = full adds, c = diffs (+ / -), r = removals. Public for MockBackend parity tests. */
    fun applyEntityEvent(ev: JSON) {
        var added = false
        ev["a"].obj?.forEach { (id, s) ->
            val m = entity(id)
            if (!m.value.exists) added = true
            m.update { e ->
                val lc = s["lc"].double?.let(::epochSeconds) ?: e.lastChanged
                e.copy(exists = true, state = s["s"].string ?: "unknown", attributes = s["a"].obj ?: emptyMap(),
                    lastChanged = lc, lastUpdated = s["lu"].double?.let(::epochSeconds) ?: lc)
            }
        }
        ev["c"].obj?.forEach { (id, diff) ->
            entity(id).update { e0 ->
                var e = e0
                diff["+"]?.let { plus ->
                    plus["s"].string?.let { if (it != e.state) e = e.copy(state = it) }
                    plus["a"].obj?.let { a -> e = e.copy(attributes = e.attributes + a) }
                    plus["lc"].double?.let { val t = epochSeconds(it); e = e.copy(lastChanged = t, lastUpdated = t) }
                    plus["lu"].double?.let { e = e.copy(lastUpdated = epochSeconds(it)) }
                }
                diff["-"]["a"].array?.mapNotNull { it.string }?.let { gone -> e = e.copy(attributes = e.attributes - gone.toSet()) }
                e
            }
        }
        ev["r"].array?.mapNotNull { it.string }?.forEach { id ->
            synchronized(entities) { entities[id] }?.update { it.copy(exists = false, state = "unavailable") }
            added = true
        }
        if (added) _entityIDs.value = synchronized(entities) { entities.values.filter { it.value.exists }.map { it.id } }.sorted()
        val changed = (ev["a"].obj?.keys.orEmpty() + ev["c"].obj?.keys.orEmpty()).toList()
        if (changed.isNotEmpty()) onChanged?.invoke(changed)
    }

    private suspend fun loadCurrentUser() {
        val u = runCatching { connection.command(jsonOf("type" to "auth/current_user")) }.getOrNull() ?: return
        _user.value = User(u["id"].string, u["name"].string ?: "", u["is_admin"].bool ?: false, u["is_owner"].bool ?: false)
    }

    /** The user's picture: `entity_picture` of the person linked to them (absolute URL over the current route). */
    fun userPicture(): String? {
        val uid = _user.value.id ?: return null
        val person = personFor(uid) ?: return null
        return person.attributes["entity_picture"].string?.let { connection.absolute(it) }
    }

    private fun personFor(userID: String): Entity? =
        _entityIDs.value.asSequence().filter { it.startsWith("person.") }.map { entity(it).value }
            .firstOrNull { it.attributes["user_id"].string == userID }

    /** Display name of a HA user via the `person` that links it (no admin rights needed, unlike `config/auth/list`). */
    fun personName(userID: String): String? = personFor(userID)?.name

    private suspend fun loadDisplayPrecision() {
        val r = runCatching { connection.command(jsonOf("type" to "config/entity_registry/list_for_display")) }.getOrNull() ?: return
        val players = mutableListOf<String>()
        val playerByDevice = HashMap<String, String>()
        val buttonByDevice = HashMap<String, String>()
        val secondary = HashSet<String>()
        val reg = HashMap<String, RegistryEntry>()
        for (e in r["entities"].array.orEmpty()) {
            val id = e["ei"].string ?: continue
            reg[id] = RegistryEntry(e["di"].string, e["tk"].string, e["pl"].string)
            e["dp"].int?.let { dp -> entity(id).update { it.copy(displayPrecision = dp) } }
            if (e["hb"] != null || e["ec"] != null) secondary += id
            if (e["pl"].string != "music_assistant") continue
            if (id.startsWith("media_player.")) {
                players += id
                e["di"].string?.let { playerByDevice[it] = id }
            } else if (id.startsWith("button.") && (id.endsWith("_favourite_current_song") || e["tk"].string == "favorite_now_playing")) {
                e["di"].string?.let { buttonByDevice[it] = id }
            }
        }
        secondaryEntities = secondary
        registry = reg
        _music.update { it.copy(players = players, favouriteButton = buttonByDevice.mapNotNull { (di, b) -> playerByDevice[di]?.let { p -> p to b } }.toMap()) }
    }

    /** Dashboards in the user's HA sidebar order (frontend user data "sidebar"); hidden ones last. */
    private suspend fun loadDashboards() {
        val list = mutableListOf<DashboardInfo>()
        runCatching { connection.command(jsonOf("type" to "lovelace/dashboards/list")) }.getOrNull()?.array?.forEach { d ->
            val path = d["url_path"].string ?: return@forEach
            list += DashboardInfo(path, d["title"].string ?: path, d["icon"].string, d["show_in_sidebar"].bool ?: true)
        }
        if (list.none { it.urlPath == "lovelace" }) list.add(0, DashboardInfo(null, tr("Overview"), "mdi:view-dashboard"))
        // Music Assistant → native "Music" screen, under the MA panel's slug so the sidebar order places it.
        val entries = runCatching { connection.command(jsonOf("type" to "config_entries/get", "domain" to "music_assistant")) }.getOrNull()
        val entryID = entries.array?.firstOrNull { it["state"].string == "loaded" }?.get("entry_id").string
        _music.update { it.copy(entryID = entryID) }
        if (_music.value.available) {
            val panels = runCatching { connection.command(jsonOf("type" to "get_panels")) }.getOrNull()
            val addon = panels.obj?.keys?.sorted()?.firstOrNull { it.endsWith("music_assistant") }
            list += DashboardInfo(addon ?: "music-assistant", tr("Music"), "mdi:music", kind = DashboardInfo.Kind.music)
            // An ingress panel's path is the add-on slug. No panel: MA runs outside HA (no ingress) → HA services only.
            _music.update { it.copy(addonSlug = addon) }
        }
        val sidebar = runCatching { connection.command(jsonOf("type" to "frontend/get_user_data", "key" to "sidebar")) }.getOrNull()
        val order = sidebar["value"]["panelOrder"].array.orEmpty().mapNotNull { it.string }
        val hidden = sidebar["value"]["hiddenPanels"].array.orEmpty().mapNotNull { it.string }.toSet()
        _dashboards.value = DashboardOrder.sort(list, order, hidden)
    }

    /**
     * A dashboard with no stored config (the default one nobody took control of) is what the frontend generates with
     * the `original-states` strategy, so it comes back as that.
     */
    suspend fun dashboardConfig(urlPath: String?): JSON =
        try {
            connection.command(jsonOf("type" to "lovelace/config", "force" to false, "url_path" to urlPath))
        } catch (_: HAError.ConfigNotFound) {
            jsonOf("strategy" to jsonOf("type" to "original-states"))
        }

    /**
     * What [com.istvanmakary.homatic.core.lovelace.DefaultDashboard.generate] builds the `original-states` dashboard from:
     * states, registries, integration titles in the app's language, energy prefs. A failed part is left empty – the
     * dashboard is then just plainer.
     */
    suspend fun defaultDashboardInput(): JSON = kotlinx.coroutines.coroutineScope {
        val language = if (java.util.Locale.getDefault().language == "hu") "hu" else "en"
        suspend fun cmd(vararg p: Pair<String, Any?>) = runCatching { connection.command(jsonOf(*p)) }.getOrNull()
        val reg = async { cmd("type" to "config/entity_registry/list_for_display") }
        val areas = async { cmd("type" to "config/area_registry/list") }
        val devices = async { cmd("type" to "config/device_registry/list") }
        val titles = async { cmd("type" to "frontend/get_translations", "language" to language, "category" to "title") }
        val energy = async { cmd("type" to "energy/get_prefs") }
        val states = entityIDs.value.associateWith { id -> entity(id).value.let { jsonOf("s" to it.state, "a" to it.attributes) } }
        val byDomain = titles.await()["resources"].obj.orEmpty().mapNotNull { (k, v) ->
            val parts = k.split('.')
            if (parts.size == 3 && parts[0] == "component" && parts[2] == "title") parts[1] to v else null
        }.toMap()
        jsonOf(
            "states" to states, "entities" to (reg.await()["entities"] ?: emptyList<Any>()), "areas" to (areas.await() ?: emptyList<Any>()),
            "devices" to (devices.await() ?: emptyList<Any>()), "titles" to byDomain, "energy" to energy.await(),
            "strings" to mapOf("helpers" to tr("Helpers"), "energy" to tr("Energy distribution today"), "device" to tr("Unnamed device")),
        )
    }

    /**
     * What [com.istvanmakary.homatic.core.lovelace.AreaStrategies] builds the `areas` / `home` dashboards from: the default
     * dashboard's input plus floors, the usage predictions (home only; null when the integration isn't loaded), the
     * strategy config and headings.
     */
    suspend fun areaStrategyInput(strategy: JSON, predictions: Boolean): JSON = kotlinx.coroutines.coroutineScope {
        suspend fun cmd(vararg p: Pair<String, Any?>) = runCatching { connection.command(jsonOf(*p)) }.getOrNull()
        val floors = async { cmd("type" to "config/floor_registry/list") }
        val predicted = async { if (predictions) cmd("type" to "usage_prediction/common_control") else null }
        val name = user.value.name.split(' ').firstOrNull().orEmpty()
        val strings = mapOf(
            "areas" to tr("Areas"), "other_areas" to tr("Other areas"), "lights" to tr("Lights"), "covers" to tr("Covers"),
            "climate" to tr("Climate"), "media_players" to tr("Media players"), "security" to tr("Security"),
            "actions" to tr("Actions"), "others" to tr("Others"), "devices" to tr("Devices"), "favorites" to tr("Favorites"),
            "summaries" to tr("Summaries"), "weather" to tr("Weather"),
            "welcome" to if (name.isEmpty()) tr("Welcome") else tr("Welcome %@", name),
            "welcome_title" to tr("No devices here yet"),
            "welcome_content" to tr("Add lights, switches, sensors, or other smart home devices to get started."),
            "scenes" to tr("Scenes"), "automations" to tr("Automations"), "unnamed_device" to tr("Unnamed device"),
            "on" to tr("On"), "off" to tr("Off"), "other_media_players" to tr("Other media players"),
            "no_devices_title" to tr("This is a blank canvas"),
            "no_devices_content" to tr("Add your smart lights, switches, or sensors to this area to get started."),
            "all_organized_title" to tr("All devices are organized"),
            "all_organized_content" to tr("There are no unassigned devices left. All devices are organized into areas."),
        )
        (defaultDashboardInput() as kotlinx.serialization.json.JsonObject).with(
            "floors" to (floors.await() ?: emptyList<Any>()), "predicted" to predicted.await()?.get("entities"),
            "config" to strategy, "strings" to strings,
        )
    }

    suspend fun history(entityIDs: List<String>, hours: Double): Map<String, List<Pair<Instant, String>>> {
        val end = Clock.now()
        return history(entityIDs, end.minusMillis((hours * 3_600_000).toLong()), end)
    }

    suspend fun history(entityIDs: List<String>, start: Instant, end: Instant): Map<String, List<Pair<Instant, String>>> {
        val r = connection.command(jsonOf(
            "type" to "history/history_during_period", "start_time" to iso.format(start), "end_time" to iso.format(end),
            "entity_ids" to entityIDs, "minimal_response" to true, "no_attributes" to true, "significant_changes_only" to false,
        ))
        return r.obj.orEmpty().mapValues { (_, arr) ->
            arr.array.orEmpty().mapNotNull { p ->
                val s = p["s"].string ?: return@mapNotNull null
                val t = p["lu"].double ?: p["lc"].double ?: return@mapNotNull null
                epochSeconds(t) to s
            }
        }
    }

    /** One entity's history with attributes: heavier than [history], so only for a single entity. */
    suspend fun historyWithAttributes(entityID: String, start: Instant, end: Instant): List<Triple<Instant, String, Map<String, JSON>>> {
        val r = connection.command(jsonOf(
            "type" to "history/history_during_period", "start_time" to iso.format(start), "end_time" to iso.format(end),
            "entity_ids" to listOf(entityID), "minimal_response" to true, "no_attributes" to false, "significant_changes_only" to false,
        ))
        return r[entityID].array.orEmpty().mapNotNull { p ->
            val s = p["s"].string ?: return@mapNotNull null
            val t = p["lu"].double ?: p["lc"].double ?: return@mapNotNull null
            Triple(epochSeconds(t), s, p["a"].obj ?: emptyMap())
        }
    }

    /** Long-term statistics. `period`: 5minute, hour, day, week, month; `types`: mean, min, max, change, sum, state. */
    suspend fun statistics(ids: List<String>, start: Instant, end: Instant? = null, period: String, types: List<String>): Map<String, List<StatPoint>> {
        val msg = jsonOf(
            "type" to "recorder/statistics_during_period", "start_time" to iso.format(start),
            "statistic_ids" to ids, "period" to period, "types" to types,
        ).let { if (end != null) it.with("end_time" to iso.format(end)) else it }
        return connection.command(msg).obj.orEmpty().mapValues { (_, arr) -> arr.array.orEmpty().mapNotNull(StatPoint::from) }
    }

    /** Logbook entries for one entity, newest first. */
    suspend fun logbook(entityID: String, hours: Double): List<LogbookEntry> {
        val end = Clock.now()
        return logbook(listOf(entityID), end.minusMillis((hours * 3_600_000).toLong()), end).sortedByDescending { it.`when` }
    }

    /** Logbook entries of several entities in a window, oldest first (plugins' `useLogbook`). */
    suspend fun logbook(entityIDs: List<String>, start: Instant, end: Instant): List<LogbookEntry> {
        val r = connection.command(jsonOf(
            "type" to "logbook/get_events", "start_time" to iso.format(start), "end_time" to iso.format(end), "entity_ids" to entityIDs,
        ))
        return r.array.orEmpty().mapNotNull(LogbookEntry::from).sortedBy { it.`when` }
    }

    /** Fire-and-forget (sliders, music): no spinner, no error snackbar. */
    fun callService(domain: String, service: String, entityID: String? = null, data: Map<String, JSON> = emptyMap()) {
        connection.scope.launch { connection.callService(domain, service, entityID, data) }
    }

    /**
     * A user action: `source` shows a spinner once it runs over 300 ms (waiting for a connection included), a failure
     * becomes a snackbar titled `label`.
     */
    fun run(source: String, label: String, op: suspend () -> Unit) {
        connection.scope.launch {
            inFlight[source] = (inFlight[source] ?: 0) + 1
            val timer = launch {
                delay(300)
                if ((inFlight[source] ?: 0) > 0) _slow.update { it + source }
            }
            try {
                op()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _toast.value = ActionError(label, e.message ?: Telemetry.kind(e))
                Telemetry.signal("Action.failed", mapOf("kind" to Telemetry.kind(e)))
                onActionFailed?.invoke()
            } finally {
                timer.cancel()
                val left = (inFlight[source] ?: 1) - 1
                if (left <= 0) { inFlight.remove(source); _slow.update { it - source } } else inFlight[source] = left
            }
        }
    }

    /** A service call run as a user action ([run]); `source` defaults to the entity, `label` to its name. */
    fun perform(domain: String, service: String, entityID: String? = null, data: Map<String, JSON> = emptyMap(), source: String? = null, label: String? = null) {
        val what = "$domain.$service"
        run(source ?: entityID ?: what, label ?: entityID?.let { entity(it).value.name } ?: what) {
            connection.performService(domain, service, entityID, data)
        }
    }

    fun toggle(e: Entity, source: String? = null) {
        val s = EntityService.toggle(e.domain, e.state)
        perform(s.domain, s.service, e.id, source = source)
    }

    /** Shown in tests / stories: a failure that never auto-dismisses. */
    fun showToast(error: ActionError) { _toast.value = error }

    /** Gallery stories: pending spinners the screenshot runner can't tap into existence. */
    fun presetSlow(sources: Set<String>) { _slow.value = sources }
}

/**
 * Dashboard order. [sort]: the HA sidebar's (frontend user data "sidebar"): listed panels by their position, unlisted
 * after them in server order, hidden ones last. [apply] / [tabs]: the app's own order (kept on the device only, HA
 * isn't touched); empty = the HA sidebar order.
 */
object DashboardOrder {
    /** The bottom bar's size (iOS `RootView.maxDashboardTabs`). */
    const val MAX_TABS = 4

    /** The saved order's stored form: one dashboard id per line. */
    fun ids(raw: String): List<String> = raw.split('\n').filter { it.isNotEmpty() }

    /** Saved ids first in their order; new / unknown dashboards after them, in HA order. */
    fun apply(dashboards: List<DashboardInfo>, raw: String): List<DashboardInfo> {
        val saved = ids(raw)
        if (saved.isEmpty()) return dashboards
        val rank = HashMap<String, Int>()
        saved.forEachIndexed { i, id -> rank.putIfAbsent(id, i) }
        return dashboards.withIndex().sortedWith(compareBy({ rank[it.value.id] ?: Int.MAX_VALUE }, { it.index })).map { it.value }
    }

    /** Bottom bar: the first few dashboards that are shown in the HA sidebar. */
    fun tabs(ordered: List<DashboardInfo>, max: Int = MAX_TABS): List<DashboardInfo> = ordered.filter { it.showInSidebar }.take(max)

    fun sort(list: List<DashboardInfo>, order: List<String>, hidden: Set<String>): List<DashboardInfo> {
        val marked = list.map { d -> if ((d.urlPath ?: "lovelace") in hidden) d.copy(showInSidebar = false) else d }
        fun rank(d: DashboardInfo): Int = if (!d.showInSidebar) 10_000 else order.indexOf(d.urlPath ?: "lovelace").let { if (it < 0) 1_000 else it }
        return marked.withIndex().sortedWith(compareBy({ rank(it.value) }, { it.index })).map { it.value }
    }
}
