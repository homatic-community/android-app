package com.istvanmakary.homatic.core.music

import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.HAError
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.isNull
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import java.text.Collator
import java.util.WeakHashMap
import kotlin.math.roundToLong

/** Small device-local settings of the music screens (iOS `UserDefaults`); the app backs it with SharedPreferences. */
interface MusicPrefs {
    fun string(key: String): String?
    fun list(key: String): List<String>?
    fun put(key: String, value: String)
    fun put(key: String, value: List<String>)
    fun remove(key: String)

    class Memory : MusicPrefs {
        private val map = HashMap<String, Any>()
        @Synchronized override fun string(key: String) = map[key] as? String
        @Suppress("UNCHECKED_CAST")
        @Synchronized override fun list(key: String) = map[key] as? List<String>
        @Synchronized override fun put(key: String, value: String) { map[key] = value }
        @Synchronized override fun put(key: String, value: List<String>) { map[key] = value }
        @Synchronized override fun remove(key: String) { map.remove(key) }
    }
}

/** What a speaker plays right now, found in a track list: item id, playing (true) or paused, provider domain. */
data class CurrentTrack(val id: String, val playing: Boolean, val source: String?)

/** Music Assistant shelves: (title, items). */
data class MAShelf(val title: String, val items: List<MAItem>)

/** Live position: `media_position` at `media_position_updated_at`, running while playing. */
object MediaClock {
    fun position(e: Entity, nowMillis: Long): Double? {
        val pos = e.attributes["media_position"].double ?: return null
        if (e.state != "playing") return pos
        val s = e.attributes["media_position_updated_at"].string ?: return pos
        val t = runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull() ?: return pos
        val p = pos + (nowMillis - t) / 1000.0
        return minOf(p, e.attributes["media_duration"].double ?: p)
    }

    /** The seek position inside the track; a stale or broken value never leaves it. */
    fun clamp(v: Double, duration: Double): Double = if (v.isFinite()) minOf(maxOf(v, 0.0), duration) else 0.0

    fun format(seconds: Double): String {
        val s = maxOf(0, seconds.toInt())
        return if (s >= 3600) String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format("%d:%02d", s / 60, s % 60)
    }
}

/**
 * Music Assistant: its own API through HA ingress when reachable (quality, recommendations, hidden players),
 * HA services otherwise. Playback always goes through HA services on the chosen `media_player`.
 * One per store ([of]); the state the screens show is in StateFlows, [changes] fires on any of it (and on the players' own
 * entity updates) so a composable can re-read the derived values below.
 */
class MusicModel(val store: HAStore, private val prefs: MusicPrefs = MusicPrefs.Memory()) {
    val api = MAClient(store.connection)
    private var persist = true

    private val _selectedID = MutableStateFlow(prefs.string("music_player") ?: "")
    /** Selected (target) player; empty → best guess. */
    val selectedID: StateFlow<String> = _selectedID.asStateFlow()
    fun select(id: String) { _selectedID.value = id; if (persist) prefs.put("music_player", id) }

    private val _hidden = MutableStateFlow(prefs.list("music_hidden_sources").orEmpty().toSet())
    /**
     * Provider instances switched off in the music settings: the home page and the library leave them out (search doesn't).
     * Stored per phone; new providers show up switched on.
     */
    val hiddenSources: StateFlow<Set<String>> = _hidden.asStateFlow()
    fun setSource(id: String, shown: Boolean) {
        _hidden.update { if (shown) it - id else it + id }
        if (persist) prefs.put("music_hidden_sources", _hidden.value.sorted())
    }

    private val _recent = MutableStateFlow(prefs.list("music_recent_searches").orEmpty())
    val recentSearches: StateFlow<List<String>> = _recent.asStateFlow()

    private val _providers = MutableStateFlow<List<MAProvider>>(emptyList())
    /** MA's music providers (`providers`), in MA's order. */
    val providers: StateFlow<List<MAProvider>> = _providers.asStateFlow()

