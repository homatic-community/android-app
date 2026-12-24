package com.istvanmakary.homatic

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.istvanmakary.homatic.platform.LoginBroker

/** Receives `homatic://auth?code=…&state=…` from the Custom Tab, hands it to the waiting login, returns to the app. */
class AuthRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.data?.let(LoginBroker::deliver)
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
