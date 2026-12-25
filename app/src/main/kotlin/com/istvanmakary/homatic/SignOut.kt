package com.istvanmakary.homatic

import android.content.Context
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.plugins.host.PluginHost
import com.istvanmakary.homatic.ui.feedback.SharedScheduleStore
import com.istvanmakary.homatic.ui.images.ImageLoader
import com.istvanmakary.homatic.ui.plugins.PluginHosts
import com.istvanmakary.homatic.widgets.PhoneIntegrations
import kotlinx.coroutines.launch
import java.io.File

/**
 * Sign out: nothing of the account stays on the phone (iOS `RootView.signOut` + the app's `onSignOut`). One place, in
 * the iOS order:
 *  - the refresh token is revoked on the server in the background, with the client certificate, which goes after;
 *  - credentials, the entity catalog, widget / tile / control states, follow notifications, shortcuts, location and
 *    push registration ([PhoneIntegrations.signedOut]);
 *  - the avatar and other cached pictures;
 *  - community plugins: running contexts end, then every installed bundle, consent and plugin storage is wiped;
 *  - onboarding and the feedback schedule start over.
 * Kept, like iOS: the app's own settings (appearance, language, tab order, Siri / widget exposure, music sources).
 */
object SignOut {
    /** `saveCredentials`: false for debug launches with `HA_URL` / `HA_TOKEN` (nothing was saved). */
    fun run(context: Context, store: HAStore, settings: AppSettings, saveCredentials: Boolean) {
        // Offline catalog run (HA_FIXTURE): keep the real account (iOS returns early for a mock connection too).
        if (store.connection.mock != null) return
        val app = context.applicationContext as HomaticApp
        Telemetry.signal("Settings.signOut")
        com.istvanmakary.homatic.telemetry.TelemetryDeck.setServer(null)
        // Stops now, revokes in the background – with the client certificate (mTLS), removed after unless replaced meanwhile.
        val certificate = app.clientCertificates.info
        app.scope.launch {
            runCatching { store.connection.signOut() }
            if (certificate != null) app.clientCertificates.remove(unlessReplaced = certificate)
        }
        if (saveCredentials) app.credentials.clear()
        PhoneIntegrations.signedOut(app)
        ImageLoader.clear(app)
        PluginHosts.release(store)
        PluginHost.wipeAll(File(app.filesDir, "plugins"), File(app.cacheDir, "PluginTrees"))
        settings.onboardingDone = false
        SharedScheduleStore.reset(app)
    }
}
