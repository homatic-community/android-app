package com.istvanmakary.homatic.core.format

import java.net.URI

/** `homatic://entity/<entity_id>`: a widget / Live Activity tap opens the entity's more-info sheet in the app. */
object DeepLink {
    /** The URL text for an entity (characters not allowed in a URL are percent-encoded). */
    fun entity(entityID: String): String? = runCatching { URI("homatic", "entity", "/$entityID", null).toASCIIString() }.getOrNull()

    /** The entity id of a `homatic://entity/<id>` URL, null for anything else (other scheme or host, malformed id). */
    fun entityID(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme != "homatic" || uri.host != "entity") return null
        // URL.lastPathComponent: percent-decoded, trailing slashes ignored
        val id = (uri.path ?: "").trimEnd('/').substringAfterLast('/')
        val valid = id.split('.').count { it.isNotEmpty() } == 2 && id.all { it.isLetter() || it.isDigit() || it == '_' || it == '.' }
        return if (valid) id else null
    }
}
