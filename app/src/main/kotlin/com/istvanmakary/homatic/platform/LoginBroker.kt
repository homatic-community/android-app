package com.istvanmakary.homatic.platform

import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HAAuth
import kotlinx.coroutines.CompletableDeferred
import okhttp3.HttpUrl

/**
 * Browser login (iOS ASWebAuthenticationSession): opens HA's `/auth/authorize` in a Custom Tab and waits for the
 * `homatic://auth` redirect, which [com.istvanmakary.homatic.AuthRedirectActivity] hands over. One login at a time;
 * the state is checked once by [HAAuth.PendingLogin] (a replayed or foreign callback fails).
 */
object LoginBroker {
    private var waiting: CompletableDeferred<String>? = null

    suspend fun login(context: Context, base: HttpUrl): Credentials.Auth {
        val pending = HAAuth.beginLogin(base)
        val d = CompletableDeferred<String>()
        synchronized(this) { waiting?.cancel(); waiting = d }
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(pending.authorizeURL.toString()))
        val callback = d.await()
        return pending.complete(callback)
    }

    /** From the redirect activity; ignored when no login is waiting. */
    fun deliver(uri: Uri) {
        if (uri.scheme != "homatic" || uri.host != "auth") return
        synchronized(this) { waiting?.complete(uri.toString()); waiting = null }
    }

    /** The user came back without finishing (Custom Tab closed): the login fails as cancelled. */
    fun cancel() = synchronized(this) { waiting?.cancel(); waiting = null }
}
