package com.istvanmakary.homatic.shortcuts

import android.content.Context
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.istvanmakary.homatic.ActionTrampolineActivity
import com.istvanmakary.homatic.core.exposure.EntityCatalog
import com.istvanmakary.homatic.core.exposure.WidgetDomains
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.widgets.Phone
import com.istvanmakary.homatic.widgets.WidgetIcons

/**
 * App Shortcuts (launcher long-press, and shortcuts pinned to the home screen): a device's toggle or a scene's run.
 * Dynamic shortcuts are the favourites picked in "Assistant, widgets & shortcuts"; every shortcut starts the trampoline
 * (authentication for unlocking / opening), and only exposed entities have one – taking an entity out of the list
 * removes its dynamic shortcut and disables pinned copies.
 */
object AppShortcuts {
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("shortcuts", Context.MODE_PRIVATE)

    /** Entities that can be a shortcut: what a tap can switch or run. */
    val domains: Set<String> = WidgetDomains.toggles + WidgetDomains.actions

    private fun shortcutID(entityID: String) = "entity:$entityID"

    fun favourites(context: Context): List<String> =
        prefs(context).getString("favourites", null)?.split(',')?.filter { it.isNotEmpty() } ?: emptyList()

    fun isFavourite(context: Context, id: String) = id in favourites(context)

    fun setFavourite(context: Context, id: String, on: Boolean) {
        val now = favourites(context)
        val next = if (on) (now - id) + id else now - id
        prefs(context).edit().putString("favourites", next.joinToString(",")).apply()
        refresh(context)
    }

    private fun info(context: Context, item: EntityCatalog.Item): ShortcutInfoCompat {
        val px = (108 * context.resources.displayMetrics.density).toInt()
        val bitmap = WidgetIcons.disc(context, item.icon, 0xFF3F6FE0.toInt(), px, discAlpha = 1f, glyphColor = 0xFFFFFFFF.toInt())
        return ShortcutInfoCompat.Builder(context, shortcutID(item.id))
            .setShortLabel(item.name.take(10).ifEmpty { item.id }).setLongLabel(item.name)
            .setIcon(IconCompat.createWithBitmap(bitmap))
            .setIntent(ActionTrampolineActivity.intent(context, item.id, ActionTrampolineActivity.KIND_TOGGLE, "shortcut"))
            .build()
    }

    /** Rebuilds the dynamic shortcuts and enables / disables the pinned ones to match the exposure list and catalog. */
    fun refresh(context: Context) {
        val phone = Phone.of(context)
        val x = phone.exposure()
        val byID = phone.catalog.load().associateBy { it.id }
        val wanted = favourites(context).filter { x.isExposed(it) && it.substringBefore('.') in domains }.mapNotNull { byID[it] }
            .take(ShortcutManagerCompat.getMaxShortcutCountPerActivity(context).coerceAtMost(4))
        runCatching {
            ShortcutManagerCompat.setDynamicShortcuts(context, wanted.map { info(context, it) })
            val pinned = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED).map { it.id.removePrefix("entity:") }
            val (on, off) = pinned.partition { x.isExposed(it) }
            ShortcutManagerCompat.enableShortcuts(context, on.mapNotNull { byID[it] }.map { info(context, it) })
            ShortcutManagerCompat.disableShortcuts(context, off.map { shortcutID(it) }, tr("Not turned on"))
        }
    }

    fun canPin(context: Context) = ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    /** Asks the launcher to pin the entity's shortcut (the user confirms in the launcher). */
    fun pin(context: Context, item: EntityCatalog.Item): Boolean {
        if (!Phone.of(context).isExposed(item.id) || !canPin(context)) return false
        return ShortcutManagerCompat.requestPinShortcut(context, info(context, item), null)
    }

    /** Sign out: no shortcut of the old account stays. */
    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
        runCatching {
            ShortcutManagerCompat.removeAllDynamicShortcuts(context)
            val pinned = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED).map { it.id }
            ShortcutManagerCompat.disableShortcuts(context, pinned, tr("Sign in to Homatic first."))
        }
    }
}
