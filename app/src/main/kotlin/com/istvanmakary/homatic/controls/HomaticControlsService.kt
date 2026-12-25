package com.istvanmakary.homatic.controls

import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.service.controls.Control
import android.service.controls.ControlsProviderService
import android.service.controls.DeviceTypes
import android.service.controls.actions.BooleanAction
import android.service.controls.actions.ControlAction
import android.service.controls.templates.ControlButton
import android.service.controls.templates.StatelessTemplate
import android.service.controls.templates.ToggleTemplate
import androidx.annotation.RequiresApi
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.EntityService
import com.istvanmakary.homatic.core.HAQuickClient
import com.istvanmakary.homatic.core.exposure.EntityCatalog
import com.istvanmakary.homatic.core.exposure.WidgetDomains
import com.istvanmakary.homatic.core.exposure.WidgetItem
import com.istvanmakary.homatic.core.exposure.WidgetStateCache
import com.istvanmakary.homatic.core.exposure.WidgetStatus
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.widgets.Phone
import com.istvanmakary.homatic.widgets.PhoneIntents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.Flow
import java.util.function.Consumer

/**
 * Device Controls (the quick-access panel, power menu on newer versions): exposed lights, switches, fans, locks, covers,
 * climate, media players, sirens, humidifiers and automations (on / off) and scenes / scripts / buttons (a tap runs them).
 *
 * Bound only by the system (`android.permission.BIND_CONTROLS`), never by other apps. Locks and covers are
 * `authRequired` – the system asks to unlock / authenticate before it delivers their action – and aren't offered below
 * Android 12 where that flag doesn't exist. An entity taken out of the exposure list shows disabled and does nothing.
 * (Widgets, tiles and shortcuts run their actions through the trampoline activity; here the platform's own
 * authentication gate takes its place, since a control can't start an activity for a tap.)
 */
