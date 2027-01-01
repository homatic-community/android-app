package com.istvanmakary.homatic.ui.doorbell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.doorbell.DoorbellAutomation
import com.istvanmakary.homatic.doorbell.Doorbell

/**
 * While the app is open (iOS `DoorbellWatcher`): the doorbell signal's changes become rings and ends, and the call
 * screen covers everything. The ring id is the signal's `last_changed` in whole seconds – what the automation sends
 * with the push – so a ring seen both ways is one call. Put over the whole app content.
 */
@Composable
fun DoorbellWatcher(store: HAStore) {
    val context = LocalContext.current
    val doorbell = remember { Doorbell.of(context) }
    val version by doorbell.version.collectAsState()
    val config = remember(version, store) { if (doorbell.enabled) doorbell.load(store.credentials.auth.id) else null }
    // The center polls the signal itself only while the app isn't watching it.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, config) {
        val obs = LifecycleEventObserver { _, _ -> doorbell.platform.watching = config != null && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        owner.lifecycle.addObserver(obs)
        onDispose {
            owner.lifecycle.removeObserver(obs)
            doorbell.platform.watching = false
        }
    }
    if (config != null) LaunchedEffect(config, store) {
        var previous: String? = null
        var first = true
        store.entity(config.signal).flow.collect { e ->
            val state = e.state
            if (!first && state != previous) {
                if (config.isRing(state, previous)) doorbell.center.ring(config, DoorbellAutomation.ringID(e.lastChanged))
                doorbell.center.signalChanged(state)
            }
            first = false
            previous = state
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
