package com.istvanmakary.homatic.plugins.host

import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.lovelace.DashboardCompatibility
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.plugins.PluginFiles
import com.istvanmakary.homatic.plugins.capabilities.PluginManifest
import com.istvanmakary.homatic.plugins.capabilities.SemVer
import com.istvanmakary.homatic.plugins.compact
import com.istvanmakary.homatic.plugins.install.InstalledPlugin
import com.istvanmakary.homatic.plugins.install.PluginInstaller
import com.istvanmakary.homatic.plugins.install.PluginMount
import com.istvanmakary.homatic.plugins.install.PluginPermissions
import com.istvanmakary.homatic.plugins.registry.DirectoryRegistryTransport
import com.istvanmakary.homatic.plugins.registry.HTTPRegistryTransport
import com.istvanmakary.homatic.plugins.registry.PluginSignature
import com.istvanmakary.homatic.plugins.registry.RegistryChannel
import com.istvanmakary.homatic.plugins.registry.RegistryClient
import com.istvanmakary.homatic.plugins.registry.RegistryEntry
import com.istvanmakary.homatic.plugins.registry.RegistryTransport
import com.istvanmakary.homatic.plugins.render.PluginResources
import com.istvanmakary.homatic.plugins.runtime.PluginRoot
import com.istvanmakary.homatic.plugins.runtime.PluginRuntime
import com.istvanmakary.homatic.plugins.runtime.PluginSession
import com.istvanmakary.homatic.plugins.runtime.PluginTreeCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.time.Instant
import java.util.UUID

/**
 * Community plugins on one HA server: installed state and consent, the signed registry, running sessions, and
 * card-type lookup for the dashboard renderer. Everything here is per server – consent on one server says nothing about
 * another. Owned by the app's `HAStore` wrapper (iOS: `store.plugins`).
 *
 * UI state is published as [StateFlow]s ([installed], [pendingUpdates], [installing], [lastInstallError], [consent]).
 * Sessions and roots run on the store's dispatcher ([scope]); the suspend functions here may be called from any
 * coroutine.
 *
 * @param directory per-server state: `installed.json`, `bundles/`, `storage/` (the app passes `filesDir/plugins/<serverKey>`).
 * @param cacheDirectory the cached first-paint trees (`cacheDir/PluginTrees/<serverKey>`).
 * @param registryRoot where the per-channel signed index copies (`registry-<channel>/`) live – shared by all servers; they hold no user data.
 * @param nativeCardTypes the app's native card types (`CardSupport.nativeTypes`): never offered by plugins.
 * @param channelProvider the registry channel of real servers in debug builds (the debug menu); release builds always use prod.
 * @param transportFactory replaces the HTTPS transport (tests).
 */
