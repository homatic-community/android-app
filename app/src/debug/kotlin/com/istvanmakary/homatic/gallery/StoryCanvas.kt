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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.AppSettings
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.profile.AppLanguage
import com.istvanmakary.homatic.core.profile.ConnectionText
import com.istvanmakary.homatic.core.profile.TextSize
import com.istvanmakary.homatic.platform.ClientCertificates
import com.istvanmakary.homatic.ui.profile.AppearancePage
import com.istvanmakary.homatic.ui.profile.CertificateState
import com.istvanmakary.homatic.ui.profile.DashboardOrderPage
import com.istvanmakary.homatic.ui.profile.DoorbellSettingsPage
import com.istvanmakary.homatic.ui.profile.DoorbellSettingsPreset
import com.istvanmakary.homatic.ui.profile.EntityChoiceList
import com.istvanmakary.homatic.ui.doorbell.DoorbellActions
import com.istvanmakary.homatic.ui.doorbell.DoorbellScreen
import com.istvanmakary.homatic.ui.profile.LanguagePage
import com.istvanmakary.homatic.ui.profile.LocationPage
import com.istvanmakary.homatic.ui.profile.LocationPermission
import com.istvanmakary.homatic.ui.profile.LocationState
import com.istvanmakary.homatic.ui.profile.NotificationsPage
import com.istvanmakary.homatic.ui.profile.NotificationsState
import com.istvanmakary.homatic.ui.profile.PermissionState
import com.istvanmakary.homatic.ui.profile.ProfilePage
import com.istvanmakary.homatic.ui.profile.ProfileScreen
import com.istvanmakary.homatic.ui.profile.ProfileSummary
import com.istvanmakary.homatic.ui.profile.ServerSettingsPage
import com.istvanmakary.homatic.ui.profile.title
import com.istvanmakary.homatic.ui.settings.HASettingsScreen
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.time.Instant
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Alignment
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.ui.moreinfo.MoreInfoContent
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.lovelace.DashboardStrategy
import com.istvanmakary.homatic.ui.common.ConnectionPill
import com.istvanmakary.homatic.ui.common.LoadError
import com.istvanmakary.homatic.ui.common.LoadingView
import com.istvanmakary.homatic.ui.common.PillKind
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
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
val renderableKinds = setOf("card", "view", "connection", "loading", "strategy", "onboarding", "moreInfo", "profile", "music", "widget", "plugin")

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
                    "profile" -> ProfileStoryScreen(story.id, store, width)
                    "widget" -> Box(Modifier.padding(vertical = 12.dp)) { WidgetStoryCanvas(story.id, store) }
                    "plugin" -> PluginStoryScreen(story, store, width)
                    // A whole screen: no section padding, the screen's own height, rounded like the iOS canvas.
                    "music" -> MusicGallery.preset(story.id)?.let { preset ->
                        Box(Modifier.fillMaxWidth().height(preset.height.dp).clip(RoundedCornerShape(12.dp))) { MusicStoryScreen(preset) }
                    }
                    "strategy" -> Box(Modifier.fillMaxWidth().height((story.kind["height"].double ?: 800.0).dp).padding(12.dp)) {
                        // Like DashboardScreen: once connected, and again when the states arrive.
                        val epoch by store.epoch.collectAsState()
                        val ids by store.entityIDs.collectAsState()
                        val view by produceState<Result<JSON?>?>(null, store, epoch, ids.size) {
                            if (epoch == 0) return@produceState
                            value = runCatching {
                                DashboardStrategy.resolve(story.config, store.entityIDs.value, { store.entity(it).value }, store::isSecondary,
                                    store::defaultDashboardInput, store::areaStrategyInput)["views"].array.orEmpty().let { views ->
                                    // `story_view`: the generated view to show, else the first (iOS `StrategyStoryScreen`).
                                    views.firstOrNull { it["path"].string == story.config["story_view"].string } ?: views.firstOrNull()
                                }
                            }
                        }
                        view?.let { v -> v.getOrNull()?.let { ViewRenderer(it) } ?: LoadError(v.exceptionOrNull()?.message ?: "") }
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
        "onboarding-szerver-ures" -> OnboardingServerStep(server, null, none)
        "onboarding-szerver-kliens-tanusitvany" -> OnboardingServerStep(server, null, none,
            certificate = CertificateState(ClientCertificates.Info("homatic-iphone", Instant.ofEpochSecond(1_830_297_600))))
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

/**
 * The iOS `ProfileStory` catalog: the Profile tab or one of its pages per story id, with the iOS presets and heights.
 */
@Composable
fun ProfileStoryScreen(id: String, store: HAStore, width: Double) {
    val height = when (id) {
        "profil-fooldal", "profil-fooldal-kep-nelkul" -> 1290
        "profil-megjelenes", "profil-nyelv", "profil-ertesitesek", "profil-ertesitesek-ujratelepites-utan",
        "profil-helyzet-kikapcsolva", "profil-ha-beallitasok-betoltes" -> 400
        "profil-also-sav" -> 600
        "profil-szerver-kliens-tanusitvany", "profil-szerver-lejart-kliens-tanusitvany" -> 1300
        "profil-helyzet-bekapcsolva" -> 500
        "profil-helyzet-csak-hasznalat-kozben" -> 560
        "profil-visszajelzes-ures", "profil-visszajelzes-kitoltve", "profil-visszajelzes-kuldes" -> 1000
        "profil-visszajelzes-hiba" -> 1080
        "profil-visszajelzes-elkuldve" -> 300
        "profil-visszajelzes-banner" -> 160
        "kaputelefon-beallitasok", "kaputelefon-beallitasok-nem-admin" -> 1300
        "kaputelefon-beallitasok-nincs-kaputelefon" -> 400
        "kaputelefon-entitas-valaszto" -> 500
        else -> if (id.startsWith("kaputelefon-hivas-")) 760 else 844
    }
    val cert = { expired: Boolean ->
        CertificateState(ClientCertificates.Info("homatic-iphone", Instant.ofEpochSecond(if (expired) 1_764_547_200 else 1_830_297_600)))
    }
    val zones = 4
    val tracker = "device_tracker.istis_iphone_homatic"
    Box(Modifier.width(width.dp).height(height.dp)) {
        when (id) {
            "profil-fooldal", "profil-fooldal-kep-nelkul" -> ProfileScreen(
                listOf(DashboardInfo("energia", "Energia", "mdi:lightning-bolt"), DashboardInfo("kert", "Kert", "mdi:flower")),
                ProfileSummary(notificationsOn = false, locationOn = false, appearance = AppSettings.Appearance.dark.title(),
                    language = AppLanguage.System.title, version = "0.1.0 (1)"),
                {}, {}, {})
            "profil-megjelenes" -> AppearancePage(AppSettings.Appearance.dark, TextSize.System, {}, {}, null)
            "profil-nyelv" -> LanguagePage(AppLanguage.System, perAppSupported = true, {}, {}, null)
            "profil-also-sav" -> {
                val dashboards by store.dashboards.collectAsState()
                DashboardOrderPage(dashboards, "", null, {}, null)
            }
            "profil-szerver", "profil-szerver-kliens-tanusitvany", "profil-szerver-lejart-kliens-tanusitvany" ->
                ServerPage(store, store.connection.credentials, if (id == "profil-szerver") CertificateState(null) else cert(id.contains("lejart")))
            "profil-szerver-vpn" -> ServerPage(store, Credentials(localURL = "http://192.168.1.10:8123".toHttpUrl(), viaVPN = true,
                auth = Credentials.Auth.LongLived("mock")), CertificateState(null))
            "profil-ertesitesek" -> NotificationsPage(NotificationsState(), {}, null)
            "profil-ertesitesek-ujratelepites-utan" -> NotificationsPage(NotificationsState(registered = true, permission = PermissionState.NotGranted), {}, null)
            "profil-helyzet-kikapcsolva" -> LocationPage(LocationState(), {}, null)
            "profil-helyzet-bekapcsolva" -> LocationPage(LocationState(true, LocationPermission.Always, tracker, zones, Clock.now().minusSeconds(125)), {}, null)
            "profil-helyzet-csak-hasznalat-kozben" -> LocationPage(LocationState(true, LocationPermission.WhileUsing, tracker, zones), {}, null)
            "profil-diagnosztika" -> com.istvanmakary.homatic.ui.diagnostics.DiagnosticsScreen(
                preset = com.istvanmakary.homatic.ui.diagnostics.DiagnosticsPreset(
                    com.istvanmakary.homatic.ui.diagnostics.previewLines, com.istvanmakary.homatic.ui.diagnostics.previewReports))
            "profil-visszajelzes-ures", "profil-visszajelzes-kitoltve", "profil-visszajelzes-kuldes", "profil-visszajelzes-hiba",
            "profil-visszajelzes-elkuldve" -> {
                val filled = com.istvanmakary.homatic.ui.feedback.FeedbackPreset(4, "Gyors, és a kamerák végre azonnal betöltenek.",
                    "Hiányzik a naptár kártya.", 8, "teszt@example.com", true)
                val preset = when (id) {
                    "profil-visszajelzes-ures" -> com.istvanmakary.homatic.ui.feedback.FeedbackPreset()
                    "profil-visszajelzes-kuldes" -> filled.copy(phase = com.istvanmakary.homatic.ui.feedback.FeedbackPhase.Sending)
                    "profil-visszajelzes-hiba" -> filled.copy(phase = com.istvanmakary.homatic.ui.feedback.FeedbackPhase.Failed(tr("The server is not responding")))
                    "profil-visszajelzes-elkuldve" -> filled.copy(phase = com.istvanmakary.homatic.ui.feedback.FeedbackPhase.Sent)
                    else -> filled
                }
                com.istvanmakary.homatic.ui.feedback.FeedbackScreen(com.istvanmakary.homatic.core.feedback.FeedbackSchedule.Trigger.Profile, preset = preset)
            }
            "profil-visszajelzes-banner" -> Box(Modifier.fillMaxWidth().padding(16.dp)) {
                com.istvanmakary.homatic.ui.feedback.FeedbackBanner(onOpen = {}, onDismiss = {}, autoHide = false)
            }
            "profil-ha-beallitasok-betoltes" -> ProfilePage(tr("Home Assistant settings"), null, scrolls = false, padded = false) {
                Box(Modifier.weight(1f)) { HASettingsScreen(preview = true) }
            }
            "kaputelefon-beallitasok", "kaputelefon-beallitasok-nem-admin", "kaputelefon-beallitasok-nincs-kaputelefon" -> {
                val admin = id != "kaputelefon-beallitasok-nem-admin"
                DoorbellSettingsPage(null, DoorbellSettingsPreset(if (id.endsWith("nincs-kaputelefon")) null else DoorbellStories.config,
                    admin = admin, devices = if (admin) DoorbellStories.ringDevices else emptyList(),
                    ringing = setOf("mobile_app_isti_s_iphone_homatic", "mobile_app_lilla_s_iphone_homatic")))
            }
            "kaputelefon-beallitasok-ha-bol-admin", "kaputelefon-beallitasok-ha-bol-nem-admin" -> {
                val admin = id.endsWith("-admin") && !id.endsWith("nem-admin")
                DoorbellSettingsPage(null, DoorbellSettingsPreset(null, admin = admin, remote = DoorbellStories.remote,
                    homaticDevices = if (admin) DoorbellStories.homaticDevices else emptyList()))
            }
            "kaputelefon-entitas-valaszto" -> EntityChoiceList(tr("Opens the door"),
                listOf("button.main_door_answer_call_2", "button.main_door_hangup_call_2", "switch.main_door_door_relay_0"),
                "switch.main_door_door_relay_0", onBack = null) {}
            else -> DoorbellStories.call(id)?.let { (call, state) ->
                DoorbellScreen(call, state, DoorbellActions(), now = Instant.ofEpochSecond(1_767_261_421))
            }
        }
    }
}

@Composable
private fun ServerPage(store: HAStore, credentials: Credentials, certificate: CertificateState) {
    val status by store.connection.status.collectAsState()
    val route by store.connection.route.collectAsState()
    val entities by store.entityIDs.collectAsState()
    val log by store.connection.log.collectAsState()
    ServerSettingsPage(credentials, ConnectionText.full(status, route), entities.size, log, certificate, null, {}, { Result.success("") })
}

/**
 * The iOS `PluginStoryScreen`: a plugin card on the dashboard background, the consent sheet's content (also the Install
 * over a pop-up: only the consent sheet is visible there) or Settings, Community extensions, at the story's height.
 */
@Composable
fun PluginStoryScreen(story: Story, store: HAStore, width: Double) {
    val screen = story.kind["screen"].string ?: "card"
    val height = (story.kind["height"].double ?: 700.0).dp
    val host = com.istvanmakary.homatic.ui.plugins.rememberPluginHost()
    when {
        screen == "consent" || screen.startsWith("popup") -> {
            val request by host.consent.collectAsState()
            // The sheet's own surface (the iOS sheet is the system grouped background).
            Box(Modifier.width(width.dp).height(height).clip(RoundedCornerShape(12.dp))
                .background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow)) {
                request?.let { com.istvanmakary.homatic.ui.plugins.PluginConsentContent(it, preview = true) }
            }
        }
        screen == "settings" -> Box(Modifier.width(width.dp).height(height).clip(RoundedCornerShape(12.dp))) {
            com.istvanmakary.homatic.ui.plugins.CommunityExtensionsList(onBack = null) {}
        }
        else -> Box(Modifier.padding(12.dp)) { SectionView(jsonOf("cards" to listOf(story.config))) }
    }
}
