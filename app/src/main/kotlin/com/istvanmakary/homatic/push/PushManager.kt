package com.istvanmakary.homatic.push

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.istvanmakary.homatic.BuildConfig
import com.istvanmakary.homatic.HomaticApp
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.HAQuickClient
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.location.MobileAppRegistration
import com.istvanmakary.homatic.core.push.PushContent
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.location.LocationTracker
import com.istvanmakary.homatic.ui.profile.NotificationsState
import com.istvanmakary.homatic.ui.profile.PermissionState
import com.istvanmakary.homatic.ui.profile.notificationsPermitted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Push notifications from Home Assistant (iOS `PushManager`): the FCM token and the app's `mobile_app` registration
 * (`notify.mobile_app_<device>`). HA posts to the relay (`PushContent.PUSH_URL`), which sends an FCM data message.
 * Turning it on is the user's choice (Profile → Notifications, onboarding) – it adds a device to Home Assistant. The
 * same registration carries location ([LocationTracker]), so either one alone keeps it.
 */
class PushManager private constructor(context: Context) {
    private val context = context.applicationContext
    private val registrations get() = LocationTracker.of(context).registrations
    private val scope get() = (context as HomaticApp).scope
    private val tokenLock = Mutex()

    private val _changes = MutableStateFlow(0)
    /** Bumped whenever [state] may have changed. */
    val changes: StateFlow<Int> = _changes.asStateFlow()
    private fun bump() = _changes.update { it + 1 }

    @Volatile private var busy = false
    @Volatile private var error: String? = null

    /** What the Notifications page shows; on = registered with a token *and* allowed by the system. */
    fun state(): NotificationsState {
        val r = registrations.load()
        return NotificationsState(
            registered = r?.pushToken != null,
            permission = if (notificationsPermitted(context)) PermissionState.Granted else PermissionState.NotGranted,
            service = r?.service, busy = busy, error = error,
        )
    }

    val isOn: Boolean get() = state().isOn

    /** The permission is asked by the UI first (Android 13+). A registration kept from location is reused (token only). */
    suspend fun enable(userName: String) {
        if (!available) {
            error = tr("Notifications don't work in Debug builds – install the release build."); bump()
            return
        }
        error = null; busy = true; bump()
        try {
            if (!notificationsPermitted(context)) {
                error = tr("Notifications are turned off for Homatic in the system settings.")
                Telemetry.signal("Push.enable", mapOf("result" to "denied"))
                return
            }
            val token = PushContent.token(fcmToken())
            registrations.load()?.let { r ->
                try {
                    registrations.updatePushToken(r, token)
                    Telemetry.signal("Push.enable", mapOf("result" to "updated"))
                    return
                } catch (e: HAQuickClient.Failure.Http) {
                    if (e.code != 410) throw e
                    registrations.clear() // deleted in HA meanwhile: register anew
                }
            }
            registrations.register(userName, token)
            AppLog.push.info("registered for push")
            Telemetry.signal("Push.enable", mapOf("result" to "registered"))
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            error = e.message ?: tr("Couldn't get a notification token. Please try again later.")
            Telemetry.signal("Push.enable", mapOf("result" to "failed", "kind" to Telemetry.kind(e)))
        } finally { busy = false; bump() }
    }

    /** Forgets the registration here (the device stays in HA until deleted there); with location on only the token goes. */
    fun disable() {
        if (!available) return
        Telemetry.signal("Push.disable")
        val r = registrations.load()
        error = null
        scope.launch { runCatching { FirebaseMessaging.getInstance().deleteToken().awaitResult() } }
        if (r == null || !LocationTracker.of(context).isEnabled) {
            registrations.clear(); bump()
            return
        }
        registrations.save(r.copy(pushToken = null)); bump()
        scope.launch {
            try { registrations.updatePushToken(r, null) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                AppLog.push.error("dropping the push token failed: ${Telemetry.describe(e)}")
            }
        }
    }

    /** Deleted in HA (the webhook answers 410): notifications and location both stop. */
    fun registrationGone() {
        LocationTracker.of(context).registrationGone()
        registrations.clear()
        if (available) scope.launch { runCatching { FirebaseMessaging.getInstance().deleteToken().awaitResult() } }
        bump()
    }

    /** Sign out: the next account gets no notifications meant for this one. */
    fun signedOut() {
        if (available) scope.launch { runCatching { FirebaseMessaging.getInstance().deleteToken().awaitResult() } }
        error = null; bump()
    }

    suspend fun sendTest() {
        val r = registrations.load() ?: return
        error = null; busy = true; bump()
        try {
            HAQuickClient.post("api/services/notify/${r.service}", json(mapOf("title" to "Homatic", "message" to tr("Test notification"))))
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            error = e.message
        } finally { busy = false; bump() }
    }

    /** Launch / foreground: FCM may have handed out a new token (reinstall, restore) – HA gets it if it differs. */
    fun syncToken() {
        if (!available || registrations.load()?.pushToken == null) return
        scope.launch { runCatching { tokenChanged(fcmToken()) } }
    }

    /** From [HomaticMessagingService.onNewToken] too. HA may not be reachable right after launch: a few retries. */
    suspend fun tokenChanged(fcmToken: String) {
        val token = PushContent.token(fcmToken)
        tokenLock.withLock {
            for (wait in listOf(0L, 5L, 15L, 45L)) {
                delay(wait * 1000)
                val r = registrations.load() ?: return
                if (r.pushToken == null || r.pushToken == token) return
                try {
                    registrations.updatePushToken(r, token); bump()
                    return
                } catch (e: CancellationException) { throw e } catch (e: HAQuickClient.Failure.Http) {
                    if (e.code == 410) { registrationGone(); return }
                    AppLog.push.error("push token update failed: HTTP ${e.code}")
                } catch (e: Exception) {
                    AppLog.push.error("push token update failed: ${e::class.simpleName}")
                }
            }
        }
    }

    /** A notification button: the same event the Companion app fires, so existing automations react to it. */
    suspend fun handleAction(action: String, reply: String?, content: PushContent) {
        val r: MobileAppRegistration = registrations.load() ?: return
        try {
            HAQuickClient.post("api/webhook/${r.webhookID}", content.actionEvent(action, reply))
        } catch (e: CancellationException) { throw e } catch (e: HAQuickClient.Failure.Http) {
            if (e.code == 410) registrationGone() else AppLog.push.error("notification action failed: HTTP ${e.code}")
        } catch (e: Exception) {
            AppLog.push.error("notification action failed: ${e::class.simpleName}")
        }
    }

    private suspend fun fcmToken(): String = withTimeout(15_000) { FirebaseMessaging.getInstance().token.awaitResult() }

    companion object {
        @Volatile private var instance: PushManager? = null
        fun of(context: Context): PushManager = instance ?: synchronized(this) { instance ?: PushManager(context).also { instance = it } }

        /** Release builds with the Firebase values (`app/google-services.json`); debug builds leave push alone, like iOS. */
        val available: Boolean get() = BuildConfig.PUSH && runCatching { FirebaseApp.getInstance() }.isSuccess
    }
}

/** A Play services task as a suspend call. */
internal suspend fun <T> com.google.android.gms.tasks.Task<T>.awaitResult(): T = suspendCancellableCoroutine { c ->
    addOnCompleteListener { t ->
        val e = t.exception
        if (e != null) c.resumeWithException(e)
        else if (t.isCanceled) c.cancel()
        else @Suppress("UNCHECKED_CAST") c.resume(t.result as T)
    }
}