class PluginHost(
    val store: HAStore,
    val serverKey: String,
    val directory: File,
    val cacheDirectory: File,
    private val registryRoot: File = directory.absoluteFile.parentFile ?: directory,
    var nativeCardTypes: () -> Set<String> = { emptySet() },
    var channelProvider: () -> RegistryChannel = { RegistryChannel.prod },
    var transportFactory: ((RegistryChannel) -> RegistryTransport)? = null,
) : AutoCloseable {
    /** What a card type resolves to on this server. */
    sealed interface CardStatus {
        data object Native : CardStatus
        data class Installed(val plugin: InstalledPlugin) : CardStatus
        /** Installed but switched off, revoked, or broken. */
        data class Blocked(val plugin: InstalledPlugin, val reason: String) : CardStatus
        data class Available(val entry: RegistryEntry) : CardStatus
        /** The registry has it, but not for this app version. */
        data object Incompatible : CardStatus
        data object Unsupported : CardStatus

        /** For `DashboardCompatibility.report`. */
        val compatibility: DashboardCompatibility.CardStatus
            get() = when (this) {
                Native -> DashboardCompatibility.CardStatus.Native
                is Installed -> DashboardCompatibility.CardStatus.Installed
                is Blocked -> DashboardCompatibility.CardStatus.Blocked
                is Available -> DashboardCompatibility.CardStatus.Available
                Incompatible -> DashboardCompatibility.CardStatus.Incompatible
                Unsupported -> DashboardCompatibility.CardStatus.Unsupported
            }
    }

    /** A consent request: a new plugin found on a dashboard, or an update that asks for more. */
    data class ConsentRequest(
        val entry: RegistryEntry,
        val kind: Kind,
        /** Card configs of this plugin's types on the dashboard (entity names in consent come from them). */
        val cards: List<JSON>,
    ) {
        sealed interface Kind {
            data object Install : Kind
            data class Update(val from: SemVer) : Kind
        }

        val id: String get() = entry.key
    }

    /** The store's dispatcher scope: sessions, roots and subscriptions live here. */
    val scope: CoroutineScope get() = store.connection.scope

    private val lock = Any()
    private val _installed = MutableStateFlow<Map<String, InstalledPlugin>>(emptyMap())
    private val _pendingUpdates = MutableStateFlow<Map<String, RegistryEntry>>(emptyMap())
    private val _installing = MutableStateFlow<Set<String>>(emptySet())
    private val _lastInstallError = MutableStateFlow<Map<String, String>>(emptyMap())
    private val _consent = MutableStateFlow<ConsentRequest?>(null)
    val installedFlow: StateFlow<Map<String, InstalledPlugin>> = _installed.asStateFlow()
    val installed: Map<String, InstalledPlugin> get() = _installed.value
    /** Updates waiting for consent (the installed version keeps running). */
    val pendingUpdates: StateFlow<Map<String, RegistryEntry>> = _pendingUpdates.asStateFlow()
    val installing: StateFlow<Set<String>> = _installing.asStateFlow()
    val lastInstallError: StateFlow<Map<String, String>> = _lastInstallError.asStateFlow()
    /** The consent sheet's current request (one at a time). */
    val consent: StateFlow<ConsentRequest?> = _consent.asStateFlow()

    private val consentQueue = ArrayList<ConsentRequest>()
    private val _sessions = HashMap<String, PluginSession>()
    val sessions: Map<String, PluginSession> get() = synchronized(lock) { HashMap(_sessions) }
    private val skipped = HashSet<String>()
    private var registryStorage: RegistryClient? = null
    private var hungListener: AutoCloseable? = null

    init {
        bundlesDirectory.mkdirs()
        loadState()
    }

    private val bundlesDirectory get() = File(directory, "bundles")
    private val stateFile get() = File(directory, "installed.json")
    private fun storageDirectory(id: String) = File(File(directory, "storage"), id)

    // MARK: - Registry

    val channel: RegistryChannel
        get() = when {
            store.connection.mock != null -> RegistryChannel.test
            RegistryChannel.debugChannels -> channelProvider()
            else -> RegistryChannel.prod
        }

    val registry: RegistryClient
        get() = synchronized(lock) {
            val ch = channel
            registryStorage?.takeIf { it.channel == ch } ?: run {
                val mock = store.connection.mock
                val transport = transportFactory?.invoke(ch)
                    ?: if (mock != null) DirectoryRegistryTransport { (store.connection.mock as? MockBackend)?.pluginRegistry }
                    else HTTPRegistryTransport(ch.baseURL!!.toHttpUrl())
                val dir = if (mock != null) File(directory, "registry") else File(registryRoot, "registry-${ch.name}")
                RegistryClient(ch, transport, dir).also { registryStorage = it }
            }
        }

    /** Launch / foreground (at most every 6 h): new index → revocations, silent updates, consent for the rest. */
    suspend fun refresh(force: Boolean = false) {
        if (force) registry.refresh() else registry.refreshIfNeeded()
        applyRegistry()
        checkForUpdates()
    }

    /** Revocations first: a revoked version stops at once. */
    fun applyRegistry() {
        val reg = registry
        for ((id, p) in installed) {
            val reason = reg.revocation(id, p.version)
            if (reason != null && p.revokedReason == null) {
                updateInstalled { it + (id to p.copy(revokedReason = reason)) }
                endSession(id)
                AppLog.metrics.error("plugin $id@${p.version} revoked")
            }
        }
        saveState()
    }

    /** Updates: a subset of the granted permissions installs silently; more needs consent (the old one keeps running). */
    suspend fun checkForUpdates() {
        val reg = registry
        if (!reg.canInstall) return
        for ((id, p) in installed) {
            val best = reg.best(id, installed = p.version) ?: continue
            if (best.version == p.version) continue
            if (p.revokedReason == null && best.version < p.version) continue
            if (PluginPermissions.isSubset(best.permissions, p.granted, p.profileVersions)) {
                try { install(best, silent = true) } catch (e: CancellationException) { throw e } catch (e: Exception) { /* kept in lastInstallError */ }
            } else if (pendingUpdates.value[id]?.version != best.version) {
                _pendingUpdates.value = pendingUpdates.value + (id to best)
            }
        }
    }

    // MARK: - Card types

    fun status(forCardType: String): CardStatus = status(forCardType, PluginMount.card)

    /** Rows and features: only installed plugins (discovery and consent go through the plugin's card types). */
    fun status(forType: String, mount: PluginMount): CardStatus {
        val type = forType
        if (mount == PluginMount.card && type in nativeCardTypes()) return CardStatus.Native
        installed.values.firstOrNull { it.renders(type, mount) }?.let { p ->
            p.revokedReason?.let { return CardStatus.Blocked(p, tr("Removed by Homatic: %@", it)) }
            if (!p.enabled) return CardStatus.Blocked(p, tr("Turned off in Settings"))
            if (PluginRuntime.shared.allDisabled) return CardStatus.Blocked(p, tr("Plugins are off until the app restarts"))
            return CardStatus.Installed(p)
        }
        if (mount != PluginMount.card || !type.startsWith("custom:")) return CardStatus.Unsupported
        // An expired or unreachable index offers nothing new (installed plugins above keep running).
        val reg = registry
        if (!reg.canInstall) return CardStatus.Unsupported
        reg.offers(type).firstOrNull()?.let { return CardStatus.Available(it) }
        return if (reg.isIncompatible(type)) CardStatus.Incompatible else CardStatus.Unsupported
    }

    // MARK: - Consent / detection

    /**
     * After a dashboard loads: unknown types offered by the registry → one consent request per plugin (skipped
     * versions aren't asked again), plus updates waiting for consent.
     */
    fun detect(config: JSON) {
        val reg = registry
        if (!reg.canInstall) return
        val cards = java.util.TreeMap<String, MutableList<JSON>>()
        val native = nativeCardTypes()
        DashboardCompatibility.forEachCard(config) { c ->
            val t = c["type"].string
            if (t != null && t.startsWith("custom:") && t !in native) cards.getOrPut(t) { ArrayList() } += c
        }
        val requests = ArrayList<ConsentRequest>()
        val seen = HashSet<String>()
        for (type in cards.keys) {
            val p = installed.values.firstOrNull { type in it.cardTypes }
            if (p != null) {
                val u = pendingUpdates.value[p.id]
                if (u != null && u.key !in seen && u.key !in skipped) {
                    seen += u.key
                    requests += ConsentRequest(u, ConsentRequest.Kind.Update(p.version), u.cardTypes.flatMap { cards[it].orEmpty() })
                }
                continue
            }
            for (e in reg.offers(type)) if (e.key !in seen && e.key !in skipped) {
                seen += e.key
                requests += ConsentRequest(e, ConsentRequest.Kind.Install, e.cardTypes.flatMap { cards[it].orEmpty() })
            }
        }
        synchronized(lock) {
            for (r in requests) if (r !in consentQueue && _consent.value != r) consentQueue += r
        }
        showNextConsent()
    }

    /** The placeholder's Install button: the same sheet, on demand. */
    fun requestConsent(entry: RegistryEntry, cards: List<JSON>) {
        val kind = installed[entry.id]?.let { ConsentRequest.Kind.Update(it.version) } ?: ConsentRequest.Kind.Install
        _consent.value = ConsentRequest(entry, kind, cards)
    }

    /** The sheet was swiped away: closed without recording a skip (it comes back with the next detection, like iOS). */
    fun dismissConsent() {
        _consent.value = null
    }

    fun skip(r: ConsentRequest) {
        synchronized(lock) { skipped += r.entry.key }
        saveState()
        _consent.value = null
        showNextConsent()
    }

    suspend fun accept(r: ConsentRequest) {
        _consent.value = null
        try { install(r.entry, silent = false) } catch (e: CancellationException) { throw e } catch (e: Exception) { /* shown from lastInstallError */ }
        showNextConsent()
    }

    private fun showNextConsent() {
        synchronized(lock) {
            if (_consent.value == null && consentQueue.isNotEmpty()) _consent.value = consentQueue.removeAt(0)
        }
    }

    // MARK: - Install / remove

    @Throws(PluginInstaller.Failure::class)
    suspend fun install(entry: RegistryEntry, silent: Boolean) {
        val reg = registry
        if (!reg.canInstall) throw PluginInstaller.Failure.Download("registry not fresh")
        installed[entry.id]?.let { cur -> if (entry.version < cur.version && cur.revokedReason == null) throw PluginInstaller.Failure.Incompatible("downgrade") }
        if (reg.revocation(entry.id, entry.version) != null) throw PluginInstaller.Failure.Incompatible("revoked")
        _installing.value = _installing.value + entry.id
        try {
            val r = PluginInstaller.install(entry, reg.channel, reg.transport, bundlesDirectory)
            var p = InstalledPlugin.fromEntry(entry, r.bundleSHA256, reg.channel)
            val old = installed[entry.id]
            if (silent && old != null) {
                // silent update: consent stays what it was
                p = p.copy(granted = old.granted, profileVersions = old.profileVersions, enabled = old.enabled)
            }
            updateInstalled { it + (entry.id to p) }
            _pendingUpdates.value = _pendingUpdates.value - entry.id
            _lastInstallError.value = _lastInstallError.value - entry.id
            saveState()
            endSession(entry.id)
            if (old != null && old.version != p.version) File(File(bundlesDirectory, old.id), old.version.toString()).deleteRecursively()
            Telemetry.signal("Plugin.installed", mapOf("plugin" to entry.id, "silent" to if (silent) "1" else "0"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _lastInstallError.value = _lastInstallError.value + (entry.id to e.toString())
            AppLog.metrics.error("install ${entry.key} failed: $e")
            throw e
        } finally {
            _installing.value = _installing.value - entry.id
        }
    }

    fun remove(id: String) {
        endSession(id)
        updateInstalled { it - id }
        _pendingUpdates.value = _pendingUpdates.value - id
        File(bundlesDirectory, id).deleteRecursively()
        storageDirectory(id).deleteRecursively()
        File(cacheDirectory, id).deleteRecursively()
        saveState()
    }

    fun setEnabled(id: String, on: Boolean) {
        updateInstalled { m -> m[id]?.let { m + (id to it.copy(enabled = on)) } ?: m }
        if (!on) endSession(id)
        saveState()
    }

    private fun updateInstalled(f: (Map<String, InstalledPlugin>) -> Map<String, InstalledPlugin>) {
        synchronized(lock) { _installed.value = f(_installed.value) }
    }

    // MARK: - Sessions

    /**
     * A root for one card of an installed plugin; null when the plugin can't run (the caller shows why, from [status]).
     * `entity`: a tile feature's entity.
     */
    fun mount(config: JSON, plugin: InstalledPlugin, mount: PluginMount = PluginMount.card, entity: String? = null): PluginRoot? {
        installObserversOnce()
        val cur = (status(config["type"].string ?: "", mount) as? CardStatus.Installed)?.plugin
        if (cur == null || cur.id != plugin.id) return null
        val s = synchronized(lock) { _sessions[plugin.id] ?: startSession(cur) } ?: return null
        val cache = PluginTreeCache(cacheDirectory, plugin.id, plugin.version, config)
        return s.makeRoot(config, cache, if (mount == PluginMount.feature) entity else null)
    }

    private fun startSession(p: InstalledPlugin): PluginSession? {
        val dir = File(File(bundlesDirectory, p.id), p.version.toString())
        val bundle = runCatching { File(dir, "plugin.bundle.js").readBytes() }.getOrNull()
        val manifest = runCatching { PluginManifest(parseJson(File(dir, "manifest.json").readText())) }.getOrNull()
        if (bundle == null || manifest == null) {
            _lastInstallError.value = _lastInstallError.value + (p.id to "bundle missing")
            return null
        }
        val sdir = storageDirectory(p.id)
        sdir.mkdirs()
        val s = PluginSession(p, manifest, this, sdir)
        _sessions[p.id] = s
        // Load-time check: the bundle must still be what was verified at install.
        if (PluginSignature.sha256Hex(bundle) != p.bundleSHA256) {
            s.fail(tr("The plugin's files changed after install; it was turned off."))
            updateInstalled { m -> m[p.id]?.let { m + (p.id to it.copy(enabled = false)) } ?: m }
            saveState()
            return s
        }
        val prelude = PluginResources.prelude
        if (prelude == null) { s.fail("runtime missing"); return s }
        s.start(prelude, bundle.decodeToString())
        return s
    }

    fun endSession(s: PluginSession) {
        if (synchronized(lock) { _sessions[s.plugin.id] } !== s) return
        endSession(s.plugin.id)
    }

    /** Sign-out: no plugin's JS context outlives it. */
    fun endAllSessions() {
        for (id in synchronized(lock) { _sessions.keys.toList() }) endSession(id)
    }

    fun endSession(id: String) {
        val s = synchronized(lock) { _sessions.remove(id) } ?: return
        for (r in s.roots.values) r.fail(tr("This card was reloaded."))
        s.dropContext()
    }

    /** Low memory: contexts without visible cards go first. */
    fun trimMemory() {
        for (s in sessions.values) if (s.roots.values.none { it.visible }) endSession(s)
    }

    fun session(id: String): PluginSession? = synchronized(lock) { _sessions[id] }

    private fun installObserversOnce() {
        synchronized(lock) {
            if (hungListener != null) return
            hungListener = PluginRuntime.shared.addHungListener { owner ->
                scope.launch {
                    val s = synchronized(lock) { _sessions.values.firstOrNull { it.owner == owner } } ?: return@launch
                    s.fail(tr("This card stopped responding and was turned off."))
                    synchronized(lock) { _sessions.remove(s.plugin.id) }
                }
            }
        }
    }

    /** The host's store is going away (sign-out / server switch): sessions end, listeners go. */
    override fun close() {
        endAllSessions()
        hungListener?.close()
        hungListener = null
    }

    // MARK: - Persistence

    private fun loadState() {
        val j = runCatching { parseJson(stateFile.readText()) }.getOrNull() ?: return
        val map = LinkedHashMap<String, InstalledPlugin>()
        for (p in j["installed"].array.orEmpty().mapNotNull { InstalledPlugin.fromJson(it) }) map[p.id] = p
        _installed.value = map
        skipped += j["skipped"].array.orEmpty().mapNotNull { it.string }
    }

    private fun saveState() {
        val j = jsonOf("installed" to JsonArray(installed.values.sortedBy { it.id }.map { it.json }),
            "skipped" to JsonArray(synchronized(lock) { skipped.sorted() }.map { JsonPrimitive(it) }))
        runCatching { PluginFiles.writeAtomic(stateFile, j.compact().encodeToByteArray()) }
    }

    // MARK: - Fixtures / tests

    /** Stories / tests: install straight from the registry, waiting for it. */
    suspend fun preinstall(ids: List<String>) {
        val reg = registry
        reg.refresh()
        for (id in ids) reg.best(id)?.let { e -> try { install(e, silent = false) } catch (x: CancellationException) { throw x } catch (x: Exception) { /* logged */ } }
    }

    /** Fixture runs: the mock's `pluginsPreinstall` (`["all"]`: every plugin of its registry). */
    suspend fun preinstallFixturePlugins() {
        val want = (store.connection.mock as? MockBackend)?.pluginsPreinstall
        if (want.isNullOrEmpty()) return
        if (want == listOf("all")) {
            registry.refresh()
            preinstall(registry.index?.plugins?.keys?.sorted().orEmpty())
        } else {
            preinstall(want)
        }
    }

    fun setInstalledForTests(p: InstalledPlugin) {
        updateInstalled { it + (p.id to p) }
        saveState()
    }

    /** Tests: runs an unsigned plugin from source (`manifest` JSON + bundle JS) as if it were installed. */
    fun runForTests(manifest: JSON, bundle: String): PluginSession? {
        val m = runCatching { PluginManifest(manifest) }.getOrNull() ?: return null
        val sha = PluginSignature.sha256Hex(bundle.encodeToByteArray())
        val p = InstalledPlugin.fromManifest(m, sha, RegistryChannel.test)
        updateInstalled { it + (p.id to p) }
        val dir = File(File(bundlesDirectory, p.id), p.version.toString())
        dir.mkdirs()
        File(dir, "plugin.bundle.js").writeBytes(bundle.encodeToByteArray())
        File(dir, "manifest.json").writeBytes(manifest.compact().encodeToByteArray())
        endSession(p.id)
        return synchronized(lock) { startSession(p) }
    }

    companion object {
        /** The runtime prelude's version (homatic-sdk); manifests' `sdk` ranges are checked against it. */
        val runtimeVersion = SemVer("0.2.4")!!

        /** Plugin console output (debug level) goes to the diagnostics log. Set by the app for debug builds only. */
        @Volatile var debugLogging = false

        /** Stable per HA server (its addresses), independent of the signed-in token. */
        fun serverKey(c: Credentials): String {
            val s = listOfNotNull(c.localURL, c.remoteURL).joinToString("|") { it.toString().lowercase() }
            return PluginSignature.sha256Hex(s.encodeToByteArray()).take(16)
        }

        /**
         * The host for `store`: `filesDir/plugins/<server>/` and `cacheDir/PluginTrees/<server>/`; a mock store gets
         * throwaway directories.
         */
        fun make(store: HAStore, filesDir: File, cacheDir: File): PluginHost {
            if (store.connection.mock != null) {
                val tmp = File(System.getProperty("java.io.tmpdir"), "plugins-mock-${UUID.randomUUID()}")
                return PluginHost(store, "mock", File(tmp, "data"), File(tmp, "cache"))
            }
            val key = serverKey(store.credentials)
            val plugins = File(filesDir, "plugins")
            return PluginHost(store, key, File(plugins, key), File(File(cacheDir, "PluginTrees"), key), registryRoot = plugins)
        }

        /**
         * Sign-out: every server's installed bundles, consents (`installed.json`), plugin storage and cached trees go.
         * Only the signed public indexes (`registry-*`) stay – they hold no user data.
         */
        fun wipeAll(pluginsDirectory: File, treeCacheDirectory: File) {
            pluginsDirectory.listFiles()?.filter { !it.name.startsWith("registry-") }?.forEach { it.deleteRecursively() }
            treeCacheDirectory.deleteRecursively()
        }
    }
}
