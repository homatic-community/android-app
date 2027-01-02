package com.istvanmakary.homatic.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.Request
import java.util.concurrent.TimeUnit

sealed class HAError(message: String, val kind: String) : Exception(message) {
    class NotConnected : HAError(tr("Not connected"), "notConnected")
    class AuthFailed(val detail: String) : HAError(tr("Authentication failed: %@", detail), "authFailed")
    class Server(detail: String) : HAError(detail, "server")
    /** `lovelace/config` of a dashboard nobody took control of (`config_not_found`). */
    class ConfigNotFound : HAError(tr("No config found."), "configNotFound")
    /** A command HA doesn't know (`unknown_command`): the integration behind it (e.g. Homatic) isn't installed. */
    class UnknownCommand(detail: String) : HAError(detail, "unknownCommand")
    class Timeout : HAError(tr("The server is not responding"), "timeout")
    class NotHome : HAError(tr("The local address is unreachable and no remote address is set"), "notHome")
}

/**
 * The device's current network, from `ConnectivityManager.NetworkCallback` in the app (NWPath on iOS).
 * `signature` changes whenever a re-pick is worth it (transport, interfaces).
 */
data class NetworkPath(
    val satisfied: Boolean,
    val wifi: Boolean,
    val ethernet: Boolean,
    val cellular: Boolean,
    val vpn: Boolean = false,
    val signature: String = "$satisfied|$wifi|$cellular|$ethernet|$vpn",
)

/**
 * Local vs remote (Nabu Casa): shared by the app's socket ([HAConnection]) and the headless REST client
 * ([HAQuickClient]: widgets, tiles, shortcuts), which has no network callback of its own and passes a one-off path.
 */
enum class HARoute {
    local, remote;

    val title: String get() = if (this == local) tr("Local") else tr("Remote")

    companion object {
        /** Local failed less than this long ago → remote for now. */
        const val LOCAL_FAILED_HOLD_MS = 60_000L

        /**
         * Local on a home Wi-Fi (by name, if set and readable); without a readable name, local when it answers like an
         * HA server (checked without the token). Cellular, other Wi-Fi, or local failing → remote. Over a VPN: always local.
         * The decision itself is pure ([decide]) so the parity vectors can run it; this wires the probes.
         */
        suspend fun pick(
            c: Credentials,
            path: NetworkPath?,
            localFailedAgoMs: Long? = null,
            currentSSID: (suspend () -> String?)? = null,
            probe: suspend (HttpUrl) -> Boolean = { looksLikeHA(it) },
        ): Pair<HttpUrl, HARoute>? = decide(
            c, path, localFailedAgoMs,
            ssid = { if (c.homeSSIDs.isEmpty()) null else currentSSID?.invoke() },
            looksLikeHA = { probe(it) },
        )

        suspend fun decide(
            c: Credentials,
            path: NetworkPath?,
            localFailedAgoMs: Long?,
            ssid: suspend () -> String?,
            looksLikeHA: suspend (HttpUrl) -> Boolean,
        ): Pair<HttpUrl, HARoute>? {
            val local = c.localURL ?: return c.remoteURL?.let { it to remote }
            if (c.viaVPN) return local to HARoute.local
            val remoteURL = c.remoteURL ?: return local to HARoute.local
            if (path != null && path.satisfied && !path.wifi && !path.ethernet) return remoteURL to remote
            if (localFailedAgoMs != null && localFailedAgoMs < LOCAL_FAILED_HOLD_MS) return remoteURL to remote
            if (c.homeSSIDs.isNotEmpty()) {
                val name = ssid()
                if (name != null) return if (name in c.homeSSIDs) local to HARoute.local else remoteURL to remote
            }
            return if (looksLikeHA(local)) local to HARoute.local else remoteURL to remote
        }

        /**
         * The token only goes to a local address that answers `GET /auth/providers` with HA's provider list within 2.5 s
         * (a cold .local lookup can take ~1.6 s). Not `GET /api/` → 401: HA counts that as a failed login.
         */
        suspend fun looksLikeHA(base: HttpUrl, timeoutMs: Long = 2_500): Boolean = withContext(Dispatchers.IO) {
            withTimeoutOrNull(timeoutMs) {
                runCatching {
                    val client = Http.ha.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
                    client.newCall(Request.Builder().url(base.path("auth/providers")).build()).execute().use { r ->
                        if (r.code != 200) return@use false
                        parseJson(r.body.string())["providers"] is kotlinx.serialization.json.JsonArray
                    }
                }.getOrDefault(false)
            } ?: false
        }
    }
}
