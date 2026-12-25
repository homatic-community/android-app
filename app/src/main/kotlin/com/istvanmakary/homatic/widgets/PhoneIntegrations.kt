package com.istvanmakary.homatic.widgets

import com.istvanmakary.homatic.push.PushManager
import android.content.Context
import androidx.glance.appwidget.updateAll
import com.istvanmakary.homatic.HomaticApp
import com.istvanmakary.homatic.controls.HomaticControlsService
import com.istvanmakary.homatic.core.EntityService
import com.istvanmakary.homatic.core.HALiveSource
import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.HAQuickClient
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.exposure.EntityCatalog
import com.istvanmakary.homatic.core.exposure.WidgetEntityState
import com.istvanmakary.homatic.location.LocationTracker
import com.istvanmakary.homatic.shortcuts.AppShortcuts
import com.istvanmakary.homatic.tiles.TileConfig
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/** The app's own socket, offered to widgets / tiles / controls while it is connected (one connection, not two). */
private class StoreLiveSource(private val store: HAStore) : HALiveSource {
    override suspend fun callService(call: EntityService.Call, entityID: String) =
        store.connection.performService(call.domain, call.service, entityID)

    override fun existingEntity(id: String): Entity? = store.existingEntity(id)
    override fun allEntities(): List<Entity> = store.allEntities()
}

/**
 * Wires the phone integrations to the running app (iOS `WidgetSync` + the catalog / location / Live Activity hooks):
 * after every connect the entity catalog is saved, tracked states go to the widget cache and widgets / tiles /
 * controls redraw; changed entities follow, at most once a minute; followed entities update their notification at once.
 * Call [attach] once for every store the app makes, [signedOut] on sign-out.
 */
object PhoneIntegrations {
    private const val MIN_INTERVAL_MS = 60_000L

    private val pending = HashSet<String>()
    private var flushJob: Job? = null
    private val lastFlush = AtomicLong(0)

    fun attach(app: HomaticApp, store: HAStore) {
        val context = app.applicationContext
        val phone = Phone.of(context)
        val live = StoreLiveSource(store)
        HAQuickClient.liveSource = { if (store.connection.status.value == HAConnection.Status.Connected) live else null }

        val previousSynced = store.onSynced
        store.onSynced = { s ->
            previousSynced?.invoke(s)
            connected(app, phone, s)
        }
        val previousChanged = store.onChanged
        store.onChanged = { ids ->
            previousChanged?.invoke(ids)
            changed(app, phone, store, ids)
        }
    }

    /** After (re)connect: the catalog is saved and every tracked entity's fresh state goes out right away. */
    private fun connected(app: HomaticApp, phone: Phone, store: HAStore) {
        val context = app.applicationContext
        if (phone.catalog.save(EntityCatalog.items(store.allEntities(), store::isSecondary))) AppShortcuts.refresh(context)
        synchronized(pending) { pending.addAll(tracked(context, phone)) }
        flush(app, phone, store)
        LocationTracker.of(context).foregroundSync()
        PushManager.of(context).syncToken()
    }

    private fun tracked(context: Context, phone: Phone): Set<String> =
        phone.cache.tracked() + WidgetConfig.all(context) + TileConfig.all(context)

    private fun changed(app: HomaticApp, phone: Phone, store: HAStore, ids: List<String>) {
        val context = app.applicationContext
        val follow = FollowNotifications.following(context)
        val tracked = tracked(context, phone)
        var any = false
        for (id in ids) {
            if (id in follow) store.existingEntity(id)?.let { FollowNotifications.update(context, it) }
            if (id in tracked) { synchronized(pending) { pending.add(id) }; any = true }
        }
        if (!any || flushJob?.isActive == true) return
        val wait = (MIN_INTERVAL_MS - (System.currentTimeMillis() - lastFlush.get())).coerceAtLeast(0)
        flushJob = app.scope.launch { delay(wait); flush(app, phone, store) }
    }

    private fun flush(app: HomaticApp, phone: Phone, store: HAStore) {
        val ids = synchronized(pending) { pending.toList().also { pending.clear() } }
        if (ids.isEmpty()) return
        lastFlush.set(System.currentTimeMillis())
        phone.cache.store(ids.mapNotNull { store.existingEntity(it) }.map { WidgetEntityState(it) })
        redraw(app)
    }

    /** Widgets, tiles and the open controls panel read the cache again. */
    private fun redraw(app: HomaticApp) {
        val context = app.applicationContext
        app.scope.launch {
            runCatching { SwitchesWidget().updateAll(context) }
            runCatching { StateWidget().updateAll(context) }
            runCatching { StatesWidget().updateAll(context) }
        }
        TileConfig.requestRefreshAll(context)
        // Device Controls exist from Android 11; touching the service class earlier fails to load it.
        if (android.os.Build.VERSION.SDK_INT >= 30) HomaticControlsService.refresh()
    }

    /** The exposure list (or the catalog) changed: entities taken out show "not turned on", shortcuts follow. */
    fun reloadAll(context: Context) {
        val app = context.applicationContext as HomaticApp
        AppShortcuts.refresh(context)
        redraw(app)
    }

    /** After a widget / tile / control action, before the server's answer is in: the cached state flips at once. */
    fun afterAction(context: Context, entityID: String, state: String?) {
        val app = context.applicationContext as HomaticApp
        if (state != null) Phone.of(context).cache.optimistic(entityID, state)
        redraw(app)
    }

    /** Sign out: nothing of the old account stays on the home screen, in the shade, in shortcuts or in HA's trackers. */
    fun signedOut(context: Context) {
        val app = context.applicationContext as HomaticApp
        HAQuickClient.liveSource = null
        Phone.of(context).forgetAccount()
        FollowNotifications.stopAll(context)
        AppShortcuts.clear(context)
        LocationTracker.of(context).signedOut()
        PushManager.of(context).signedOut()
        redraw(app)
    }
}