    private val _maPlayers = MutableStateFlow<Map<String, JSON>>(emptyMap())
    /** MA players by player id (`players/all`). */
    val maPlayers: StateFlow<Map<String, JSON>> = _maPlayers.asStateFlow()
    private val _playerIDs = MutableStateFlow<Map<String, String>>(emptyMap())

    private val _icons = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Provider logos (`providers/icon`, data URIs) by domain; asked once per domain. */
    val providerIcons: StateFlow<Map<String, String>> = _icons.asStateFlow()
    private val iconsAsked = HashSet<String>()

    @Volatile private var apiFailedAt: Long? = null
    @Volatile private var apiEpoch = -1

    /** Haptic tick for user actions (the app installs it; :core has none). */
    @Volatile var onHaptic: (() -> Unit)? = null

    /** Catalog / tests: a fixed player / source choice that never touches the real settings. */
    fun preset(selected: String, hidden: Set<String>) {
        persist = false
        _selectedID.value = selected
        _hidden.value = hidden
    }

    /** Fires whenever anything the derived values depend on changed. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val changes: Flow<Unit> = combine(listOf<Flow<Any?>>(store.music, _selectedID, _hidden, _recent, _providers, _maPlayers, _playerIDs, _icons)) { }
        .flatMapLatest {
            val ids = store.music.value.players
            if (ids.isEmpty()) flowOf(Unit) else combine(ids.map { store.entity(it).flow }) { }
        }.map { }

    /** [changes] as a counter, so a composable can collect it into state (equal `Unit`s would not recompose). */
    val version: Flow<Int> = changes.scan(0) { n, _ -> n + 1 }

    /** HA reconnected (maybe over another route): a new ingress socket next time. */
    fun reset(addonSlug: String?) {
        api.addonSlug = addonSlug
        api.reset()
        apiFailedAt = null
    }

    /** MA API call; null when it isn't reachable (then the caller falls back to HA services). Retries after a minute. */
    private suspend fun <T> viaAPI(f: suspend () -> T): T? {
        if (apiEpoch != store.epoch.value) {
            // Reconnected, maybe over another route: forget the old socket.
            apiEpoch = store.epoch.value
            reset(store.music.value.addonSlug)
        } else api.addonSlug = store.music.value.addonSlug
        if (!api.available) return null
        apiFailedAt?.let { if (System.currentTimeMillis() - it < 60_000) return null }
        return try { f() } catch (e: CancellationException) { throw e } catch (e: Throwable) {
            AppLog.actions.error("Music Assistant API: ${com.istvanmakary.homatic.core.Telemetry.describe(e)}")
            apiFailedAt = System.currentTimeMillis()
            null
        }
    }

    // MARK: - Players

    private fun musicEntities(): List<Entity> = store.music.value.players.mapNotNull { store.existingEntity(it) }

    /**
     * MA players shown in the picker, by name – without the ones MA hides (unavailable, disabled…) and without the
     * members of a group: a group is its leader ("Nappali + Konyha").
     */
    val players: List<Entity> get() = sortedByName(musicEntities().filter { !isHidden(it) })

    private fun isHidden(e: Entity): Boolean {
        if (e.isUnavailable) return true
        if (leader(e).id != e.id) return true
        if (!knowsMAPlayers) return false
        // Not an MA player (e.g. a leftover dashboard cast entity of the integration).
        val p = maPlayer(e) ?: return true
        val rules = p["hide_player_in_ui"].array.orEmpty().mapNotNull { it.string }.toSet()
        if (p["enabled"].bool == false || p["hide_in_ui"].bool == true || "always" in rules) return true
        if ("when_group_active" in rules) {
            val g = p["active_group"]
            if (g != null && !g.isNull) return true
        }
        return false
    }

    /** Single speakers (no MA group players), available, by name – the settings' volume and grouping lists. */
    val speakers: List<Entity> get() = sortedByName(musicEntities().filter { e ->
        if (e.isUnavailable) return@filter false
        val p = maPlayer(e) ?: return@filter !knowsMAPlayers
        val rules = p["hide_player_in_ui"].array.orEmpty().mapNotNull { it.string }
        p["type"].string != "group" && p["enabled"].bool != false && p["hide_in_ui"].bool != true && "always" !in rules
    })

