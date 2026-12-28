package com.istvanmakary.homatic.core.onboarding

import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.DashboardInfo
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.lovelace.DashboardCompatibility
import com.istvanmakary.homatic.core.tr
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** The numbered onboarding steps (the welcome page comes before them, unnumbered). */
enum class OnboardingStep {
    Server, Wifi, Push, Music, Dashboards;

    val title: String
        get() = when (this) {
            Server -> tr("Server")
            Wifi -> tr("Wi-Fi")
            Push -> tr("Notifications")
            Music -> tr("Music")
            Dashboards -> tr("Dashboards")
        }
}

/** Where "Continue" leads from a step. */
sealed interface OnboardingMove {
    /** Nowhere (the current step isn't in the list). */
    data object Stay : OnboardingMove
    data class To(val step: OnboardingStep) : OnboardingMove
    /** Past the last step: hand the store to the app. */
    data object Finish : OnboardingMove
}

/** Pure flow logic of the first-launch onboarding: which steps apply, how they follow each other, the order list. */
object Onboarding {
    /**
     * Once, on the first launch of a build with onboarding: someone already signed in has nothing to set up again.
     * `stored`: the saved "done" flag (null: never written). Returns the value to store, or null to leave it as it is.
     */
    fun migrate(stored: Boolean?, signedIn: Boolean): Boolean? = if (stored == null) signedIn else null

    /** Music only with Music Assistant (same condition as the Music tab). No home Wi-Fi over a VPN (always local). */
    fun steps(hasMusic: Boolean, viaVPN: Boolean = false): List<OnboardingStep> =
        listOf(OnboardingStep.Server) + (if (viaVPN) emptyList() else listOf(OnboardingStep.Wifi)) +
            listOf(OnboardingStep.Push) + (if (hasMusic) listOf(OnboardingStep.Music) else emptyList()) +
            listOf(OnboardingStep.Dashboards)

    /**
     * The step list as the flow shows it: while the store loads, the music step stays in the list when it is the
     * current one (it is where the user waits).
     */
    fun visibleSteps(loaded: Boolean, hasMusic: Boolean, current: OnboardingStep, viaVPN: Boolean): List<OnboardingStep> =
        steps(hasMusic = if (loaded) hasMusic else current == OnboardingStep.Music, viaVPN = viaVPN)

    /** `ssid` trimmed and appended unless empty or already listed. */
    fun adding(ssid: String, list: List<String>): List<String> {
        val s = ssid.trim()
        return if (s.isEmpty() || s in list) list else list + s
    }

    /**
     * "Continue" from `step`. Music isn't known before the store loads: the push step moves on to the music step and
     * waits there (it moves on by itself without MA, see [afterLoad]).
     */
    fun next(steps: List<OnboardingStep>, step: OnboardingStep, loaded: Boolean): OnboardingMove {
        val i = steps.indexOf(step)
        if (i < 0) return OnboardingMove.Stay
        if (step == OnboardingStep.Push && !loaded) return OnboardingMove.To(OnboardingStep.Music)
        return steps.getOrNull(i + 1)?.let { OnboardingMove.To(it) } ?: OnboardingMove.Finish
    }

    /** "Back": not back into the signed-in server step (index 0). */
    fun back(steps: List<OnboardingStep>, step: OnboardingStep): OnboardingStep? {
        val i = steps.indexOf(step)
        return if (i > 1) steps[i - 1] else null
    }

    /** The store just loaded while waiting on the music step and there is no MA: straight on. */
    fun afterLoad(step: OnboardingStep, hasMusic: Boolean): OnboardingStep? =
        if (step == OnboardingStep.Music && !hasMusic) OnboardingStep.Dashboards else null

    /** The saved order after moving the dashboard at `from` to position `to` of `ordered` (stored form: one id per line). */
    fun moved(ordered: List<DashboardInfo>, from: Int, to: Int): String {
        val ids = ordered.map { it.id }.toMutableList()
        if (from !in ids.indices || to !in ids.indices) return ids.joinToString("\n")
        ids.add(to, ids.removeAt(from))
        return ids.joinToString("\n")
    }

    /**
     * Every Lovelace dashboard's report, keyed by `DashboardInfo.id`; configs load in parallel. Failed loads are left
     * out. `nativeTypes`: the app's `CardSupport.nativeTypes`; `plugins`: the community plugin status of a card type
     * (installed / installable count as supported), after `beforeScan` (the registry refresh: onboarding runs before
     * the launch refresh may have finished, and without the index plugin cards would count as unsupported).
     */
    suspend fun loadReports(
        store: HAStore,
        nativeTypes: Set<String>,
        plugins: ((String) -> DashboardCompatibility.CardStatus)? = null,
        beforeScan: suspend () -> Unit = {},
    ): Map<String, DashboardCompatibility.Report> = coroutineScope {
        runCatching { beforeScan() }.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
        store.dashboards.value.filter { it.kind == DashboardInfo.Kind.lovelace }.map { d ->
            // Strategy dashboards count as generated (the default one too); an unsupported strategy has no report.
            async {
                runCatching {
                    com.istvanmakary.homatic.core.lovelace.DashboardStrategy.resolve(store.dashboardConfig(d.urlPath), store.entityIDs.value,
                        { store.entity(it).value }, store::isSecondary, store::defaultDashboardInput, store::areaStrategyInput)
                }.getOrNull()?.let { d.id to DashboardCompatibility.report(it, nativeTypes, plugins) }
            }
        }.awaitAll().filterNotNull().toMap()
    }
}

/** Address validation of the server step (iOS `ServerAddress`). */
object ServerAddress {
    class Invalid(message: String) : Exception(message)

    /** Over a VPN only the local address counts (required); the remote address and home Wi-Fi are dropped. */
    fun validate(local: String, remote: String, auth: Credentials.Auth, ssids: List<String> = emptyList(), vpn: Boolean = false): Credentials {
        val l = local.trim()
        val r = remote.trim()
        val lu = Credentials.normalize(l, "http")
        if (vpn) {
            if (lu == null) throw Invalid(tr("Over VPN the local address is required"))
            return Credentials(localURL = lu, viaVPN = true, auth = auth)
        }
        val ru = Credentials.normalize(r, "https")
        if (l.isNotEmpty() && lu == null) throw Invalid(tr("Invalid local address"))
        if (r.isNotEmpty() && ru == null) throw Invalid(tr("Invalid remote address"))
        if (ru != null && !ru.isHttps) throw Invalid(tr("The remote address must use https"))
        if (lu == null && ru == null) throw Invalid(tr("At least one address is required"))
        return Credentials(localURL = lu, remoteURL = ru, homeSSIDs = ssids, auth = auth)
    }

    /** `.local` names are resolved by multicast DNS, which doesn't cross a VPN: the IP address is needed there. */
    fun vpnWarning(local: String): String? {
        val host = Credentials.normalize(local, "http")?.host?.lowercase() ?: return null
        if (!host.endsWith(".local")) return null
        return tr("Over VPN, .local names usually don't resolve – use the server's IP address (e.g. http://192.168.1.10:8123).")
    }
}
