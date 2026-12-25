package com.istvanmakary.homatic.platform

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.os.Build
import com.istvanmakary.homatic.core.NetworkPath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The default network as a [NetworkPath] (the iOS NWPathMonitor): Wi-Fi / Ethernet / cellular / VPN, and the Wi-Fi name
 * where it can be read (needs location permission; otherwise null and the route falls back to probing the server).
 */
class NetworkMonitor(context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val _path = MutableStateFlow(snapshot())
    val path: StateFlow<NetworkPath?> = _path.asStateFlow()
    @Volatile private var ssid: String? = null

    // The flags constructor (location info → Wi-Fi name in the callback) only exists from Android 12.
    private val callback: ConnectivityManager.NetworkCallback =
        if (Build.VERSION.SDK_INT >= 31) locationCallback() else Callback()

    private open inner class Callback : ConnectivityManager.NetworkCallback {
        constructor() : super()
        @androidx.annotation.RequiresApi(31) constructor(flags: Int) : super(flags)

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            ssid = ssidOf(caps)
            _path.value = pathOf(caps)
        }

        override fun onLost(network: Network) {
            ssid = null
            _path.value = NetworkPath(satisfied = false, wifi = false, ethernet = false, cellular = false)
        }
    }

    @androidx.annotation.RequiresApi(31)
    private fun locationCallback(): ConnectivityManager.NetworkCallback = Callback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO)

    fun start() = cm.registerDefaultNetworkCallback(callback)

    /** The current Wi-Fi name (null: not on Wi-Fi, or unreadable without location permission). */
    fun currentSSID(): String? = ssid ?: cm.getNetworkCapabilities(cm.activeNetwork)?.let(::ssidOf)

    /** One-off read for the headless clients (widgets, tiles). */
    fun snapshot(): NetworkPath? = cm.getNetworkCapabilities(cm.activeNetwork)?.let(::pathOf)

    private fun pathOf(caps: NetworkCapabilities) = NetworkPath(
        satisfied = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
        wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
        ethernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
        cellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
        vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
    )

    @Suppress("DEPRECATION")
    private fun ssidOf(caps: NetworkCapabilities): String? {
        val info = caps.transportInfo as? WifiInfo ?: return null
        val s = info.ssid ?: return null
        if (s == WifiManagerUnknown || s.isBlank()) return null
        return s.removeSurrounding("\"")
    }

    private companion object {
        const val WifiManagerUnknown = "<unknown ssid>"
    }
}
