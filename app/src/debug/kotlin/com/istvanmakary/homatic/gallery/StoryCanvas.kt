package com.istvanmakary.homatic.gallery

import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.DashboardInfo
import com.istvanmakary.homatic.core.lovelace.DashboardCompatibility
import com.istvanmakary.homatic.core.onboarding.Onboarding
import com.istvanmakary.homatic.core.onboarding.OnboardingStep
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.onboarding.OnboardingDashboardsStep
import com.istvanmakary.homatic.ui.onboarding.OnboardingMusicStep
import com.istvanmakary.homatic.ui.onboarding.OnboardingNav
import com.istvanmakary.homatic.ui.onboarding.OnboardingPushStep
import com.istvanmakary.homatic.ui.onboarding.OnboardingServerStep
import com.istvanmakary.homatic.ui.onboarding.OnboardingWelcome
import com.istvanmakary.homatic.ui.onboarding.OnboardingWifiStep
import com.istvanmakary.homatic.ui.onboarding.PushPermission
import com.istvanmakary.homatic.ui.onboarding.ServerStatus
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.ui.moreinfo.MoreInfoContent
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.lovelace.DashboardStrategy
import com.istvanmakary.homatic.ui.common.ConnectionPill
import com.istvanmakary.homatic.ui.common.LoadError
import com.istvanmakary.homatic.ui.common.LoadingView
import com.istvanmakary.homatic.ui.common.PillKind
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.ui.LocalScreenWidth
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.dashboard.SectionView
import com.istvanmakary.homatic.ui.dashboard.ViewRenderer
import com.istvanmakary.homatic.ui.theme.AppBackground
import com.istvanmakary.homatic.ui.theme.HomaticTheme

/** Kinds the Android gallery renders so far (the rest are skipped until their phase lands). */
val renderableKinds = setOf("card", "view", "connection", "loading", "strategy", "onboarding", "moreInfo")

/** One story variant on the app background, `width` dp wide (iOS `StoryCanvas`). */
@Composable
fun StoryCanvas(story: Story, store: HAStore, width: Double, dark: Boolean) {
    HomaticTheme(dark = dark) {
        CompositionLocalProvider(LocalStore provides store, LocalScreenWidth provides width) {
            // A sideways more-info sheet is `height` wide and `width` tall (iOS StoryCanvas swaps them).
            val landscape = story.kindType == "moreInfo" && story.kind["landscape"].bool == true
            val canvasWidth = if (landscape) story.kind["height"].double ?: 760.0 else width
            CompositionLocalProvider(com.istvanmakary.homatic.ui.LocalStillFrames provides true) { AppBackground(Modifier.width(canvasWidth.dp)) {
                when (story.kindType) {
                    // The sheet's content at its detent size, not the modal.
                    "moreInfo" -> {
                        val h = story.kind["height"].double ?: 760.0
                        Box(Modifier.width(canvasWidth.dp).height((if (landscape) width else h).dp)) {
                            MoreInfoContent(story.config["entity"].string ?: "", story.config["icon"].string)
                        }
                    }
                    // Whole screens / strips: their own height, no section padding (iOS StoryCanvas).
                    "connection" -> Box(Modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.Center) {
                        ConnectionPill(if (story.kind["pill"].string == "connecting") PillKind.connecting else PillKind.offline)
                    }
                    "loading" -> Box(Modifier.fillMaxWidth().height((story.kind["height"].double ?: 400.0).dp), contentAlignment = Alignment.Center) {
                        LoadingView()
                    }
                    "onboarding" -> OnboardingStoryScreen(story.id, width)
                    "strategy" -> Box(Modifier.fillMaxWidth().height((story.kind["height"].double ?: 800.0).dp).padding(12.dp)) {
                        val view = remember(store) {
                            runCatching { DashboardStrategy.resolve(story.config, store.entityIDs.value, { store.entity(it).value }, store::isSecondary)["views"][0] }
                        }
                        view.getOrNull()?.let { ViewRenderer(it) } ?: LoadError(view.exceptionOrNull()?.message ?: "")
                    }
                    else -> Box(Modifier.padding(12.dp)) {
                        when (story.kindType) {
                            "view" -> ViewRenderer(story.config)
                            else -> SectionView(jsonOf("cards" to listOf(story.config)))
                        }
                    }
                }
            } }
        }
    }
}

