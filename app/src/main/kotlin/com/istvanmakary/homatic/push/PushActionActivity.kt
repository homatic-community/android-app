package com.istvanmakary.homatic.push

import android.app.Activity
import android.os.Bundle
import androidx.core.app.RemoteInput
import com.istvanmakary.homatic.HomaticApp
import kotlinx.coroutines.launch

/**
 * A notification button with a `uri`: fires `mobile_app_notification_action`, then opens the app at the link; a typed reply (text-input button) is kept. Not
 * exported – only this app's PendingIntents reach it, so no other app can make Homatic fire events.
 */
class PushActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = intent.getStringExtra(Notifier.EXTRA_ACTION)
        val content = Notifier.content(intent.extras)
        if (action != null && content != null) {
            val app = applicationContext as HomaticApp
            val reply = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Notifier.REPLY_KEY)?.toString()
            app.scope.launch { PushManager.of(app).handleAction(action, reply, content) }
            Notifier.cancel(this, intent.extras)
        }
        startActivity(Notifier.appIntent(this, intent.getStringExtra(Notifier.EXTRA_LINK)))
        finish()
    }
}