@RequiresApi(30)
class HomaticControlsService : ControlsProviderService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val subscribed = HashSet<String>()
    private var publisher: ControlPublisher<Control>? = null

    override fun onCreate() {
        super.onCreate()
        live = this
    }

    override fun onDestroy() {
        if (live === this) live = null
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        super.onDestroy()
    }

    /** The "add controls" list: every exposed device of a supported kind. */
    override fun createPublisherForAllAvailable(): Flow.Publisher<Control> {
        val pub = ControlPublisher<Control>()
        scope.launch {
            val items = Phone.of(this@HomaticControlsService).exposedItems(supportedDomains())
            items.forEach { pub.submit(stateless(this@HomaticControlsService, it)) }
            pub.close()
        }
        return pub
    }

    /** The chosen controls with their states; stays open, so later changes are pushed ([refresh]). */
    override fun createPublisherFor(controlIds: List<String>): Flow.Publisher<Control> {
        val pub = ControlPublisher<Control>()
        publisher?.close()
        publisher = pub
        subscribed.clear(); subscribed.addAll(controlIds)
        scope.launch { push(pub, controlIds) }
        return pub
    }

    private suspend fun push(pub: ControlPublisher<Control>, ids: List<String>) {
        val phone = Phone.of(this)
        val loaded = phone.load(ids)
        val items = phone.items(phone.resolve(ids), loaded)
        items.forEach { runCatching { pub.submit(stateful(this, it, loaded.status)) } }
    }

    override fun performControlAction(controlId: String, action: ControlAction, consumer: Consumer<Int>) {
        val phone = Phone.of(this)
        // Only for what the user turned on; a stale control does nothing.
        if (!phone.isExposed(controlId) || !phone.signedIn) { consumer.accept(ControlAction.RESPONSE_FAIL); return }
        val domain = controlId.substringBefore('.')
        val call = when {
            domain in WidgetDomains.actions -> EntityService.turnOn(domain)
            action is BooleanAction -> if (action.newState) EntityService.turnOn(domain) else EntityService.turnOff(domain)
            else -> null
        }
        if (call == null || (domain in WidgetDomains.guarded && Build.VERSION.SDK_INT < GUARDED_MIN_SDK)) { consumer.accept(ControlAction.RESPONSE_FAIL); return }
        scope.launch {
            try {
                HAQuickClient.callService(call, controlId)
                if (action is BooleanAction) WidgetStateCache.optimisticState(domain, action.newState)?.let { phone.cache.optimistic(controlId, it) }
                consumer.accept(ControlAction.RESPONSE_OK)
                push(publisher ?: return@launch, listOf(controlId))
            } catch (e: Exception) {
                AppLog.actions.error("control ${call.domain}.${call.service} failed: ${com.istvanmakary.homatic.core.Telemetry.describe(e)}")
                consumer.accept(ControlAction.RESPONSE_FAIL)
            }
        }
    }

    /** New states for the subscribed controls (widget sync, exposure change). */
    private fun refreshSubscribed() {
        val pub = publisher ?: return
        val ids = subscribed.toList().ifEmpty { return }
        scope.launch { push(pub, ids) }
    }

    companion object {
        @Volatile private var live: HomaticControlsService? = null

        /** Asks the open controls panel for fresh states (no-op when it isn't open). */
        fun refresh() { if (Build.VERSION.SDK_INT >= 30) live?.refreshSubscribed() }

        private const val GUARDED_MIN_SDK = 33

        private fun supportedDomains(): Set<String> {
            val d = setOf("light", "switch", "input_boolean", "fan", "climate", "scene", "script", "button", "input_button")
            // Locks / covers / gates only where the panel can demand device auth (setAuthRequired, API 33): never openable unauthenticated.
            return if (Build.VERSION.SDK_INT >= GUARDED_MIN_SDK) d + WidgetDomains.guarded else d
        }

        private fun deviceType(item: WidgetItem): Int = when (item.domain) {
            "light" -> DeviceTypes.TYPE_LIGHT
            "switch", "input_boolean" -> DeviceTypes.TYPE_SWITCH
            "fan" -> DeviceTypes.TYPE_FAN
            "lock" -> DeviceTypes.TYPE_LOCK
            "climate" -> DeviceTypes.TYPE_THERMOSTAT
            "humidifier" -> if (item.state?.entity?.deviceClass == "dehumidifier") DeviceTypes.TYPE_DEHUMIDIFIER else DeviceTypes.TYPE_HUMIDIFIER
            "media_player" -> when (item.state?.entity?.deviceClass) {
                "tv" -> DeviceTypes.TYPE_TV
                "receiver" -> DeviceTypes.TYPE_SET_TOP
                else -> DeviceTypes.TYPE_GENERIC_ON_OFF
            }
            // A siren and an automation's enabled switch: plain on / off.
            "siren", "automation" -> DeviceTypes.TYPE_GENERIC_ON_OFF
            "cover" -> {
                val e = item.state?.entity
                when (e?.deviceClass) {
                    "garage" -> DeviceTypes.TYPE_GARAGE
                    "gate" -> DeviceTypes.TYPE_GATE
                    "door" -> DeviceTypes.TYPE_DOOR
                    else -> DeviceTypes.TYPE_BLINDS
                }
            }
            "scene", "script", "button", "input_button" -> DeviceTypes.TYPE_ROUTINE
            else -> DeviceTypes.TYPE_GENERIC_ON_OFF
        }

        /** The tap on the control's body (not the toggle) opens the entity in the app. */
        private fun open(context: Context, id: String) =
            PendingIntent.getActivity(context, id.hashCode(), PhoneIntents.open(context, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun stateless(context: Context, item: EntityCatalog.Item): Control {
            val type = deviceType(WidgetItem(item.id, item.name, item.icon, null))
            val b = Control.StatelessBuilder(item.id, open(context, item.id)).setTitle(item.name).setSubtitle(item.id)
                .setStructure(tr("Home Assistant")).setDeviceType(type)
            return b.build()
        }

        private fun stateful(context: Context, item: WidgetItem, status: WidgetStatus): Control {
            val b = Control.StatefulBuilder(item.id, open(context, item.id)).setTitle(item.name)
                .setStructure(tr("Home Assistant")).setDeviceType(deviceType(item)).setSubtitle(item.id)
            val usable = item.enabled && item.state != null && status != WidgetStatus.SignedOut
            b.setStatus(
                when {
                    !item.enabled -> Control.STATUS_DISABLED
                    item.state == null || status == WidgetStatus.SignedOut -> Control.STATUS_NOT_FOUND
                    item.isUnavailable -> Control.STATUS_DISABLED
                    else -> Control.STATUS_OK
                },
            )
            b.setStatusText(item.valueText)
            if (Build.VERSION.SDK_INT >= GUARDED_MIN_SDK && item.isGuarded) b.setAuthRequired(true)
            if (usable) {
                b.setControlTemplate(
                    if (item.isAction) StatelessTemplate(item.id)
                    else ToggleTemplate(item.id, ControlButton(item.isOn, item.valueText)),
                )
            }
            return b.build()
        }
    }
}
