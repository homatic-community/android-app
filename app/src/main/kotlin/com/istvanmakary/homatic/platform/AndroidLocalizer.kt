package com.istvanmakary.homatic.platform

import android.content.Context
import com.istvanmakary.homatic.L10nKeys
import com.istvanmakary.homatic.core.Localizer

/** :core's iOS-keyed strings from the generated Android resources (`L10nKeys`, scripts/xcstrings-to-android.mjs). */
class AndroidLocalizer(private val context: Context) : Localizer {
    override fun localize(key: String, args: List<Any?>): String? {
        val res = context.resources
        L10nKeys.plurals[key]?.let { id ->
            val n = (args.firstOrNull() as? Number)?.toInt() ?: 0
            return res.getQuantityString(id, n, *args.map(::arg).toTypedArray())
        }
        val id = L10nKeys.strings[key] ?: return null
        return if (args.isEmpty()) res.getString(id) else res.getString(id, *args.map(::arg).toTypedArray())
    }

    /** iOS `%lld` became `%d`: whole Doubles pass as Long. */
    private fun arg(a: Any?): Any? = when (a) {
        is Int -> a.toLong()
        else -> a
    }
}
