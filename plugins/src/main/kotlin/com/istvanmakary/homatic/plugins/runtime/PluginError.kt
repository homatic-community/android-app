package com.istvanmakary.homatic.plugins.runtime

/** What a plugin request can fail with. Only [code] crosses into JS (no paths, URLs or server details). */
sealed class PluginError(val detail: String, val code: String) : Exception("$code: $detail") {
    /** Not allowed by the manifest, the card's config or an integration profile. */
    class Denied(detail: String) : PluginError(detail, "EDENIED")
    class Failed(detail: String) : PluginError(detail, "EFAILED")
    class Invalid(detail: String) : PluginError(detail, "EINVALID")
    class Limit(detail: String) : PluginError(detail, "ELIMIT")
    class Unavailable(detail: String) : PluginError(detail, "EUNAVAILABLE")

    override fun equals(other: Any?) = other is PluginError && other::class == this::class && other.detail == detail
    override fun hashCode() = code.hashCode() * 31 + detail.hashCode()
}
