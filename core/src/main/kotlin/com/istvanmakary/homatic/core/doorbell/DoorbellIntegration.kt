package com.istvanmakary.homatic.core.doorbell

import com.istvanmakary.homatic.core.HAError
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/**
 * The Homatic integration in Home Assistant (iOS `DoorbellRemote`): the doorbells are set up there once for every
 * device, and HA itself rings the devices on its list – no automation written by the app, no admin needed. Without it
 * (`unknown_command`) each device keeps its own setup and [DoorbellAutomation].
 */
data class DoorbellRemote(
    val doorbells: List<DoorbellConfig>,
    /** This device in HA (found by its webhook id); null: not registered (notifications and location off). */
    val device: Device? = null,
) {
    data class Device(val id: String, val name: String, val service: String, /** Rings with the app closed. */ val ring: Boolean)

    /** The same shape as `homatic/doorbells`' result (how it's kept for the next launch). */
    fun toJson(): JsonObject = JsonObject(mapOf(
        "doorbells" to JsonArray(doorbells.map { c -> JsonObject(c.payload + (c.id?.let { mapOf("id" to json(it)) } ?: emptyMap())) }),
        "device" to (device?.let { jsonOf("id" to it.id, "name" to it.name, "service" to it.service, "ring" to it.ring) } ?: JsonNull),
    ))

    companion object {
        /** `homatic/doorbells`' result; null: not that shape. The doorbell's `id` is its subentry id (unlike in a push). */
        fun fromResult(j: JSON?): DoorbellRemote? {
            val list = j["doorbells"].array ?: return null
            val d = j["device"]
            return DoorbellRemote(
                list.mapNotNull { e -> DoorbellConfig.fromPayload(e)?.copy(id = e["id"].string) },
                d["id"].string?.let { Device(it, d["name"].string.orEmpty(), d["service"].string.orEmpty(), d["ring"].bool ?: false) },
            )
        }
    }
}

/** One Homatic device in HA (`homatic/devices`, admins only; iOS `HomaticDevice`). */
data class HomaticDevice(
    val id: String,
    val name: String,
    val service: String,
    val user: String? = null,
    val ring: Boolean,
    /** `no_push`, `no_voip`, `old_app`: why it can't ring with the app closed. */
    val problems: List<String> = emptyList(),
) {
    companion object {
        fun from(j: JSON): HomaticDevice? {
            val id = j["id"].string ?: return null
            return HomaticDevice(id, j["name"].string.orEmpty().replace(" Homatic", ""), j["service"].string.orEmpty(), j["user"].string,
                j["ring"].bool ?: false, j["problems"].array.orEmpty().mapNotNull { it.string })
        }

        fun list(result: JSON?): List<HomaticDevice> = result["devices"].array.orEmpty().mapNotNull(::from)
    }
}

/**
 * Where this device's doorbells come from, per server (iOS `DoorbellIntegration`): asked at every connect, kept for
 * the next launch (the watcher starts before the socket answers). `storage`: string prefs; `local`: this device's own
 * setup of a server (when there's no integration).
 */
class DoorbellIntegration(private val storage: Storage, private val local: (String) -> DoorbellConfig?) {
    interface Storage {
        fun get(key: String): String?
        fun put(key: String, value: String?)
    }

    private val remotes = HashMap<String, DoorbellRemote?>()
    private val _version = MutableStateFlow(0)
    /** Bumped whenever an answer changes what's known. */
    val version: StateFlow<Int> = _version.asStateFlow()

    /** The integration's answer; null: no integration (or not asked yet, nothing kept). */
    fun remote(server: String): DoorbellRemote? = synchronized(remotes) {
        remotes.getOrPut(server) { storage.get(key(server))?.let { runCatching { DoorbellRemote.fromResult(parseJson(it)) }.getOrNull() } }
    }

    /** The doorbells this device reacts to: the integration's, else the one set up on this device. */
    fun configs(server: String): List<DoorbellConfig> = remote(server)?.doorbells ?: listOfNotNull(local(server))

    fun set(r: DoorbellRemote?, server: String) {
        synchronized(remotes) { remotes[server] = r }
        storage.put(key(server), r?.toJson()?.toString())
        _version.update { it + 1 }
    }

    /**
     * Asks HA. `unknown_command`: no integration – back to this device's own setup. Any other failure keeps what was
     * known (a reconnect mustn't switch a device back to a setup it never had).
     */
    suspend fun refresh(server: String, send: suspend (JsonObject) -> JSON, webhookID: String?) {
        when (val f = fetch(send, webhookID)) {
            is Fetched.Integration -> if (f.remote != remote(server)) set(f.remote, server)
            Fetched.None -> if (remote(server) != null) set(null, server)
            Fetched.Failed -> {}
        }
    }

    /** Rings `device` (a `mobile_app` entry id) with the app closed, or stops: one's own device for anyone, any for admins. */
    suspend fun setRing(server: String, device: String, on: Boolean, send: suspend (JsonObject) -> JSON) {
        send(jsonOf("type" to "homatic/doorbell/ring", "device" to device, "enabled" to on))
        val r = remote(server) ?: return
        if (r.device?.id == device) set(r.copy(device = r.device.copy(ring = on)), server)
    }

    sealed interface Fetched {
        data class Integration(val remote: DoorbellRemote) : Fetched
        data object None : Fetched
        data object Failed : Fetched
    }

    companion object {
        suspend fun fetch(send: suspend (JsonObject) -> JSON, webhookID: String?): Fetched = try {
            val msg = jsonOf("type" to "homatic/doorbells", *listOfNotNull(webhookID?.let { "webhook_id" to it }).toTypedArray())
            DoorbellRemote.fromResult(send(msg))?.let { Fetched.Integration(it) } ?: Fetched.Failed
        } catch (e: CancellationException) {
            throw e
        } catch (_: HAError.UnknownCommand) {
            Fetched.None
        } catch (_: Exception) {
            Fetched.Failed
        }

        /** Every Homatic device (admins). */
        suspend fun devices(send: suspend (JsonObject) -> JSON): List<HomaticDevice> = HomaticDevice.list(send(jsonOf("type" to "homatic/devices")))

        private fun key(server: String) = "doorbell_remote.$server"
    }
}
