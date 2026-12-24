package com.istvanmakary.homatic.core

/**
 * Localization by the iOS key (the English source text of `Localizable.xcstrings`), so :core and the iOS code share
 * keys. The app installs a localizer backed by Android resources (generated `L10nKeys`); tests install one that reads
 * the xcstrings file. Without one, the key itself is formatted (English).
 */
fun interface Localizer {
    /** `key` with `%@` / `%lld` placeholders; `args` in order. Null: no translation (falls back to the key). */
    fun localize(key: String, args: List<Any?>): String?
}

object L10n {
    @Volatile var localizer: Localizer? = null

    fun tr(key: String, vararg args: Any?): String =
        localizer?.localize(key, args.toList()) ?: formatKey(key, args.toList())

    /** Fills iOS placeholders (`%@`, `%lld`, `%d`, `%1$@`) in order or by position. */
    fun formatKey(template: String, args: List<Any?>): String {
        var n = 0
        return PLACEHOLDER.replace(template) { m ->
            if (m.value == "%%") return@replace "%"
            val pos = m.groupValues[1].removeSuffix("$").toIntOrNull()
            val i = if (pos != null) pos - 1 else n++
            val a = args.getOrNull(i)
            when {
                a is Double && m.groupValues[2].endsWith("f") -> String.format(java.util.Locale.ROOT, "%" + m.groupValues[2].removePrefix("l"), a)
                a is Double -> numberText(a)
                else -> a?.toString() ?: ""
            }
        }
    }

    private val PLACEHOLDER = Regex("%%|%(\\d+\\$)?(lld|ld|llu|lu|d|u|@|\\.\\d+f|f)")
}

/** Shorthand used across :core, like Swift's `String(localized:)`. */
fun tr(key: String, vararg args: Any?): String = L10n.tr(key, *args)