    private fun sortedByName(list: List<Entity>): List<Entity> = list.sortedWith { a, b -> standardCompare(a.name, b.name) }

    private fun maPlayer(e: Entity): JSON? = _playerIDs.value[e.id]?.let { _maPlayers.value[it] }

    /** MA's player list and the entity ↔ player mapping are both in – until then HA's own data decides. */
    private val knowsMAPlayers: Boolean get() = _maPlayers.value.isNotEmpty() && _playerIDs.value.isNotEmpty()

    /** The saved player (its group's leader when it's been grouped) if it's still there, else one that's playing, else the first. */
    val player: Entity? get() {
        val sel = _selectedID.value
        store.existingEntity(sel)?.let { p -> if (!p.isUnavailable && p.id in store.music.value.players) return leader(p) }
        val list = players
        return list.firstOrNull { it.state == "playing" } ?: list.firstOrNull()
    }

    /**
     * Where the selected speaker is in a track list (album / playlist page): `media_content_id` is the MA uri of the
     * playing track – matched by uri or provider mapping, else by title (+ artist; Spotify Connect, HA-only players).
     * Null when it isn't playing / paused or the track isn't in the list.
     */
    fun current(tracks: List<MAItem>): CurrentTrack? {
        val p = player ?: return null
        if (p.state != "playing" && p.state != "paused") return null
        val cid = p.attributes["media_content_id"].string ?: ""
        val ref = MAItem(uri = cid, type = "track", name = "").ref
        var hit = tracks.firstOrNull { t -> t.uri == cid || (ref != null && (t.ref == ref || ref in t.mappings)) }
        val title = p.attributes["media_title"].string
        if (hit == null && !title.isNullOrEmpty()) {
            val artist = (p.attributes["media_artist"].string ?: "").split("/").firstOrNull { it.isNotEmpty() } ?: ""
            hit = tracks.firstOrNull { t ->
                t.name.equals(title, ignoreCase = true) && (artist.isEmpty() || (t.subtitle ?: "").contains(artist, ignoreCase = true))
            }
        }
        // MA uris name the provider instance; Spotify Connect & co. say "spotify:track:…".
        val source = ref?.let { domain(it.first) }
            ?: if (cid.contains(':')) cid.takeWhile { it != ':' }.replace("x-sonos-", "") else null
        return hit?.let { CurrentTrack(it.id, p.state == "playing", source?.takeIf { s -> s != "library" }) }
    }

    /** MA's player list + which HA entity is which player; MA's providers. */
    suspend fun refreshPlayers() {
        // New players (or the list arriving after the first call) get their MA id too.
        val missing = store.music.value.players.filter { it !in _playerIDs.value }
        if (missing.isNotEmpty()) {
            val r = try { store.connection.command(jsonOf("type" to "config/entity_registry/get_entries", "entity_ids" to missing)) }
            catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            r.obj?.let { entries ->
                _playerIDs.update { old -> old + entries.mapNotNull { (id, e) -> e["unique_id"].string?.let { id to it } } }
            }
        }
        viaAPI { api.command("players/all") }?.array?.let { list ->
            _maPlayers.value = LinkedHashMap<String, JSON>().apply { list.forEach { p -> p["player_id"].string?.let { putIfAbsent(it, p) } } }
        }
        loadProviders()
    }

    private suspend fun loadProviders() {
        val list = viaAPI { api.command("providers") }?.array ?: return
        _providers.value = list.mapNotNull { p ->
            if (p["type"].string != "music") return@mapNotNull null
            val id = p["instance_id"].string ?: return@mapNotNull null
            val domain = p["domain"].string ?: id
            val name = p["name"].string ?: ""
            MAProvider(id, domain, name.ifEmpty { MAItem.providerName(domain) })
        }
    }

    // MARK: - Groups

    /** HA `group_members`: leader first; a lone speaker reports nothing or only itself. */
    private fun memberIDs(e: Entity): List<String> {
        val m = e.attributes["group_members"].array.orEmpty().mapNotNull { it.string }
        return if (m.size > 1) m else emptyList()
    }

