package com.istvanmakary.homatic.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.istvanmakary.homatic.HomaticApp
import kotlinx.coroutines.launch

/** A notification button without a link: fires `mobile_app_notification_action` in HA, then the notification goes. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.getStringExtra(Notifier.EXTRA_ACTION) ?: return
        val content = Notifier.content(intent.extras) ?: return
        val reply = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Notifier.REPLY_KEY)?.toString()
        Notifier.cancel(context, intent.extras)
        val app = context.applicationContext as HomaticApp
        // The system keeps a receiver alive only briefly: finish the webhook call under goAsync.
        val pending = goAsync()
        app.scope.launch {
            try { PushManager.of(app).handleAction(action, reply, content) } finally { pending.finish() }
        }
    }
}
