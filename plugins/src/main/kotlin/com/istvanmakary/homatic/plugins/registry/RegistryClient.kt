package com.istvanmakary.homatic.plugins.registry

import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.PluginFiles
import com.istvanmakary.homatic.plugins.capabilities.SemVer
import com.istvanmakary.homatic.plugins.compact
import com.istvanmakary.homatic.plugins.host.PluginHost
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.time.Instant

/**
 * The signed plugin index for one channel: fetch, verify, cache, and the device's memory of what it has seen.
 *
 * - Rejects an index with a bad signature, an unknown kid, another channel's data, or a `sequence` lower than the
 *   highest one seen (rollback). An expired index still feeds revocations but allows no installs or updates.
 * - Keeps the last good index; refreshes at most every 6 h (or on demand).
 * - Revocations, once seen, are kept forever, even if a later index is older or missing.
 *
 * Not thread-safe on its own: [PluginHost] calls it on the store's dispatcher; state is also published as flows.
 */
class RegistryClient(val channel: RegistryChannel, val transport: RegistryTransport, private val directory: File) {
    sealed interface Status {
        data object Never : Status
        data object Fresh : Status
        /** Expired or unreachable: installed plugins keep running, nothing new installs. */
        data class Stale(val reason: String) : Status
    }

    private val _index = MutableStateFlow<RegistryIndex?>(null)
    private val _status = MutableStateFlow<Status>(Status.Never)
    private val _revocations = MutableStateFlow<Map<String, String>>(emptyMap())
    val indexFlow: StateFlow<RegistryIndex?> = _index.asStateFlow()
    val statusFlow: StateFlow<Status> = _status.asStateFlow()
    val index: RegistryIndex? get() = _index.value
    val status: Status get() = _status.value
    var lastRefresh: Instant? = null; private set
    /** "id@version" → reason. */
    val revocations: Map<String, String> get() = _revocations.value
    var now: () -> Instant = { Instant.now() }

    init {
        directory.mkdirs()
        loadState()
        loadCached()
    }

    val canInstall: Boolean get() = status == Status.Fresh && index != null
    private val highestSequence: Int get() = runCatching { parseJson(stateFile.readText())["sequence"].int }.getOrNull() ?: 0
    private val stateFile get() = File(directory, "state.json")
    private val cacheFile get() = File(directory, "index.json")
    private val cacheSigFile get() = File(directory, "index.json.sig")

    suspend fun refreshIfNeeded() {
        val last = lastRefresh
        if (last != null && now().epochSecond - last.epochSecond < REFRESH_INTERVAL_S && status == Status.Fresh) return
        refresh()
    }

    suspend fun refresh() {
        lastRefresh = now()
        try {
            val (bytes, sig) = coroutineScope {
                val b = async { transport.fetch("index.json", MAX_INDEX_BYTES) }
                val s = async { transport.fetch("index.json.sig", 4096) }
                b.await() to s.await()
            }
            val index = RegistryVerifier.verifyIndex(bytes, sig, channel, now(), highestSequence)
            accept(index)
            runCatching { PluginFiles.writeAtomic(cacheFile, bytes); PluginFiles.writeAtomic(cacheSigFile, sig) }
            saveState(index.sequence)
            _status.value = Status.Fresh
        } catch (e: RegistryError.Expired) {
            // Validly signed but expired: still a source of revocations, never of installs.
            runCatching {
                val bytes = transport.fetch("index.json", MAX_INDEX_BYTES)
                val sig = transport.fetch("index.json.sig", 4096)
                accept(RegistryVerifier.verifyIndex(bytes, sig, channel, Instant.EPOCH, highestSequence))
            }
            _status.value = Status.Stale("expired")
        } catch (e: RegistryError) {
            AppLog.metrics.error("registry ${channel.name}: ${com.istvanmakary.homatic.core.Telemetry.describe(e)}")
            markStale(e)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            markStale(RegistryError.Unreachable)
        }
    }

    private fun markStale(e: RegistryError) {
        val idx = index
        _status.value = if (idx != null && !idx.expires.isAfter(now())) Status.Stale("expired")
        else Status.Stale(if (e == RegistryError.Unreachable) "unreachable" else "rejected")
    }

    private fun loadCached() {
        val bytes = runCatching { cacheFile.readBytes() }.getOrNull() ?: return
        val sig = runCatching { cacheSigFile.readBytes() }.getOrNull() ?: return
        val idx = runCatching { RegistryVerifier.verifyIndex(bytes, sig, channel, Instant.EPOCH, null) }.getOrNull() ?: return
        accept(idx)
        _status.value = if (idx.expires.isAfter(now())) Status.Fresh else Status.Stale("expired")
    }

    private fun accept(idx: RegistryIndex) {
        _index.value = idx
        var changed = false
        for (r in idx.revoked) {
            val k = "${r.id}@${r.version}"
            if (k !in revocations) { _revocations.value = revocations + (k to r.reason); changed = true }
        }
        if (changed) saveState(maxOf(highestSequence, idx.sequence))
    }

    private fun loadState() {
        val j = runCatching { parseJson(stateFile.readText()) }.getOrNull() ?: return
        _revocations.value = j["revocations"].obj.orEmpty().mapValues { it.value.string ?: "" }
    }

    private fun saveState(sequence: Int) {
        val j: JSON = jsonOf("sequence" to maxOf(sequence, highestSequence), "revocations" to revocations)
        runCatching { PluginFiles.writeAtomic(stateFile, j.compact().encodeToByteArray()) }
    }

    /** Why `id@version` was revoked, if it was (remembered even when the index no longer says so). */
    fun revocation(id: String, version: SemVer): String? = revocations["$id@$version"] ?: revocations["$id@*"]

    /**
     * The version to install or update to: the highest one that isn't revoked and fits the runtime. Never lower
     * than `installed`, unless `installed` is revoked.
     */
    fun best(id: String, runtime: SemVer = PluginHost.runtimeVersion, installed: SemVer? = null): RegistryEntry? {
        val candidates = index?.plugins?.get(id).orEmpty().filter { e -> revocation(e.id, e.version) == null && runtime.satisfies(e.sdk) }
        val top = candidates.maxByOrNull { it.version }
        if (installed != null && top != null && top.version < installed && revocation(id, installed) == null) return null
        return top
    }

    /** Plugins (best entry each) rendering `type`. */
    fun offers(cardType: String): List<RegistryEntry> {
        val ids = index?.entries(cardType).orEmpty().map { it.id }.toSet()
        return ids.sorted().mapNotNull { best(it) }
    }

    fun isIncompatible(cardType: String): Boolean {
        val all = index?.entries(cardType).orEmpty()
        return all.isNotEmpty() && offers(cardType).isEmpty() && all.any { revocation(it.id, it.version) == null }
    }

    companion object {
        const val REFRESH_INTERVAL_S = 6L * 3600
        const val MAX_INDEX_BYTES = 1 shl 20
    }
}
