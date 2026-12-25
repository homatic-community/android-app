package com.istvanmakary.homatic.core.push

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.format.DeepLink
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import kotlinx.serialization.json.JsonObject
import java.net.URI

/**
 * One Home Assistant notification as the relay hands it over in an FCM data message (`auth-page/worker.js`
 * `fcmMessage`: `message`, `title`, `data` = HA's notification `data` as JSON text, the Companion app's format).
 * Read by the messaging service (image, buttons) and on taps / button presses (iOS `PushContent`).
 */
class PushContent(val message: String, val title: String?, val data: Map<String, JSON>) {
    data class Action(
        val id: String,
        val title: String,
        val destructive: Boolean,
        val authenticationRequired: Boolean,
        val textInput: Boolean,
        val uri: String?,
    )

    /** Up to 10 like iOS; Android itself shows the first 3. */
    val actions: List<Action>
        get() = (data["actions"].array ?: emptyList()).take(10).mapNotNull { a ->
            val id = a["action"].string ?: return@mapNotNull null
            val title = a["title"].string ?: return@mapNotNull null
            Action(id, title, a["destructive"].bool ?: false, a["authenticationRequired"].bool ?: false,
                a["behavior"].string == "textInput", a["uri"].string)
        }

    sealed interface Image {
        /** On the HA server (`/api/camera_proxy/...`, `/media/...`): fetched with the token. */
        data class Ha(val path: String) : Image
        /** Anywhere else (https only): fetched without it. */
        data class External(val url: String) : Image
    }

    /** `image`, `attachment.url`, or a camera's current picture (`entity_id: camera.x`). */
    val image: Image?
        get() {
            val s = data["image"].string ?: data["attachment"]["url"].string
            if (s != null) {
                if (s.startsWith("/")) return Image.Ha(s.drop(1))
                val u = runCatching { URI(s) }.getOrNull()
                return if (u?.scheme == "https" && !u.host.isNullOrEmpty()) Image.External(s) else null
            }
            val id = data["entity_id"].string
            return if (id != null && id.startsWith("camera.")) Image.Ha("api/camera_proxy/$id") else null
        }

    /** Where a tap goes: `url` if it is a Homatic link, else the entity's more-info sheet. */
    val link: String?
        get() {
            data["url"].string?.let { s -> if (runCatching { URI(s).scheme }.getOrNull() == "homatic") return s }
            return data["entity_id"].string?.let(DeepLink::entity)
        }

    /** HA's `subtitle` (a line under the title). */
    val subtitle: String? get() = data["subtitle"].string?.takeIf { it.isNotEmpty() }

    /** HA's `group`: notifications of one group stack together (iOS thread-id). */
    val group: String? get() = data["group"].string?.takeIf { it.isNotEmpty() }?.take(64)

    enum class Interruption { Passive, Active, TimeSensitive }

    /** `push.interruption-level` (Companion format); `critical` and anything unknown count as none (iOS: needs an entitlement). */
    val interruption: Interruption?
        get() = when (data["push"]["interruption-level"].string) {
            "passive" -> Interruption.Passive
            "active" -> Interruption.Active
            "time-sensitive" -> Interruption.TimeSensitive
            else -> null
        }

    /** `ttl` seconds (the relay passes it to FCM; a notification delivered late still goes away after it). */
    val ttlSeconds: Int? get() = data["ttl"].int?.takeIf { it > 0 }?.coerceAtMost(2_419_200)

    /** HA's `tag`: a newer notification with the same tag replaces the older one. */
    val tag: String? get() = data["tag"].string?.take(64)

    /** The `mobile_app_notification_action` event the Companion app fires too, so existing automations match. */
    fun actionEvent(action: String, reply: String?): JSON {
        val eventData = (data["action_data"].obj ?: emptyMap()).toMutableMap()
        eventData["action"] = json(action)
        if (reply != null) eventData["reply_text"] = json(reply)
        data["tag"]?.let { eventData["tag"] = it }
        return json(mapOf(
            "type" to "fire_event",
            "data" to mapOf("event_type" to "mobile_app_notification_action", "event_data" to JsonObject(eventData)),
        ))
    }

    fun uri(action: String): String? = actions.firstOrNull { it.id == action }?.uri

    /** Back into a data map (notification taps / buttons carry it in their intent). */
    fun toFcmData(): Map<String, String> = buildMap {
        put("message", message)
        title?.let { put("title", it) }
        put("data", JsonObject(data).toString())
    }

    companion object {
        /** The relay HA posts notifications to (`auth-page/worker.js`). */
        const val PUSH_URL = "https://auth.homatic.app/push"

        /** `fcm:<token>`: the relay sends these through FCM (APNs tokens are `sandbox:` / `prod:`). */
        fun token(fcmToken: String): String = "fcm:$fcmToken"

        /** The `app_data` HA keeps for pushing; empty without a token (location-only registration). */
        fun appData(token: String?): Map<String, String> =
            if (token == null) emptyMap() else mapOf("push_url" to PUSH_URL, "push_token" to token)

        /** null without a `message`; a malformed `data` counts as none. */
        fun from(fcm: Map<String, String>): PushContent? {
            val message = fcm["message"] ?: return null
            val data = fcm["data"]?.let { runCatching { parseJson(it).obj }.getOrNull() } ?: emptyMap()
            return PushContent(message, fcm["title"], data)
        }
    }
}
