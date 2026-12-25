package com.istvanmakary.homatic.shortcuts

import android.content.Context
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.istvanmakary.homatic.ActionTrampolineActivity
import com.istvanmakary.homatic.core.exposure.EntityCatalog
import com.istvanmakary.homatic.core.exposure.ShortcutVariants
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


    fun favourites(context: Context): List<String> =
        prefs(context).getString("favourites", null)?.split(',')?.filter { it.isNotEmpty() } ?: emptyList()

    fun isFavourite(context: Context, id: String) = id in favourites(context)

    fun setFavourite(context: Context, id: String, on: Boolean) {
        val now = favourites(context)
        val next = if (on) (now - id) + id else now - id
        prefs(context).edit().putString("favourites", next.joinToString(",")).apply()
        refresh(context)
    }

    /** The label of a variant ("Toggle", "Turn On", "Open or Unlock" for a lock's / cover's "on"...). */
    fun variantTitle(domain: String, kind: String): String = when {
        domain in WidgetDomains.actions -> tr("Run Scene or Script")
        kind == ShortcutVariants.ON && domain in WidgetDomains.guarded -> tr("Open or Unlock")
        kind == ShortcutVariants.ON -> tr("Turn On")
        kind == ShortcutVariants.OFF -> tr("Turn Off")
        else -> tr("Toggle")
    }

    private fun info(context: Context, item: EntityCatalog.Item, kind: String = ShortcutVariants.TOGGLE): ShortcutInfoCompat {
        val px = (108 * context.resources.displayMetrics.density).toInt()
        val bitmap = WidgetIcons.disc(context, item.icon, 0xFF3F6FE0.toInt(), px, discAlpha = 1f, glyphColor = 0xFFFFFFFF.toInt())
        val long = if (kind == ShortcutVariants.TOGGLE) item.name else "${variantTitle(item.domain, kind)}: ${item.name}"
        return ShortcutInfoCompat.Builder(context, ShortcutVariants.shortcutID(item.id, kind))
            .setShortLabel(item.name.take(10).ifEmpty { item.id }).setLongLabel(long)
            .setIcon(IconCompat.createWithBitmap(bitmap))
            .setIntent(ActionTrampolineActivity.intent(context, item.id, kind, "shortcut"))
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
            val pinned = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED).mapNotNull { sc -> ShortcutVariants.parse(sc.id) }
            val (on, off) = pinned.partition { (id, _) -> x.isExposed(id) && byID[id] != null }
            ShortcutManagerCompat.enableShortcuts(context, on.map { (id, kind) -> info(context, byID.getValue(id), kind) })
            ShortcutManagerCompat.disableShortcuts(context, off.map { (id, kind) -> ShortcutVariants.shortcutID(id, kind) }, tr("Not turned on"))
        }
    }

    fun canPin(context: Context) = ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    /** Asks the launcher to pin the entity's shortcut (the user confirms in the launcher). */
    fun pin(context: Context, item: EntityCatalog.Item, kind: String = ShortcutVariants.TOGGLE): Boolean {
        if (!Phone.of(context).isExposed(item.id) || !canPin(context) || kind !in ShortcutVariants.of(item.domain)) return false
        return ShortcutManagerCompat.requestPinShortcut(context, info(context, item, kind), null)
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
