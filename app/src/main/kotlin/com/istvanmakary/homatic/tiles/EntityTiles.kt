package com.istvanmakary.homatic.tiles

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.istvanmakary.homatic.core.exposure.WidgetItem
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.widgets.Phone
import com.istvanmakary.homatic.widgets.PhoneIntents
import com.istvanmakary.homatic.widgets.WidgetIcons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Which entity each Quick Settings slot shows (picked in [TileConfigActivity]). Not secret. */
object TileConfig {
    const val SLOTS = 4
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("tile_config", Context.MODE_PRIVATE)

    fun get(context: Context, slot: Int): String? = prefs(context).getString("slot$slot", null)?.takeIf { it.isNotEmpty() }

    fun set(context: Context, slot: Int, entityID: String?) {
        prefs(context).edit().apply { if (entityID == null) remove("slot$slot") else putString("slot$slot", entityID) }.apply()
        requestRefresh(context, slot)
    }

    fun all(context: Context): List<String> = (1..SLOTS).mapNotNull { get(context, it) }

    private val services = listOf(EntityTile1::class.java, EntityTile2::class.java, EntityTile3::class.java, EntityTile4::class.java)

    fun requestRefresh(context: Context, slot: Int) {
        runCatching { TileService.requestListeningState(context, ComponentName(context, services[slot - 1])) }
    }

    fun requestRefreshAll(context: Context) { for (s in 1..SLOTS) requestRefresh(context, s) }
}

/**
 * One configurable Quick Settings tile: a device's on / off (a scene or script: run). The tap runs the trampoline
 * (`ActionTrampolineActivity`: authentication for unlocking / opening, one call over REST or the app's socket) after the
 * phone is unlocked; the tile only shows the cached or freshly loaded state. Long-press opens [TileConfigActivity].
 */
abstract class EntityTileService(private val slot: Int) : TileService() {
    private var scope: CoroutineScope? = null
    private var job: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main).also { scope = it }
        draw(cachedItem())
        job = s.launch {
            val fresh = withTimeoutOrNull(8_000) { freshItem() }
            if (fresh != null) draw(fresh)
        }
    }

    override fun onStopListening() {
        scope?.cancel(); scope = null; job = null
        super.onStopListening()
    }

    private fun entityID() = TileConfig.get(this, slot)

    private fun cachedItem(): WidgetItem? {
        val id = entityID() ?: return null
        val phone = Phone.of(this)
        val item = phone.items(phone.resolve(listOf(id)), phone.cached(listOf(id))).firstOrNull()
        return item
    }

    private suspend fun freshItem(): WidgetItem? {
        val id = entityID() ?: return null
        val phone = Phone.of(this)
        phone.cache.request(listOf(id))
        return phone.items(phone.resolve(listOf(id)), phone.load(listOf(id))).firstOrNull()
    }

    private fun draw(item: WidgetItem?) {
        val tile = qsTile ?: return
        if (item == null) {
            tile.label = tr("Device")
            tile.subtitleCompat(tr("Long-press to choose"))
            tile.state = Tile.STATE_UNAVAILABLE
            tile.icon = Icon.createWithBitmap(WidgetIcons.glyph(this, "mdi:view-dashboard-outline", 0xFFFFFFFF.toInt(), px(24)))
        } else {
            tile.label = item.name
            tile.subtitleCompat(item.valueText)
            tile.state = when {
                !item.enabled || item.isUnavailable -> Tile.STATE_UNAVAILABLE
                item.isOn && !item.isAction -> Tile.STATE_ACTIVE
                else -> Tile.STATE_INACTIVE
            }
            tile.icon = Icon.createWithBitmap(WidgetIcons.glyph(this, item.icon, 0xFFFFFFFF.toInt(), px(24)))
        }
        tile.updateTile()
    }

    private fun px(dp: Int) = (dp * resources.displayMetrics.density).toInt()

    override fun onClick() {
        val id = entityID() ?: return
        // Nothing runs for an entity taken out of the exposure list.
        if (!Phone.of(this).isExposed(id)) return
        unlockAndRun {
            val intent = PhoneIntents.action(this, id, "tile")
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, slot, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            } else {
                @Suppress("DEPRECATION") @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated") startActivityAndCollapse(intent)
            }
        }
    }
}

private fun Tile.subtitleCompat(text: String) { if (Build.VERSION.SDK_INT >= 29) subtitle = text }

class EntityTile1 : EntityTileService(1)
class EntityTile2 : EntityTileService(2)
class EntityTile3 : EntityTileService(3)
class EntityTile4 : EntityTileService(4)
