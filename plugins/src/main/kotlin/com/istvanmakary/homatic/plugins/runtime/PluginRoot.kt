package com.istvanmakary.homatic.plugins.runtime

import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.capabilities.IntegrationProfile
import com.istvanmakary.homatic.plugins.capabilities.IntegrationProfiles
import com.istvanmakary.homatic.plugins.capabilities.PluginCapabilities
import com.istvanmakary.homatic.plugins.compact
import com.istvanmakary.homatic.plugins.host.PluginRest
import com.istvanmakary.homatic.plugins.render.PluginText
import com.istvanmakary.homatic.plugins.render.PluginTree
import com.istvanmakary.homatic.plugins.strictString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap

/**
 * Where the dashboard a card sits on runs Lovelace actions for a plugin (`useAction`): more-info sheet, navigation,
 * toggles and service calls with spinner, toast and confirmation – the app's own tap-action runner. Implemented by the
 * app (`Actions.resolve` + its UI); the host has already checked the action against the card's capabilities.
 */
fun interface PluginDashboard {
    fun perform(action: JSON, defaultAction: String, entityID: String?, source: String?)
}

/**
 * One card instance of a plugin: its tree, its capabilities (from this card's config), state pushes and
 * integration subscriptions. Requests are always checked against *this* root's allowed set.
 *
 * Observable state for the renderer: [tree] (node flows), [errorFlow] (set → show the error state instead of the
 * tree), [showingCache] and [reservedHeight]. Entry points called from the UI ([dispatch], [setVisible], [setTheme],
 * [update], [setLayout], [unmount]) hop to the store's dispatcher themselves.
 */
