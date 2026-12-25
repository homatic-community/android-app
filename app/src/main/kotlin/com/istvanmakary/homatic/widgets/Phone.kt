package com.istvanmakary.homatic.widgets

import android.content.Context
import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HAQuickClient
import com.istvanmakary.homatic.core.exposure.CatalogFile
import com.istvanmakary.homatic.core.exposure.EntityCatalog
import com.istvanmakary.homatic.core.exposure.Exposure
import com.istvanmakary.homatic.core.exposure.WidgetEntityState
import com.istvanmakary.homatic.core.exposure.WidgetItem
import com.istvanmakary.homatic.core.exposure.WidgetStateCache
import com.istvanmakary.homatic.core.exposure.WidgetStatus
import java.io.File

/**
 * The files the phone integrations (widgets, Quick Settings tiles, Device Controls, shortcuts, the assistant list) share:
 * the exposure choice, the entity catalog and the widget state cache. Same process as the app, so a widget refresh
 * and the app see one copy (the iOS App Group). Nothing secret is in them: names, ids, states of entities the user
 * turned on; credentials stay in the sealed store.
 */
class Phone private constructor(context: Context) {
    val context: Context = context.applicationContext
    private val exposureFile = File(this.context.filesDir, "exposure.json")
    val catalog = CatalogFile(File(this.context.filesDir, "catalog.json"))
    val cache = WidgetStateCache(File(this.context.filesDir, "cache/widgets/widget-states.json"))

    @Volatile private var exposureStamp = -1L
    @Volatile private var exposureValue = Exposure()

    /** The saved choice; read again when the file changed. */
    @Synchronized
    fun exposure(): Exposure {
        val stamp = if (exposureFile.exists()) exposureFile.lastModified() * 31 + exposureFile.length() else 0L
        if (stamp != exposureStamp) { exposureValue = Exposure.load(exposureFile); exposureStamp = stamp }
        return exposureValue
    }

    @Synchronized
    fun saveExposure(e: Exposure) {
        runCatching { exposureFile.writeText(e.encode()) }
        exposureValue = e
        exposureStamp = exposureFile.lastModified() * 31 + exposureFile.length()
    }

    fun isExposed(entityID: String): Boolean = exposure().isExposed(entityID)

    /** The turned-on part of the saved catalog (built from the server once if the app hasn't saved one yet). */
    suspend fun exposedItems(domains: Set<String>? = null): List<EntityCatalog.Item> {
        val x = exposure()
        return catalogOrFetch().filter { x.isExposed(it.id) && (domains == null || it.domain in domains) }
    }

    /** Never opened since installing: build it from the server once. */
    suspend fun catalogOrFetch(): List<EntityCatalog.Item> {
        catalog.load().takeIf { it.isNotEmpty() }?.let { return it }
        val fetched = runCatching { EntityCatalog.items(HAQuickClient.allStates()) }.getOrDefault(emptyList())
        if (fetched.isNotEmpty()) catalog.save(fetched)
        return fetched
    }

    /** Saved widgets keep resolving for entities no longer in the catalog or turned off (they then show "not turned on"). */
    fun resolve(ids: List<String>): List<EntityCatalog.Item> {
        val byID = catalog.load().associateBy { it.id }
        return ids.filter { '.' in it }.map { byID[it] ?: EntityCatalog.Item(it, it, "mdi:view-dashboard") }
    }

    val signedIn: Boolean get() = HAQuickClient.credentialStore?.load() != null

    /** Sign out: nothing of the old account stays on the home screen (idempotent; see `PhoneIntegrations.signedOut`). */
    fun forgetAccount() {
        cache.clear()
        catalog.clear()
    }

    /** The result of a load: states by id, why they may be stale, and the entities turned off since the widget was set up. */
    data class Loaded(val states: Map<String, WidgetEntityState>, val status: WidgetStatus, val disabled: Set<String> = emptySet())

    private fun split(ids: List<String>): Pair<List<String>, Set<String>> {
        val x = exposure()
        return ids.filter { x.isExposed(it) } to ids.filterNot { x.isExposed(it) }.toSet()
    }

    /** Cached states only (previews, snapshots): no network. */
    fun cached(ids: List<String>): Loaded {
        val (allowed, disabled) = split(ids)
        return Loaded(cache.load().filterKeys { it in allowed }, if (signedIn) WidgetStatus.Live else WidgetStatus.SignedOut, disabled)
    }

    /** The cache at once, then one REST round (local → remote), or the app's socket if it is up. */
    suspend fun load(ids: List<String>): Loaded {
        if (!signedIn) { forgetAccount(); return Loaded(emptyMap(), WidgetStatus.SignedOut) }
        val (allowed, disabled) = split(ids)
        if (allowed.isEmpty()) return Loaded(emptyMap(), WidgetStatus.Live, disabled)
        cache.request(allowed)
        val old = cache.load()
        return try {
            val fresh = HAQuickClient.states(allowed).mapValues { WidgetEntityState(it.value) }
            cache.store(fresh.values)
            Loaded((old + fresh).filterKeys { it in allowed }, WidgetStatus.Live, disabled)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            Loaded(old.filterKeys { it in allowed }, WidgetStatus.Offline, disabled)
        }
    }

    fun items(catalogItems: List<EntityCatalog.Item>, r: Loaded): List<WidgetItem> =
        catalogItems.map { WidgetItem.of(it, r.states[it.id], it.id !in r.disabled) }

    companion object {
        /** Widgets ask again after this long (the system may stretch it); the app pushes changes sooner while it runs. */
        const val REFRESH_MS = 20L * 60 * 1000

        @Volatile private var instance: Phone? = null
        fun of(context: Context): Phone = instance ?: synchronized(this) { instance ?: Phone(context).also { instance = it } }
    }
}

/** The credentials of the signed-in account, without opening a connection (widgets, tiles, receivers). */
internal fun Phone.credentials(): Credentials? = HAQuickClient.credentialStore?.load()
