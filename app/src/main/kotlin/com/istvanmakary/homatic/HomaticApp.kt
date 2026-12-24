package com.istvanmakary.homatic

import android.app.Application
import android.util.Log
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.HAQuickClient
import com.istvanmakary.homatic.core.L10n
import com.istvanmakary.homatic.platform.AndroidLocalizer
import com.istvanmakary.homatic.platform.ClientCertificates
import com.istvanmakary.homatic.platform.NetworkMonitor
import com.istvanmakary.homatic.platform.SecureCredentialStore

class HomaticApp : Application() {
    lateinit var credentials: SecureCredentialStore; private set
    lateinit var network: NetworkMonitor; private set
    lateinit var clientCertificates: ClientCertificates; private set

    override fun onCreate() {
        super.onCreate()
        // Release builds never pin the clock (HA_NOW is a debug intent extra only).
        if (!BuildConfig.DEBUG_TOOLS) Clock.pinned = null
        L10n.localizer = AndroidLocalizer(this)
        AppLog.sink = { line ->
            val p = when (line.level) { "error" -> Log.ERROR; "debug" -> Log.DEBUG; else -> Log.INFO }
            if (BuildConfig.DEBUG_TOOLS || p >= Log.INFO) Log.println(p, "Homatic/${line.category}", line.text)
        }
        credentials = SecureCredentialStore(this)
        network = NetworkMonitor(this).also { it.start() }
        clientCertificates = ClientCertificates(this).also { it.apply() }
        HAQuickClient.credentialStore = credentials
        HAQuickClient.currentPath = { network.snapshot() }
        HAQuickClient.currentSSID = { network.currentSSID() }
    }
}