    /** The player leading `e`'s group – `e` itself when it leads or isn't grouped. */
    fun leader(e: Entity): Entity {
        val own = memberIDs(e)
        own.firstOrNull()?.let { first -> return if (first != e.id) store.existingEntity(first) ?: e else e }
        // Integrations that list the members on the leader only.
        for (id in store.music.value.players) {
            if (id == e.id) continue
            val l = store.existingEntity(id) ?: continue
            val m = memberIDs(l)
            if (m.firstOrNull() == l.id && e.id in m) return l
        }
        return e
    }

    /** `leader`'s group, leader first (just `[leader]` when it plays alone). Unavailable members are left out. */
    fun groupMembers(leader: Entity): List<Entity> {
        val ids = memberIDs(leader)
        if (ids.firstOrNull() != leader.id) return listOf(leader)
        return listOf(leader) + ids.drop(1).mapNotNull { store.existingEntity(it) }.filter { !it.isUnavailable }
    }

    /** "Nappali", "Nappali + Konyha", "Nappali + 2" (leader + the number of the others). */
    fun displayName(p: Entity): String {
        val others = groupMembers(p).drop(1)
        return when (others.size) {
            0 -> p.name
            1 -> "${p.name} + ${others.first().name}"
            else -> "${p.name} + ${others.size}"
        }
    }

    fun supportsGrouping(e: Entity): Boolean = ((e.attributes["supported_features"].int ?: 0) and GROUPING_FEATURE) != 0

    /**
     * Whether `a` can play in sync with `b`: both say they group (HA feature) and, when MA's player list is known,
     * MA lists `b` (or its provider) in `a`'s `can_group_with`. Checked live – no speaker brand is assumed.
     */
    fun canGroup(a: Entity, with: Entity): Boolean {
        if (a.id == with.id || !supportsGrouping(a) || !supportsGrouping(with)) return false
        if (!knowsMAPlayers) return true
        val pa = maPlayer(a) ?: return false
        val pb = _playerIDs.value[with.id] ?: return false
        val ok = pa["can_group_with"].array.orEmpty().mapNotNull { it.string }
        return pb in ok || _maPlayers.value[pb]?.get("provider").string?.let { it in ok } == true
    }

    /** Speakers that have at least one partner they can group with. */
    val groupableSpeakers: List<Entity> get() {
        val all = speakers
        return all.filter { a -> all.any { canGroup(a, it) } }
    }

    fun join(speaker: Entity, leader: Entity) {
        onHaptic?.invoke()
        store.callService("media_player", "join", leader.id, mapOf("group_members" to json(listOf(speaker.id))))
        refreshSoon()
    }

    fun unjoin(speaker: Entity) {
        onHaptic?.invoke()
        store.callService("media_player", "unjoin", speaker.id)
        refreshSoon()
    }

    /** MA's `can_group_with` / sync state after a (un)join settles. */
    private fun refreshSoon() {
        store.connection.scope.launch { delay(1_500); refreshPlayers() }
    }

    // MARK: - Sources

    /** "Bence Spotify" (MA's instance name), else the domain's name. */
    fun providerName(instance: String): String =
        _providers.value.firstOrNull { it.id == instance }?.name ?: MAItem.providerName(instance.split("-").firstOrNull { it.isNotEmpty() } ?: instance)

