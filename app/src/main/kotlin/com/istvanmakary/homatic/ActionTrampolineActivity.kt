package com.istvanmakary.homatic

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.EntityService
import com.istvanmakary.homatic.core.HAQuickClient
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.core.tr
import kotlinx.coroutines.launch

/**
 * Runs one entity action for widgets, Quick Settings tiles, Device Controls and App Shortcuts (iOS App Intents).
 * Not exported: only this app's own PendingIntents and shortcuts reach it. Unlocking, or opening a cover / garage door /
 * gate ([EntityService.isSensitive], judged on the entity's *current* state) needs a BiometricPrompt first (strong
 * biometric or the device credential), like iOS asking for Face ID. The call goes out once ([HAQuickClient]).
 */
class ActionTrampolineActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val entityID = intent.getStringExtra(EXTRA_ENTITY)?.takeIf { ENTITY.matches(it) } ?: return finish()
        val kind = intent.getStringExtra(EXTRA_KIND) ?: KIND_TOGGLE
        lifecycleScope.launch {
            val state = runCatching { HAQuickClient.state(entityID) }.getOrNull()
            if (state == null) { fail(tr("%@ isn't available in Home Assistant.", entityID)); return@launch }
            val call = when (kind) {
                KIND_ON -> EntityService.turnOn(state.domain)
                KIND_OFF -> EntityService.turnOff(state.domain)
                else -> EntityService.toggle(state.domain, state.state)
            } ?: run { fail(tr("%@ can't do that.", state.name)); return@launch }
            if (EntityService.isSensitive(call, state.state)) authenticate(state.name) { run(call, entityID, state.name) }
            else run(call, entityID, state.name)
        }
    }

    private fun authenticate(name: String, then: () -> Unit) {
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = then()
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = finish()
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(name)
                .setSubtitle(tr("Confirm it's you"))
                .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
                .setConfirmationRequired(true)
                .build(),
        )
    }

    private fun run(call: EntityService.Call, entityID: String, name: String) {
        lifecycleScope.launch {
            try {
                HAQuickClient.callService(call, entityID)
                Telemetry.signal("Shortcut.ran", mapOf("domain" to call.domain, "source" to (intent.getStringExtra(EXTRA_SOURCE) ?: "-")))
                finish()
            } catch (e: Exception) {
                AppLog.actions.error("${call.domain}.${call.service} from ${intent.getStringExtra(EXTRA_SOURCE)} failed: ${e.message}")
                fail(e.message ?: name)
            }
        }
    }

    private fun fail(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }

    companion object {
        const val EXTRA_ENTITY = "entity_id"
        const val EXTRA_KIND = "kind"
        const val EXTRA_SOURCE = "source"
        const val KIND_TOGGLE = "toggle"
        const val KIND_ON = "on"
        const val KIND_OFF = "off"
        private val ENTITY = Regex("[a-z_]+\\.[a-z0-9_]+")

        /** The intent widgets / tiles / shortcuts wrap (explicit, this app only). `source`: telemetry tag ("widget", "tile"…). */
        fun intent(context: Context, entityID: String, kind: String = KIND_TOGGLE, source: String): Intent =
            Intent(context, ActionTrampolineActivity::class.java)
                .setAction("com.istvanmakary.homatic.ACTION.$kind")
                .putExtra(EXTRA_ENTITY, entityID).putExtra(EXTRA_KIND, kind).putExtra(EXTRA_SOURCE, source)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
    }
}
