package com.istvanmakary.homatic.doorbell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.istvanmakary.homatic.ui.doorbell.DoorbellCallHost
import com.istvanmakary.homatic.ui.theme.HomaticTheme

/**
 * The call screen as its own activity: the full-screen intent of the call notification (app closed, phone locked) and
 * its Answer button. Shows over the lock screen and turns the screen on; closes itself when the call is gone. Not
 * exported: only this app's PendingIntents start it.
 */
class DoorbellActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val t = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(t), navigationBarStyle = SystemBarStyle.dark(t))
        val center = Doorbell.of(this).center
        handle(intent)
        setContent {
            HomaticTheme(dark = true) {
                val call by center.call.collectAsState()
                val c = call
                if (c == null) LaunchedEffect(Unit) { finish() } else DoorbellCallHost(c, center)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        if (intent?.action != ACTION_ANSWER) return
        // Answered from the notification: the lock screen stays (only the call shows over it), the door opener still confirms.
        Doorbell.of(this).center.answer()
    }

    companion object {
        const val ACTION_ANSWER = "com.istvanmakary.homatic.doorbell.ANSWER"

        fun intent(context: Context, action: String?): Intent = Intent(context, DoorbellActivity::class.java)
            .setAction(action ?: "com.istvanmakary.homatic.doorbell.SHOW")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}

/** The call notification's Decline button: only stops it here – the other devices and the indoor station keep ringing. */
class DoorbellActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == DECLINE) Doorbell.of(context).center.decline()
    }

    companion object {
        const val DECLINE = "com.istvanmakary.homatic.doorbell.DECLINE"
    }
}