    /** Where an item comes from: "Bence Tidal", "Library · Anna Spotify"… */
    fun sourceLabel(item: MAItem): String? {
        val provider = item.ref?.first ?: return null
        val ids = if (provider == "library") item.mappings.map { it.first } else listOf(provider)
        val names = if (provider == "library") mutableListOf(tr("Library")) else mutableListOf()
        for (id in ids) {
            val n = providerName(id)
            if (n !in names) names += n
        }
        return names.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** "tidal--NjVUDYUZ" → "tidal". */
    fun domain(instance: String): String =
        _providers.value.firstOrNull { it.id == instance }?.domain ?: instance.split("--").first()

    /** Provider domains a track / album can be played from, in mapping order (the library itself left out). */
    fun sourceDomains(item: MAItem): List<String> {
        val provider = item.ref?.first ?: return emptyList()
        val ids = if (provider == "library") item.mappings.map { it.first } else listOf(provider)
        val out = mutableListOf<String>()
        for (d in ids.map(::domain)) if (d != "library" && d !in out) out += d
        return out
    }

    suspend fun loadProviderIcons(domains: List<String>) {
        for (d in domains) {
            if (!iconsAsked.add(d)) continue
            for (variant in listOf("monochrome", "default")) {
                val r = viaAPI { api.command("providers/icon", mapOf("provider" to JsonPrimitive(d), "variant" to JsonPrimitive(variant))) }
                val s = r.string
                if (s != null && s.startsWith("data:")) { _icons.update { it + (d to s) }; break }
            }
        }
    }

    /** A provider instance (or a bare domain, as some URIs carry) that isn't switched off. */
    fun isShown(provider: String): Boolean {
        val hidden = _hidden.value
        if (hidden.isEmpty()) return true
        if (provider in hidden) return false
        val instances = _providers.value.filter { it.domain == provider }
        return instances.isEmpty() || instances.any { it.id !in hidden }
    }

    /** The shown provider instances for MA's own filters (`provider` / `providers`); null when nothing is switched off. */
    private suspend fun shownProviderIDs(): List<String>? {
        val hidden = _hidden.value
        if (hidden.isEmpty()) return null
        if (_providers.value.isEmpty()) loadProviders()
        return _providers.value.filter { it.id !in hidden }.map { it.id }
    }

    /** A library item that's in a hidden and a shown provider plays from the shown one ("Anna Spotify", not "Bence Spotify"). */
    private fun playURI(item: MAItem): String {
        val t = item.mediaType
        if (_hidden.value.isEmpty() || item.ref?.first != "library" || t == null || item.mappings.none { !isShown(it.first) }) return item.uri
        val m = item.mappings.firstOrNull { isShown(it.first) } ?: return item.uri
        return "${m.first}://${t.raw}/${m.second}"
    }

    fun image(s: String?): String? {
        if (s.isNullOrEmpty()) return null
        if (s.startsWith("http")) return s
        if (s.startsWith("/")) return store.connection.absolute(s)
        return null
    }

    private val entry: String get() = store.music.value.entryID ?: throw HAError.Server(tr("Music Assistant is unavailable"))

    private fun items(j: JSON?): List<MAItem> = j.array.orEmpty().mapNotNull { MAItem.fromMA(it, ::image) }

    // MARK: - Browsing

    suspend fun search(query: String, types: List<MAMediaType>, libraryOnly: Boolean, limit: Int): Map<MAMediaType, List<MAItem>> {
        val args = mapOf("media_types" to json(types.map { it.raw }), "limit" to json(limit), "library_only" to json(libraryOnly))
        val r = viaAPI { api.command("music/search", args + ("search_query" to JsonPrimitive(query))) }
            ?: store.connection.callServiceResponse("music_assistant", "search",
                data = (args - "media_types") + mapOf("config_entry_id" to JsonPrimitive(entry), "name" to JsonPrimitive(query),
                    "media_type" to args.getValue("media_types")))
        return types.associateWith { items(r[it.resultKey]) }
    }

    /** Library items of the shown sources (see [hiddenSources]; MA filters, the HA services can't). */
    suspend fun library(type: MAMediaType, favorite: Boolean? = null, orderBy: String? = null, search: String? = null,
                        limit: Int = 50, offset: Int = 0): List<MAItem> {
        val data = LinkedHashMap<String, JSON>()
        data["limit"] = json(limit); data["offset"] = json(offset)
        favorite?.let { data["favorite"] = json(it) }
        orderBy?.let { data["order_by"] = json(it) }
        if (!search.isNullOrEmpty()) data["search"] = json(search)
        shownProviderIDs()?.let { data["provider"] = json(it) }
        viaAPI { api.command("music/${type.apiPlural}/library_items", data) }?.let { return items(it) }
        data.remove("provider")
        data["config_entry_id"] = json(entry)
        data["media_type"] = json(type.raw)
        val r = store.connection.callServiceResponse("music_assistant", "get_library", data = data)
        return items(r["items"])
    }

    /** Children of an album / playlist / podcast / folder. */
    suspend fun children(item: MAItem): List<MAItem> {
        viaAPI { apiChildren(item) }?.let { return it }
        val p = player ?: store.music.value.players.firstNotNullOfOrNull { store.existingEntity(it) }
            ?: throw HAError.Server(tr("No Music Assistant player"))
        val r = store.connection.browseMedia(p.id, item.uri, item.type)
        return r["children"].array.orEmpty().mapNotNull { MAItem.fromBrowse(it, ::image) }
    }

    private suspend fun apiChildren(item: MAItem): List<MAItem> {
        item.path?.let { path ->
            return items(api.command("music/browse", mapOf("path" to JsonPrimitive(path)))).filter { it.name != ".." }
        }
        val ref = item.ref ?: return emptyList()
        val args = mapOf("item_id" to JsonPrimitive(ref.second), "provider_instance_id_or_domain" to JsonPrimitive(ref.first))
        return when (item.mediaType) {
            MAMediaType.album -> items(api.command("music/albums/album_tracks", args + ("in_library_only" to JsonPrimitive(false))))
            MAMediaType.playlist -> items(api.command("music/playlists/playlist_tracks", args))
            MAMediaType.podcast -> items(api.command("music/podcasts/podcast_episodes", args))
            MAMediaType.audiobook -> emptyList()
            else -> throw HAError.Server(tr("Can't be expanded"))
        }
    }

    /** Artist page: tracks and albums – from the library entry and the streaming providers it maps to. */
    suspend fun artist(item: MAItem): Pair<List<MAItem>, List<MAItem>> {
        viaAPI { apiArtist(item) }?.let { return it }
        // HA services: albums through the media browser, tracks by name.
        var albums = runCatching { children(item) }.getOrNull()?.filter { it.canExpand }.orEmpty()
        val r = runCatching { search(item.name, if (albums.isEmpty()) listOf(MAMediaType.track, MAMediaType.album) else listOf(MAMediaType.track), false, 25) }.getOrNull()
        val byArtist = { i: MAItem -> (i.subtitle ?: "").contains(item.name, ignoreCase = true) }
        if (albums.isEmpty()) albums = r?.get(MAMediaType.album).orEmpty().filter(byArtist)
        return r?.get(MAMediaType.track).orEmpty().filter(byArtist) to albums
    }

    private suspend fun apiArtist(item: MAItem): Pair<List<MAItem>, List<MAItem>> {
        val refs = mutableListOf<Pair<String, String>>()
        item.ref?.let { refs += it }
        refs += item.mappings.filter { it !in refs }
        var tracks = emptyList<MAItem>()
        var albums = emptyList<MAItem>()
        for ((provider, id) in refs.take(3)) {
            val args = mapOf("item_id" to JsonPrimitive(id), "provider_instance_id_or_domain" to JsonPrimitive(provider), "in_library_only" to JsonPrimitive(false))
            val (tj, aj) = coroutineScope {
                val t = async { api.command("music/artists/artist_tracks", args) }
                val a = async { api.command("music/artists/artist_albums", args) }
                t.await() to a.await()
            }
            if (tracks.size < 10) tracks = tracks + items(tj).filter { n -> tracks.none { it.name == n.name } }
            albums = albums + items(aj).filter { n -> albums.none { it.name.equals(n.name, ignoreCase = true) } }
        }
        return tracks to albums
    }

    /** Streaming providers' recommendation shelves (Tidal mixes, "Because you listened…", new albums…). */
    suspend fun recommendations(): List<MAShelf> {
        val folders = viaAPI { api.command("music/recommendations") }?.array ?: return emptyList()
        val sources = folders.mapNotNull { it["provider"].string }
            .filter { it != "recommendations" && it != "musicbrainz" && it != "library" && isShown(it) }.toSet().sorted()
        val shelves = mutableListOf<MAShelf>()
        for (p in sources) {
            val list = viaAPI { api.command("music/browse", mapOf("path" to JsonPrimitive("$p://recommendations"))) }?.array ?: continue
            val subfolders = items(com.istvanmakary.homatic.core.json(list)).filter { it.path != null && it.name != ".." }
            val loaded = coroutineScope {
                subfolders.map { f -> async { runCatching { apiChildren(f) }.getOrDefault(emptyList()) } }.awaitAll()
            }
            loaded.forEachIndexed { i, l -> if (l.isNotEmpty()) shelves += MAShelf(subfolders[i].name, l) }
        }
        // Personal mixes first.
        return shelves.withIndex().sortedWith { a, b ->
            val ma = a.value.title.contains("mix", ignoreCase = true)
            val mb = b.value.title.contains("mix", ignoreCase = true)
            if (ma != mb) (if (ma) -1 else 1) else a.index.compareTo(b.index)
        }.map { it.value }
    }

    /**
     * MA's own shelves built from the library (`music/recommendations/items` of the "recommendations" provider), without
     * the ones the home page already has (recently played, favourite playlists / radio). MA filters them by source.
     */
    private val libraryShelfIDs: List<Pair<String, String>> get() = listOf(
        "in_progress" to tr("In progress"),
        "recent_tracks" to tr("Recent tracks"),
        "recent_artists" to tr("Recent artists"),
        "recently_added_albums" to tr("Recently added albums"),
        "recently_added_tracks" to tr("Recently added tracks"),
        "recent_favorite_tracks" to tr("Recently favorited tracks"),
        "most_played_tracks" to tr("Most played tracks"),
        "random_albums" to tr("Random albums"),
        "random_artists" to tr("Random artists"),
        "forgotten_albums" to tr("Forgotten albums"),
        "forgotten_tracks" to tr("Forgotten tracks"),
        "forgotten_artists" to tr("Forgotten artists"),
        "never_played_tracks" to tr("Rarely played tracks"),
    )

    suspend fun libraryShelves(): List<MAShelf> {
        val ids = libraryShelfIDs
        val shown = shownProviderIDs()
        val loaded = coroutineScope {
            ids.map { (id, _) ->
                async {
                    val args = LinkedHashMap<String, JSON>()
                    args["provider"] = JsonPrimitive("recommendations"); args["item_id"] = JsonPrimitive(id)
                    shown?.let { args["providers"] = json(it) }
                    items(viaAPI { api.command("music/recommendations/items", args) }).filter { it.type != "folder" }
                }
            }.awaitAll()
        }
        return loaded.mapIndexedNotNull { i, l -> if (l.isEmpty()) null else MAShelf(ids[i].second, l) }
    }

    suspend fun queue(limit: Int = 50): MAQueue {
        val p = player ?: return MAQueue()
        // Ask from the current item on; get_queue answers per player id.
        val first = store.connection.callServiceResponse("music_assistant", "get_queue", p.id, mapOf("limit" to json(1)))
        val current = first[p.id]["current_index"].int ?: 0
        val r = store.connection.callServiceResponse("music_assistant", "get_queue", p.id, mapOf("limit" to json(limit), "offset" to json(current)))
        val q = r[p.id]
        val raw = q["queue_items"].array.orEmpty()
        // HA leaves `image` null on tracks MA hasn't loaded yet; MA's own API has it on the queue item.
        val images = HashMap<String, String>()
        val qid = _playerIDs.value[p.id]
        if (qid != null && raw.any { j -> j["media_item"]?.let { MAItem.fromMA(it, ::image) }?.imageURL == null }) {
            val list = viaAPI { api.command("player_queues/items", mapOf("queue_id" to JsonPrimitive(qid), "limit" to json(limit), "offset" to json(current))) }?.array
            list?.forEach { j ->
                val id = j["queue_item_id"].string
                val u = image(MAItem.imagePath(j))
                if (id != null && u != null) images[id] = u
            }
        }
        val items = raw.mapIndexed { i, j ->
            val id = j["queue_item_id"].string ?: "$i"
            val item = j["media_item"]?.let { MAItem.fromMA(it, ::image) }
            MAQueue.Item(id, item, j["name"].string ?: "", j["duration"].double, item?.imageURL ?: images[id])
        }
        val stream = q["current_item"]["stream_details"]
        return MAQueue(items, q["current_index"].int?.let { it - current }, q["items"].int ?: items.size,
            MAQuality.of(stream["audio_format"] ?: stream))
    }

    // MARK: - Playback

    /** `startItem`: play an album / playlist from this track on. */
    fun play(item: MAItem, enqueue: MAEnqueue = MAEnqueue.play, radio: Boolean = false, shuffle: Boolean? = null, startItem: String? = null) {
        val p = player ?: return
        val data = LinkedHashMap<String, JSON>()
        data["media_id"] = json(playURI(item)); data["enqueue"] = json(enqueue.name)
        item.mediaType?.let { data["media_type"] = json(it.raw) }
        if (radio) data["radio_mode"] = json(true)
        shuffle?.let { data["shuffle"] = json(it) }
        startItem?.let { data["start_item"] = json(it) }
        onHaptic?.invoke()
        store.callService("music_assistant", "play_media", p.id, data)
    }

    /**
     * Transport, seek and volume as a user action: a slow Music Assistant shows a spinner on the play / pause button
     * after 300 ms ([pending]), a failure (no answer in time, no connection) a snackbar.
     */
    fun control(service: String, data: Map<String, JSON> = emptyMap(), on: String? = null) {
        val id = on ?: player?.id ?: return
        store.perform("media_player", service, id, data, source = pendingKey(service, id))
    }

    /** Any control still slow: the play / pause button shows it (`slow` passed in so the view observes it). */
    fun pending(slow: Set<String>): Boolean = slow.any { it.startsWith("music:") }

    fun favouriteCurrent() {
        val p = player ?: return
        val b = store.music.value.favouriteButton[p.id] ?: return
        onHaptic?.invoke()
        store.callService("button", "press", b)
    }

    fun rememberSearch(q: String) {
        val t = q.trim { it == ' ' || it == '\t' }
        if (t.isEmpty()) return
        _recent.value = (listOf(t) + _recent.value.filter { !it.equals(t, ignoreCase = true) }).take(10)
        prefs.put("music_recent_searches", _recent.value)
    }

    fun clearRecentSearches() {
        _recent.value = emptyList()
        prefs.remove("music_recent_searches")
    }

    companion object {
        private const val GROUPING_FEATURE = 524_288
        private val models = WeakHashMap<HAStore, MusicModel>()

        /** The store's music model (made on first use; `prefs` only counts then). */
        fun of(store: HAStore, prefs: () -> MusicPrefs = { MusicPrefs.Memory() }): MusicModel =
            synchronized(models) { models.getOrPut(store) { MusicModel(store, prefs()) } }

        /** The control's `HAStore.slow` key: per player and service; volume_set and volume_mute share one. */
        fun pendingKey(service: String, id: String): String = "music:${if (service.startsWith("volume_")) "volume" else service}:$id"

        /** Swift's `localizedStandardCompare`: numbers by value, case / accents second. */
        fun standardCompare(a: String, b: String): Int {
            val ca = chunks(a); val cb = chunks(b)
            for (i in 0 until minOf(ca.size, cb.size)) {
                val x = ca[i]; val y = cb[i]
                val c = if (x[0].isDigit() && y[0].isDigit()) x.toBigInteger().compareTo(y.toBigInteger()) else collator.compare(x, y)
                if (c != 0) return c
            }
            return ca.size.compareTo(cb.size)
        }

        private val collator: Collator get() = Collator.getInstance().apply { strength = Collator.TERTIARY }
        private fun chunks(s: String): List<String> = Regex("\\d+|\\D+").findAll(s).map { it.value }.toList().ifEmpty { listOf("") }
    }
}
