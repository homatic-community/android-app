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
import com.istvanmakary.homatic.core.exposure.WidgetDomains
import com.istvanmakary.homatic.core.tr
import kotlinx.coroutines.launch

/**
 * Runs one entity action for widgets, Quick Settings tiles, Device Controls and App Shortcuts (iOS App Intents).
 * Not exported: only this app's own PendingIntents and shortcuts reach it. Every action on a lock or cover / garage door / gate
 * ([WidgetDomains.guarded]; locking and closing too, one policy per action type like iOS) needs a BiometricPrompt first (strong
 * biometric or the device credential), like iOS asking for Face ID. The call goes out once ([HAQuickClient]).
 */
class ActionTrampolineActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val entityID = intent.getStringExtra(EXTRA_ENTITY)?.takeIf { ENTITY.matches(it) } ?: return finish()
        val kind = intent.getStringExtra(EXTRA_KIND) ?: KIND_TOGGLE
        lifecycleScope.launch {
            // Only entities the user turned on for widgets / tiles / shortcuts (a stale widget can't act on one taken off).
            if (!com.istvanmakary.homatic.widgets.Phone.of(this@ActionTrampolineActivity).isExposed(entityID)) {
                fail(tr("%@ isn't turned on. You can turn it on in Homatic: Profile → Assistant, widgets & shortcuts.", entityID)); return@launch
            }
            val state = runCatching { HAQuickClient.state(entityID) }.getOrNull()
            if (state == null) { fail(tr("%@ isn't available in Home Assistant.", entityID)); return@launch }
            val call = when (kind) {
                KIND_ON -> EntityService.turnOn(state.domain)
                KIND_OFF -> EntityService.turnOff(state.domain)
                else -> EntityService.toggle(state.domain, state.state)
            } ?: run { fail(tr("%@ can't do that.", state.name)); return@launch }
            // One policy per action type (iOS ToggleGuardedWidgetEntityIntent): locking / closing asks as well as unlocking / opening.
            if (call.domain in WidgetDomains.guarded || EntityService.isSensitive(call, state.state)) authenticate(state.name) { run(call, entityID, state.name, state.state) }
            else run(call, entityID, state.name, state.state)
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

    private fun run(call: EntityService.Call, entityID: String, name: String, current: String) {
        lifecycleScope.launch {
            try {
                HAQuickClient.callService(call, entityID)
                // Widgets show the expected state at once instead of waiting for their next refresh.
                val on = when (call.service) {
                    "turn_on", "open_cover", "unlock", "open" -> true
                    "turn_off", "close_cover", "lock" -> false
                    else -> current !in setOf("on", "open", "opening", "unlocked")
                }
                com.istvanmakary.homatic.widgets.PhoneIntegrations.afterAction(this@ActionTrampolineActivity, entityID,
                    com.istvanmakary.homatic.core.exposure.WidgetStateCache.optimisticState(call.domain, on))
                finish()
            } catch (e: Exception) {
                AppLog.actions.error("${call.domain}.${call.service} from ${intent.getStringExtra(EXTRA_SOURCE)} failed: ${com.istvanmakary.homatic.core.Telemetry.describe(e)}")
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
