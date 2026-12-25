package com.istvanmakary.homatic.plugins.host

import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.boolValue
import com.istvanmakary.homatic.plugins.capabilities.IntegrationProfilesFrigate
import com.istvanmakary.homatic.plugins.capabilities.PluginCapabilities

/**
 * Which picture an `Image` node shows, decided on the host (the renderer loads the bytes). SDK 0.2.2: a Frigate event the
 * `frigate` profile returned to this card (`frigateEvent` + `frigateMedia`), a readable camera's live stream (`live`),
 * a readable entity's picture, or a `/local/` file.
 */
object PluginImageSource {
    /** Debug builds only (iOS `#if DEBUG`): a mock connection's paths need no signing. The app sets it from `BuildConfig.DEBUG_TOOLS`. */
    @Volatile var debugTools = false

    /** A Frigate event the `frigate` profile returned to this card: `instance/event`, on a readable camera's instance. */
    class FrigateRef(val instance: String, val eventID: String, val media: String) {
        val isClip: Boolean get() = media == "clip"
    }

    /** Where the picture comes from. `path` is server-relative; `signed`: needs `auth/sign_path` first; `refreshSeconds` 0 = once. */
    class Source(val path: String, val refreshSeconds: Double, val signed: Boolean)

    fun frigate(props: Map<String, JSON>, caps: PluginCapabilities?, store: HAStore): FrigateRef? {
        val ev = props["frigateEvent"].string ?: return null
        if (caps == null) return null
        val parts = ev.split('/', limit = 2)
        if (parts.size != 2 || caps.grantedIDs["frigate"]?.contains(parts[1]) != true ||
            parts[0] !in IntegrationProfilesFrigate.instances(store, caps.readable)) return null
        return FrigateRef(parts[0], parts[1], props["frigateMedia"].string ?: "thumbnail")
    }

    /** `live`: a readable camera's stream over the still (the app's shared camera player). */
    fun liveCamera(props: Map<String, JSON>, caps: PluginCapabilities?, store: HAStore): String? {
        if (props["live"].boolValue != true || frigate(props, caps, store) != null) return null
        val id = props["entity"].string ?: return null
        return id.takeIf { it.startsWith("camera.") && caps?.canRead(it) == true }
    }

    /** The still to load, or null (placeholder). Frigate clips have no still: the renderer plays [clipPath]. */
    fun source(props: Map<String, JSON>, caps: PluginCapabilities?, store: HAStore): Source? {
        if (props["frigateEvent"] != null) {
            val f = frigate(props, caps, store)
            if (f == null || f.isClip) return null
            // The integration's authenticated proxies (the notifications proxy can be turned off in its options).
            return Source("/api/frigate/${f.instance}/${if (f.media == "snapshot") "snapshot" else "thumbnail"}/${f.eventID}", 0.0, true)
        }
        val id = props["entity"].string
        if (id != null) {
            if (caps?.canRead(id) != true) return null
            val a = store.entity(id).value.attributes
            val pic = a["entity_picture"].string ?: a["entity_picture_local"].string ?: return null
            // A live camera's still refreshes every 10 s until the stream shows.
            val r = if (liveCamera(props, caps, store) != null) 10.0 else props["refreshSeconds"].double ?: 0.0
            return Source(pic, if (id.startsWith("camera.") && r > 0) maxOf(5.0, r) else 0.0, false)
        }
        val p = props["path"].string
        if (p != null && p.startsWith("/local/") && ".." !in p && "%" !in p) return Source(p, 0.0, false)
        return null
    }

    /** The Frigate clip's server path (signed for 10 minutes with `auth/sign_path`; the token never reaches JS). */
    fun clipPath(f: FrigateRef) = "/api/frigate/${f.instance}/notifications/${f.eventID}/clip.mp4"

    /** `auth/sign_path`: Frigate's proxy views need the user's session; the signature is short-lived and path-bound. */
    suspend fun sign(path: String, store: HAStore, expires: Int): String? {
        if (debugTools && store.connection.mock != null) return path
        val r = runCatching {
            store.connection.command(com.istvanmakary.homatic.core.jsonOf("type" to "auth/sign_path", "path" to path, "expires" to expires), 10_000)
        }.getOrNull()
        return r["path"].string
    }
}
