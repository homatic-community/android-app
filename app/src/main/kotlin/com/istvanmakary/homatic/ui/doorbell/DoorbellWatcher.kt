package com.istvanmakary.homatic.ui.doorbell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.doorbell.DoorbellAutomation
import com.istvanmakary.homatic.doorbell.Doorbell
import com.istvanmakary.homatic.location.LocationTracker

/**
 * While the app is open (iOS `DoorbellWatcher`): every doorbell signal's changes become rings and ends, and the call
 * screen covers everything. The ring id is the signal's `last_changed` in whole seconds – what the automation sends
 * with the push – so a ring seen both ways is one call. Put over the whole app content.
 */
@Composable
fun DoorbellWatcher(store: HAStore) {
    val context = LocalContext.current
    val doorbell = remember { Doorbell.of(context) }
    val version by doorbell.version.collectAsState()
    val remoteVersion by doorbell.integration.version.collectAsState()
    // The Homatic integration's doorbells (several possible), else this device's own setup.
    val configs = remember(version, remoteVersion, store) { if (doorbell.enabled) doorbell.integration.configs(store.credentials.auth.id) else emptyList() }
    // Asked at every (re)connect: the integration may have been installed, changed or removed meanwhile.
    val epoch by store.epoch.collectAsState()
    LaunchedEffect(epoch, store) {
        if (epoch == 0) return@LaunchedEffect
        val webhookID = LocationTracker.of(context).registrations.load()?.webhookID
        doorbell.integration.refresh(store.credentials.auth.id, { store.connection.command(it) }, webhookID)
    }
    // The center polls the signal itself only while the app isn't watching it.
    val owner = LocalLifecycleOwner.current
    val watching = configs.isNotEmpty()
    DisposableEffect(owner, watching) {
        val obs = LifecycleEventObserver { _, _ -> doorbell.platform.watching = watching && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        owner.lifecycle.addObserver(obs)
        onDispose {
            owner.lifecycle.removeObserver(obs)
            doorbell.platform.watching = false
        }
    }
    for (config in configs.distinctBy { it.signal }) key(config.signal) {
        LaunchedEffect(config, store) {
            var previous: String? = null
            var first = true
            store.entity(config.signal).flow.collect { e ->
                val state = e.state
                if (!first && state != previous) {
                    if (config.isRing(state, previous)) doorbell.center.ring(config, DoorbellAutomation.ringID(e.lastChanged))
                    doorbell.center.signalChanged(state, config.signal)
                }
                first = false
                previous = state
            }
        }
    }
    val call by doorbell.center.call.collectAsState()
    AnimatedVisibility(call != null, enter = fadeIn(), exit = fadeOut()) {
        // Kept while fading out (the last call), so the screen doesn't go blank mid-animation.
        val shown = remember { arrayOfNulls<com.istvanmakary.homatic.core.doorbell.DoorbellCall>(1) }
        call?.let { shown[0] = it }
        shown[0]?.let { DoorbellCallHost(it, doorbell.center) }
    }
}
