package com.istvanmakary.homatic.platform

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import com.istvanmakary.homatic.HomaticApp
import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HAAuth
import com.istvanmakary.homatic.core.onboarding.ServerAddress
import com.istvanmakary.homatic.core.HARoute
import com.istvanmakary.homatic.core.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import okhttp3.HttpUrl

/**
 * Browser login (iOS ASWebAuthenticationSession): opens HA's `/auth/authorize` in a Custom Tab and waits for the
 * `homatic://auth` redirect, which [com.istvanmakary.homatic.AuthRedirectActivity] hands over. One login at a time;
 * the state is checked once by [HAAuth.PendingLogin] (a replayed or foreign callback fails).
 */
object LoginBroker {
    private var waiting: CompletableDeferred<String>? = null

    /**
     * Sign in on the server of `c` (iOS `LoginFlow.run`): the remote address, else the local one if it answers like HA.
     * The credentials with the new token; null if the user closed the login page. Used by onboarding and re-login.
     */
    suspend fun signIn(context: Context, c: Credentials): Credentials? {
        val base: HttpUrl = c.remoteURL
            ?: c.localURL?.takeIf { HARoute.looksLikeHA(it, 5_000) }
            ?: throw ServerAddress.Invalid(tr("The local address doesn't answer as Home Assistant"))
        return try { c.copy(auth = login(context, base)) } catch (e: CancellationException) { null }
    }

    suspend fun login(context: Context, base: HttpUrl): Credentials.Auth {
        val pending = HAAuth.beginLogin(base)
        val d = CompletableDeferred<String>()
        synchronized(this) { waiting?.cancel(); waiting = d }
        val url = Uri.parse(pending.authorizeURL.toString())
        // mTLS: a Custom Tab can't present the app's client certificate (iOS opens InAppLogin then too).
        if ((context.applicationContext as HomaticApp).clientCertificates.info != null) {
            val i = Intent(context, InAppLoginActivity::class.java).putExtra(InAppLoginActivity.EXTRA_URL, url.toString())
            if (context !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
        } else {
            // Ephemeral (iOS prefersEphemeralWebBrowserSession): no cookies or history kept, where the browser supports it.
            CustomTabsIntent.Builder().setShowTitle(true).setEphemeralBrowsingEnabled(true).build().launchUrl(context, url)
        }
        val callback = d.await()
        return pending.complete(callback)
    }

    /** From the redirect activity; ignored when no login is waiting. */
    fun deliver(uri: Uri) {
        if (uri.scheme != "homatic" || uri.host != "auth") return
        synchronized(this) { waiting?.complete(uri.toString()); waiting = null }
    }

    /** The login page failed to load (in-app login): the waiting login ends with this error, shown on the sign-in screen. */
    fun fail(error: Throwable) = synchronized(this) { waiting?.completeExceptionally(error); waiting = null }

    /** The user came back without finishing (Custom Tab closed): the login fails as cancelled. */
    fun cancel() = synchronized(this) { waiting?.cancel(); waiting = null }
}
