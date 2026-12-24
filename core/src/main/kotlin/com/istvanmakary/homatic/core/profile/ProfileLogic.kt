package com.istvanmakary.homatic.core.profile

import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.HARoute
import com.istvanmakary.homatic.core.tr
import java.time.Instant

/** Pure rules behind the Profile tab and its settings pages (iOS `UserAvatar`, `TextSize`, `AppLanguage`, `HAConnection` status texts). */
object UserInitials {
    /** Up to two initials, like HA's frontend ("Kovács Anna" → "KA"). */
    fun of(name: String): String =
        name.split(' ').filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }
}

/**
 * In-app text size (like the web app's page zoom): the system setting by default, or a fixed size. iOS maps them to
 * Dynamic Type sizes; [scale] is the same ratio to the default (large = 17 pt) as a font scale.
 */
enum class TextSize(val raw: String, val scale: Float?) {
    System("", null),
    XSmall("xSmall", 14f / 17),
    Small("small", 15f / 17),
    Medium("medium", 1f),
    Large("large", 19f / 17),
    XLarge("xLarge", 21f / 17);

    val title: String
        get() = when (this) {
            System -> tr("System")
            XSmall -> tr("Extra small")
            Small -> tr("Small")
            Medium -> tr("Default")
            Large -> tr("Large")
            XLarge -> tr("Extra large")
        }

    companion object {
        /** The saved raw value; anything unknown follows the system. */
        fun parse(raw: String?): TextSize = entries.firstOrNull { it.raw == raw } ?: System
    }
}

/** App language: the OS language by default, or a fixed one (Android 13+ per-app language). */
enum class AppLanguage(val tag: String) {
    System(""), En("en"), Hu("hu");

    val title: String
        get() = when (this) {
            System -> tr("System")
            En -> "English"
            Hu -> "Magyar"
        }

    companion object {
        /** From an application locale list's first language tag (e.g. "hu-HU"); empty / unknown: [System]. */
        fun fromTag(tag: String?): AppLanguage {
            val lang = tag?.substringBefore('-')?.lowercase().orEmpty()
            return entries.firstOrNull { it.tag.isNotEmpty() && it.tag == lang } ?: System
        }
    }
}

/** The server page's and Profile row's status texts. */
object ConnectionText {
    /** Full status for the server page ("Connected · Local", or the error message). */
    fun full(status: HAConnection.Status, route: HARoute?): String = when (status) {
        HAConnection.Status.Connected -> tr("Connected") + (route?.let { " · ${it.title}" } ?: "")
        HAConnection.Status.Connecting -> tr("Connecting…")
        HAConnection.Status.Disconnected -> tr("Disconnected")
        is HAConnection.Status.Failed -> status.message
    }

    /** One word for the Profile row: the route when connected. */
    fun short(status: HAConnection.Status, route: HARoute?): String = when (status) {
        HAConnection.Status.Connected -> route?.title ?: tr("Connected")
        HAConnection.Status.Connecting -> tr("Connecting…")
        HAConnection.Status.Disconnected, is HAConnection.Status.Failed -> tr("Disconnected")
    }
}

/** The client certificate row: a certificate past its date is shown as expired (warning, red date). */
object CertificateExpiry {
    fun isExpired(expires: Instant?, now: Instant): Boolean = expires != null && expires.isBefore(now)
}