/** The iOS `OnboardingStory` catalog: one onboarding page per story id, with the preset permission / loading state. */
@Composable
fun OnboardingStoryScreen(id: String, width: Double) {
    // Same heights as iOS (`OnboardingStory.height`): 760, the certificate part 1200.
    val height = if (id == "onboarding-szerver-kliens-tanusitvany") 1200 else 760
    Box(Modifier.width(width.dp).height(height.dp)) { Page(id) }
}

private fun nav(step: OnboardingStep) =
    OnboardingNav(Onboarding.steps(hasMusic = true), step, back = if (step == OnboardingStep.Server || step == OnboardingStep.Wifi) null else ({}))

@Composable
private fun Page(id: String) {
    val none: (Credentials) -> Unit = {}
    val server = nav(OnboardingStep.Server)
    when (id) {
        "onboarding-udvozles" -> OnboardingWelcome(pages = 6) {}
        "onboarding-szerver-ures", "onboarding-szerver-kliens-tanusitvany" -> OnboardingServerStep(server, null, none)
        "onboarding-szerver-hibaval" -> OnboardingServerStep(server, null, none, error = tr("The local address doesn't answer as Home Assistant"))
        "onboarding-szerver-vpn" -> OnboardingServerStep(server, null, none, vpn = true, local = "http://192.168.1.10:8123")
        "onboarding-szerver-vpn-local-cimmel" -> OnboardingServerStep(server, null, none, vpn = true, local = "http://homeassistant.local:8123")
        "onboarding-szerver-tanusitvanyt-ker" -> OnboardingServerStep(server, null, none,
            error = tr("The server asks for a client certificate (mTLS) – import it under Client certificate."))
        "onboarding-szerver-betoltes" -> OnboardingServerStep(server, ServerStatus.Loading, none)
        "onboarding-szerver-kesz" -> OnboardingServerStep(server, ServerStatus.Ready(412, 6), none)
        "onboarding-wi-fi-keres-elott" -> Wifi(granted = false, current = null)
        "onboarding-wi-fi-ssid-vel" -> Wifi(granted = true, current = "Otthon-WiFi")
        "onboarding-wi-fi-nincs-wi-fi" -> Wifi(granted = true, current = null)
        "onboarding-wi-fi-elutasitva" -> Wifi(granted = false, current = null, denied = true)
        "onboarding-ertesitesek-elotte" -> OnboardingPushStep(nav(OnboardingStep.Push), PushPermission.NotAsked)
        "onboarding-ertesitesek-bekapcsolva" -> OnboardingPushStep(nav(OnboardingStep.Push), PushPermission.On)
        "onboarding-ertesitesek-elutasitva" -> OnboardingPushStep(nav(OnboardingStep.Push), PushPermission.Denied)
        "onboarding-zene" -> OnboardingMusicStep(nav(OnboardingStep.Music), listOf("Nappali", "Konyha", "Terasz", "Szauna", "Fürdő", "Hifi"))
        "onboarding-dashboardok" -> OnboardingDashboardsStep(nav(OnboardingStep.Dashboards), dashboards, reports, order = "", onOrder = {})
    }
}

@Composable
private fun Wifi(granted: Boolean, current: String?, denied: Boolean = false) =
    OnboardingWifiStep(nav(OnboardingStep.Wifi), saved = listOfNotNull(current), granted = granted, denied = denied, current = current, onSave = {})

private val dashboards = listOf(
    DashboardInfo(null, "Áttekintés", "mdi:home"),
    DashboardInfo("energia", "Energia", "mdi:lightning-bolt"),
    DashboardInfo("music-assistant", "Zene", "mdi:music", kind = DashboardInfo.Kind.music),
    DashboardInfo("kamerak", "Kamerák", "mdi:cctv"),
    DashboardInfo("kert", "Kert", "mdi:flower"),
    DashboardInfo("admin", "Rendszer", "mdi:cog", showInSidebar = false),
)

private val reports = mapOf(
    // Mixed: plugin-installable cards count as supported, only room-card is missing.
    "_default" to DashboardCompatibility.Report(total = 44, unsupported = mapOf("custom:room-card" to 1),
        viaPlugin = mapOf("custom:weather-chart-card" to 1, "custom:scheduler-card" to 2)),
    "energia" to DashboardCompatibility.Report(total = 18),
    "kamerak" to DashboardCompatibility.Report(total = 9, unsupported = mapOf("custom:webrtc-camera" to 3, "custom:frigate-card" to 1)),
    "kert" to DashboardCompatibility.Report(total = 12, unsupported = mapOf("custom:plant-card" to 4)),
    "admin" to DashboardCompatibility.Report(total = 0),
)
