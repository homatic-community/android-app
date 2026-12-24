package com.istvanmakary.homatic

import android.app.Activity
import android.os.Bundle

/** Receives `homatic://auth?code=…&state=…` from the Custom Tab and hands it to the pending login (phase 1/3). */
class AuthRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }
}
