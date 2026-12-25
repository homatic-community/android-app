package com.istvanmakary.homatic.widgets

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.istvanmakary.homatic.ActionTrampolineActivity
import com.istvanmakary.homatic.MainActivity
import com.istvanmakary.homatic.core.format.DeepLink

/** The entities each placed widget shows (picked in [WidgetConfigActivity]); not secret, so plain preferences. */
object WidgetConfig {
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("widget_config", Context.MODE_PRIVATE)

    fun get(context: Context, appWidgetId: Int): List<String> =
        prefs(context).getString("w$appWidgetId", null)?.split(',')?.filter { it.isNotEmpty() } ?: emptyList()

    fun set(context: Context, appWidgetId: Int, ids: List<String>) {
        prefs(context).edit().putString("w$appWidgetId", ids.joinToString(",")).apply()
    }

    fun remove(context: Context, appWidgetIds: IntArray) {
        prefs(context).edit().also { e -> appWidgetIds.forEach { e.remove("w$it") } }.apply()
    }

    /** Every entity any widget shows (what the app keeps current while it runs). */
    fun all(context: Context): Set<String> =
        prefs(context).all.filterKeys { it.startsWith("w") }.values.flatMap { (it as? String)?.split(',').orEmpty() }.filter { it.isNotEmpty() }.toSet()
}

/** The intents widgets, tiles and notifications wrap: an action always goes through the trampoline, a tap on a state only opens. */
object PhoneIntents {
    /** Toggle / run, behind the trampoline's authentication for locks and covers. */
    fun action(context: Context, entityID: String, source: String): Intent =
        ActionTrampolineActivity.intent(context, entityID, ActionTrampolineActivity.KIND_TOGGLE, source)

    /** Opens the entity's more-info in the app; never performs anything (`homatic://entity/<id>`). */
    fun open(context: Context, entityID: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(DeepLink.entity(entityID) ?: "homatic://entity/")).setClass(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun openApp(context: Context): Intent =
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
}