class PluginRoot internal constructor(
    val id: Int,
    internal val session: PluginSession,
    config: JSON,
    private val cache: PluginTreeCache?,
    /** A tile feature's entity, readable for this root whatever the manifest's config keys say. */
    val mountEntity: String? = null,
) {
    val tree = PluginTree()
    @Volatile var config: JSON = config; private set
    @Volatile var caps: PluginCapabilities = capabilities(session, config, mountEntity); internal set
    private val _error = MutableStateFlow<String?>(null)
    /** Set → the card shows its error state instead of the tree. */
    val errorFlow: StateFlow<String?> = _error.asStateFlow()
    val error: String? get() = _error.value
    private val _showingCache = MutableStateFlow(false)
    /** The tree is the cached first paint (callbacks off) until the first live commit. */
    val showingCacheFlow: StateFlow<Boolean> = _showingCache.asStateFlow()
    val showingCache: Boolean get() = _showingCache.value
    /** Last measured height in dp (cache), reserved while nothing is drawn yet. */
    val reservedHeight = MutableStateFlow(cache?.height ?: 72.0)

    @Volatile private var mounted = false
    @Volatile var visible = false; private set
    private var dirty = true
    private var flushScheduled = false
    private val lastPushed = HashMap<String, JSON>()
    private var lastEpoch = -1
    @Volatile private var dark = false
    private var cacheWrite: Job? = null
    private var tokens = 20.0
    private var tokensAt = System.nanoTime()
    private var watcher: Job? = null
    /** JS subscription id → what it listens to (integration events, forecasts, templates). Shared with the data requests. */
    internal val subscriptions = ConcurrentHashMap<Int, Subscription>()
    internal var nextSub = 1
    /** The dashboard the card sits on (more-info, navigation, confirmations of `useAction`). */
    @Volatile var dashboard: PluginDashboard? = null
    /** `useLayout`: the card's measured content width and the window size, and what JS last got. */
    private var measuredWidth: Double? = null
    private var viewport: Pair<Double, Double>? = null
    private var lastLayout: JSON? = null
    private var layoutPush: Job? = null
    /** When the user last triggered a callback in this card (a `Modal` may open only right after one). */
    @Volatile private var lastInteractionNanos = 0L

    class Subscription(
        val profile: String,
        val eventType: String,
        @Volatile var connectionID: Int? = null,
        /** `useForecast`: a `weather/subscribe_forecast` instead of an integration event. */
        val forecast: Pair<String, String>? = null,
        /** `useTemplate`: a `render_template` of a template from this card's config. */
        val template: Template? = null,
    )

    class Template(val text: String, val variables: JSON)

    init {
        val snap = cache?.tree
        if (snap != null && runCatching { tree.restore(snap) }.isSuccess && !tree.isEmpty) _showingCache.value = true
        (session.state.value as? PluginSession.State.Failed)?.let { _error.value = it.reason }
    }

    internal val store: HAStore? get() = session.host?.store
    internal val scope get() = session.host?.scope
    val isMounted: Boolean get() = mounted
    val pluginID: String get() = caps.pluginID
    internal val limits get() = com.istvanmakary.homatic.plugins.render.PrimitiveSchema.bundled.limits

    // MARK: - Lifecycle

    /** After creation (on the store's dispatcher): mounts at once when the session is already loaded. */
    internal fun attach() {
        if (session.state.value is PluginSession.State.Ready) didLoad()
    }

    internal fun didLoad() {
        if (mounted || error != null) return
        mounted = true
        lastPushed.clear()
        val init = LinkedHashMap<String, JSON>()
        init["config"] = config
        init["entities"] = JsonObject(entitySnapshot(all = true))
        init["theme"] = jsonOf("colorScheme" to if (dark) "dark" else "light")
        init["locale"] = locale()
        store?.let { init["epoch"] = JsonPrimitive(it.epoch.value); lastEpoch = it.epoch.value }
        val layout = layoutJSON()
        init["layout"] = layout
        lastLayout = layout
        init["storage"] = JsonObject(session.storage.data)
        session.call("mount", listOf(id, JsonObject(init).compact()), root = id)
        observe()
    }

    /** The card leaves the screen for good: subscriptions end, the JS root goes. */
    fun unmount() {
        scope?.launch { unmountNow() }
    }

    internal fun unmountNow() {
        mounted = false
        watcher?.cancel(); cacheWrite?.cancel(); layoutPush?.cancel()
        for (s in subscriptions.values) s.connectionID?.let { c -> store?.connection?.unsubscribe(c) }
        subscriptions.clear()
        session.remove(this)
    }

    fun setVisible(v: Boolean) {
        scope?.launch {
            visible = v
            if (v && dirty) scheduleFlush()
        }
    }

    fun setTheme(darkMode: Boolean) {
        scope?.launch {
            if (darkMode == dark) return@launch
            dark = darkMode
            if (!mounted) return@launch
            push(mapOf("theme" to jsonOf("colorScheme" to if (darkMode) "dark" else "light")))
        }
    }

    /** The user edited the card: new capabilities from the new config, then the config itself. */
    fun update(config: JSON) {
        scope?.launch {
            if (com.istvanmakary.homatic.plugins.jsonEquals(config, this@PluginRoot.config)) return@launch
            this@PluginRoot.config = config
            caps = capabilities(session, config, mountEntity)
            push(mapOf("config" to config, "entities" to JsonObject(entitySnapshot(all = true))))
            observe()
            refreshTemplates()
        }
    }

    fun fail(reason: String) {
        _error.value = reason
        AppLog.metrics.error("plugin $pluginID card $id: $reason")
    }

    internal fun sessionFailed() {
        (session.state.value as? PluginSession.State.Failed)?.let { _error.value = it.reason }
    }

    // MARK: - Commits

    internal fun commit(opsText: String) {
        if (error != null) return
        val ops = runCatching { parseJson(opsText).array }.getOrNull()
        if (ops == null) { fail("malformed batch"); return }
        try {
            tree.apply(ops)
            if (showingCache) _showingCache.value = false
            scheduleCacheWrite()
        } catch (e: PluginTree.Failure) {
            fail("invalid ops: $e")
        }
    }

    private fun scheduleCacheWrite() {
        val cache = cache ?: return
        cacheWrite?.cancel()
        cacheWrite = scope?.launch {
            delay(1000)
            cache.save(tree.snapshot(), reservedHeight.value)
        }
    }

    val hadRecentInteraction: Boolean get() = lastInteractionNanos != 0L && System.nanoTime() - lastInteractionNanos < 2_000_000_000L

    /** A callback of the plugin's tree fired (button press, toggle…) with its payload. */
    fun dispatch(cb: Int, payload: JSON) {
        scope?.launch {
            if (!mounted || showingCache || error != null) return@launch
            lastInteractionNanos = System.nanoTime()
            session.call("dispatch", listOf(id, cb, payload.compact()), root = id)
        }
    }

    // MARK: - State push

    /**
     * Watches the allowed entities and the epoch; changes are pushed coalesced, once per dispatcher turn, and only
     * while the card is visible (it catches up when it reappears).
     */
    private fun observe() {
        val store = store ?: return
        if (!mounted) return
        watcher?.cancel()
        val ids = caps.readable
        val seen = ids.associateWith { store.entity(it).value }
        val epoch = store.epoch.value
        watcher = scope?.launch {
            val flows = ArrayList<Flow<Any>>()
            for (id in ids) flows += store.entity(id).flow.filter { e: Entity -> e != seen[id] }
            flows += store.epoch.filter { it != epoch }
            flows.merge().first()
            changed()
        }
    }

    private fun changed() {
        dirty = true
        if (visible) scheduleFlush() else observe()
    }

    private fun scheduleFlush() {
        if (flushScheduled) return
        flushScheduled = true
        scope?.launch { flush() }
    }

    private fun flush() {
        flushScheduled = false
        val store = store ?: return
        if (!mounted) return
        dirty = false
        val patch = LinkedHashMap<String, JSON>()
        val ents = entitySnapshot(all = false)
        if (ents.isNotEmpty()) patch["entities"] = JsonObject(ents)
        val epoch = store.epoch.value
        if (epoch != lastEpoch) {
            lastEpoch = epoch
            // (Re)connected: the server's entities and registry may have changed, so store-based grants
            // (`entities.domains` / `prefixes` / `devices`) are recomputed; what integrations granted stays.
            val fresh = capabilities(session, config, mountEntity)
            fresh.keepDerived(caps)
            val grew = fresh.readable != caps.readable
            caps = fresh
            if (grew) entitySnapshot(all = false).takeIf { it.isNotEmpty() }?.let { patch["entities"] = JsonObject(it) }
            patch["epoch"] = JsonPrimitive(epoch)
            resubscribe()
        }
        if (patch.isNotEmpty()) push(patch)
        observe()
    }

    // MARK: - Layout (useLayout)

    /**
     * The view reports the card's content width and the window size (dp); JS gets `{width, viewportWidth, viewportHeight}`
     * in whole points, coalesced (0.1 s) and only when it changed (rotation, split screen, a wider column).
     */
    fun setLayout(width: Double? = null, viewport: Pair<Double, Double>? = null) {
        scope?.launch {
            if (width != null && width.isFinite() && width > 0) measuredWidth = width
            if (viewport != null && viewport.first > 0 && viewport.second > 0) this@PluginRoot.viewport = viewport
            if (!mounted) return@launch
            layoutPush?.cancel()
            layoutPush = launch { delay(100); pushLayout() }
        }
    }

    private fun pushLayout() {
        if (!mounted) return
        val l = layoutJSON()
        if (com.istvanmakary.homatic.plugins.jsonEquals(l, lastLayout)) return
        lastLayout = l
        push(mapOf("layout" to l))
    }

    /** Before the first measurement: the window, and a card as wide as a phone dashboard column in it. */
    internal fun layoutJSON(): JSON {
        val vp = viewport ?: defaultViewport
        val w = measuredWidth ?: maxOf(1.0, vp.first - 32)
        return jsonOf("width" to IntegrationProfiles.roundAway(w), "viewportWidth" to IntegrationProfiles.roundAway(vp.first),
            "viewportHeight" to IntegrationProfiles.roundAway(vp.second))
    }

    internal fun push(patch: Map<String, JSON>) {
        session.call("pushState", listOf(id, JsonObject(patch).compact()), root = id)
    }

    /** Allowed entities whose state differs from what JS has (all of them with `all`); gone → null. */
    internal fun entitySnapshot(all: Boolean): MutableMap<String, JSON> {
        val store = store ?: return LinkedHashMap()
        val out = LinkedHashMap<String, JSON>()
        for (id in caps.readable.sorted()) {
            val v = store.existingEntity(id)?.let(::entityJSON) ?: JsonNull
            if (all || !com.istvanmakary.homatic.plugins.jsonEquals(lastPushed[id], v)) { out[id] = v; lastPushed[id] = v }
        }
        // entities no longer allowed (config edited) disappear from JS
        for (id in lastPushed.keys.toList()) if (!caps.canRead(id)) { out[id] = JsonNull; lastPushed.remove(id) }
        return out
    }

    // MARK: - Requests

    /** 10 requests / s per card, bursts of 20. */
    internal fun allowRequest(): Boolean {
        val now = System.nanoTime()
        val rate = limits.maxRequestsPerSecond.toDouble()
        tokens = minOf(20.0, tokens + (now - tokensAt) / 1e9 * rate)
        tokensAt = now
        if (tokens < 1) return false
        tokens -= 1
        return true
    }

    internal suspend fun handle(kind: String, p: JSON): Result<JSON> {
        val store = store ?: return Result.failure(PluginError.Unavailable("gone"))
        return try {
            handleKind(kind, p, store)
        } catch (e: CancellationException) {
            throw e
        } catch (e: PluginError) {
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(PluginError.Failed(kind))
        }
    }

    private suspend fun handleKind(kind: String, p: JSON, store: HAStore): Result<JSON> {
        when (kind) {
            "service" -> {
                val call = caps.checkService(p).getOrElse { return Result.failure(it) }
                IntegrationProfiles.checkService("${call.domain}.${call.service}", call.data, caps.readable)?.let { return Result.failure(it) }
                if (p["returnResponse"].bool == true) return performWithResponse(call.domain, call.service, call.data, store)
                return perform(call.domain, call.service, call.data, store)
            }
            "storage.set" -> {
                val key = p["key"].string
                val value = p["value"]
                if (key == null || value == null) return Result.failure(PluginError.Invalid("storage"))
                return try { session.storage.set(key, value); Result.success(JsonNull) } catch (e: PluginError) { Result.failure(e) } catch (e: java.io.IOException) { Result.failure(PluginError.Failed("io")) }
            }
            "ws" -> {
                val (profile, name) = grantedProfile(p["profile"].string) ?: return Result.failure(PluginError.Denied("profile"))
                val msg = p["message"].obj
                val type = msg?.get("type").string
                val rule = type?.let { profile.ws[it] }
                if (msg == null || type == null || rule == null) return Result.failure(PluginError.Denied("ws type"))
                val body = JsonObject(msg - "type")
                rule.request.validate(body, caps.entities, caps.grantedIDs[name].orEmpty())?.let { return Result.failure(it) }
                val r: JSON = try {
                    val virtual = rule.virtual
                    if (virtual != null) virtual(body, IntegrationProfile.VirtualContext(store, config, caps.readable))
                    else store.connection.command(JsonObject(msg), 10_000)
                } catch (e: CancellationException) { throw e } catch (e: PluginError) { return Result.failure(e) } catch (e: Exception) { return Result.failure(PluginError.Failed("ws")) }
                val out = rule.filter(r, caps.entities)
                val grants = rule.grants
                if (grants != null && caps.add(grants(out), name)) {
                    // newly readable entities reach JS before the response that names them
                    val ents = entitySnapshot(all = false)
                    if (ents.isNotEmpty()) push(mapOf("entities" to JsonObject(ents)))
                    observe()
                }
                return Result.success(out)
            }
            "subscribe" -> {
                val (profile, name) = grantedProfile(p["profile"].string) ?: return Result.failure(PluginError.Denied("profile"))
                val et = p["eventType"].string
                if (et == null || profile.events[et] == null) return Result.failure(PluginError.Denied("event type"))
                if (subscriptions.size >= limits.maxSubscriptions) return Result.failure(PluginError.Limit("subscriptions"))
                val sid = nextSub++
                subscriptions[sid] = Subscription(name, et)
                connect(sid)
                return Result.success(jsonOf("subscription" to sid))
            }
            "unsubscribe" -> {
                val sid = p["subscription"].int
                val s = sid?.let { subscriptions.remove(it) } ?: return Result.success(JsonNull)
                s.connectionID?.let { store.connection.unsubscribe(it) }
                return Result.success(JsonNull)
            }
            "rest" -> {
                val (profile, name) = grantedProfile(p["profile"].string) ?: return Result.failure(PluginError.Denied("profile"))
                val method = p["method"].string
                val path = p["path"].string
                val rule = if (method != null && path != null && PluginRest.isValidPath(path)) profile.restRule(method, path) else null
                if (path == null || rule == null) return Result.failure(PluginError.Denied("rest path"))
                val body = p["body"] ?: JsonObject(emptyMap())
                rule.body.validate(body, caps.entities, caps.grantedIDs[name].orEmpty())?.let { return Result.failure(it) }
                return try {
                    val r = PluginRest.post(store.connection, path, body)
                    Result.success(rule.filter(r, caps.entities))
                } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(PluginError.Failed("rest")) }
            }
            "history", "statistics", "logbook", "forecast", "calendar", "action", "areas", "template", "user.match", "device" ->
                return handleData(kind, p, store)
            else -> return Result.failure(PluginError.Invalid("kind $kind"))
        }
    }

    /** A profile the plugin declared, the user consented to (at this profile version), and this build has. */
    private fun grantedProfile(name: String?): Pair<IntegrationProfile, String>? {
        if (name == null || name !in caps.integrations) return null
        val profile = IntegrationProfiles.profile(name) ?: return null
        val granted = session.plugin.profileVersions[name] ?: return null
        return if (granted >= profile.version) profile to name else null
    }

    private suspend fun perform(domain: String, service: String, data: Map<String, JSON>, store: HAStore): Result<JSON> {
        val targets = PluginCapabilities.entityList(data["entity_id"]).orEmpty()
        val label = if (targets.size == 1) store.entity(targets[0]).value.name else session.manifest.name
        val rest = data.toMutableMap()
        rest.remove("entity_id")
        val entityID = if (targets.size == 1) targets[0] else null
        if (entityID == null) data["entity_id"]?.let { rest["entity_id"] = it }
        val connection = store.connection
        val done = CompletableDeferred<Result<JSON>>()
        store.run("plugin:${session.plugin.id}", label) {
            try {
                connection.performService(domain, service, entityID, rest)
                done.complete(Result.success(JsonNull))
            } catch (e: Throwable) {
                done.complete(Result.failure(PluginError.Failed("service")))
                throw e
            } finally {
                done.complete(Result.failure(PluginError.Failed("service")))
            }
        }
        return done.await()
    }

    internal suspend fun connect(sid: Int) {
        val s = subscriptions[sid] ?: return
        if (s.forecast != null) { connectForecast(sid); return }
        if (s.template != null) { connectTemplate(sid); return }
        val store = store ?: return
        val profile = IntegrationProfiles.profile(s.profile) ?: return
        val filter = profile.events[s.eventType] ?: return
        val cid = try {
            store.connection.subscribe(jsonOf("type" to "subscribe_events", "event_type" to s.eventType)) { ev ->
                if (subscriptions[sid] == null || !mounted) return@subscribe
                val data = filter(ev["data"] ?: JsonNull, caps.entities)
                session.call("event", listOf(id, sid, data.compact()), root = id)
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (subscriptions[sid] == null) { cid?.let { store.connection.unsubscribe(it) }; return }
        subscriptions[sid]?.connectionID = cid
    }

    /** After a reconnect the old WS subscriptions are gone: same JS ids, new connection subscriptions. */
    private fun resubscribe() {
        for (sid in subscriptions.keys.toList()) {
            subscriptions[sid]?.connectionID = null
            scope?.launch { connect(sid) }
        }
    }

    /** Tests: how many JS subscriptions this root holds. */
    val subscriptionCountForTests: Int get() = subscriptions.size
    /** Tests: the connection-level ids behind them. */
    val liveConnectionSubscriptionsForTests: List<Int> get() = subscriptions.values.mapNotNull { it.connectionID }

    companion object {
        /** Before anything reports the window size: a phone. */
        @Volatile var defaultViewport: Pair<Double, Double> = 390.0 to 844.0

        /** `useLocale()`: the app's UI language and the user's clock format. Replaceable by the app. */
        @Volatile var localeProvider: () -> Pair<String, Boolean> = {
            val l = java.util.Locale.getDefault()
            val pattern = java.time.format.DateTimeFormatterBuilder.getLocalizedDateTimePattern(null, java.time.format.FormatStyle.SHORT, java.time.chrono.IsoChronology.INSTANCE, l)
            l.language.ifEmpty { "en" } to !pattern.contains('a')
        }

        internal fun locale(): JSON = localeProvider().let { (lang, h24) -> jsonOf("language" to lang, "uses24h" to h24) }

        private fun capabilities(session: PluginSession, config: JSON, mountEntity: String?): PluginCapabilities {
            val store = session.host?.store
            val caps = PluginCapabilities(session.manifest, config, { store?.entity(it)?.value?.deviceClass }, store?.entityIDs?.value.orEmpty(),
                                          { store?.registry?.get(it)?.deviceID })
            if (mountEntity != null) caps.grantMountEntity(mountEntity, store?.entity(mountEntity)?.value?.deviceClass)
            return caps
        }

        private val iso = DateTimeFormatter.ISO_INSTANT

        fun entityJSON(e: Entity): JSON = jsonOf(
            "entity_id" to e.id, "state" to e.state, "attributes" to JsonObject(e.attributes),
            "last_changed" to iso.format(e.lastChanged.truncatedTo(ChronoUnit.SECONDS)),
            "last_updated" to iso.format(e.lastUpdated.truncatedTo(ChronoUnit.SECONDS)),
        )
    }
}
