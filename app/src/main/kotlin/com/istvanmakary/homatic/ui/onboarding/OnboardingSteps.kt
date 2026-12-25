package com.istvanmakary.homatic.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import com.istvanmakary.homatic.core.onboarding.Onboarding
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.glass
import com.istvanmakary.homatic.core.tr

/** The first page: the glowing house, the wordmark, three things the app does, page dots and "Continue". */
@Composable
fun OnboardingWelcome(pages: Int, onContinue: () -> Unit) {
    val palette = LocalPalette.current
    OnboardingBackground(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Column(Modifier.padding(top = 36.dp), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        HouseMark(Modifier.size(150.dp, 128.dp).padding(8.dp), glow = 18.dp)
                        Wordmark(40)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(tr("Welcome to Homatic!"), style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold), color = palette.primary, textAlign = TextAlign.Center)
                        Text(tr("A native Home Assistant app."), style = TextStyle(fontSize = 17.sp), color = palette.secondary, textAlign = TextAlign.Center)
                        Text(tr("Get started in a few simple steps"), style = TextStyle(fontSize = 15.sp), color = palette.tertiary, textAlign = TextAlign.Center)
                    }
                    Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Feature("home", tr("Control your home"), Modifier.weight(1f))
                        Feature("view-dashboard", tr("Custom dashboards"), Modifier.weight(1f))
                        Feature("bell-badge", tr("Smart notifications"), Modifier.weight(1f))
                    }
                }
            }
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(start = 22.dp, end = 22.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    repeat(pages) { i ->
                        Box(Modifier.size(if (i == 0) 20.dp else 7.dp, 7.dp).clip(CircleShape)
                            .background(if (i == 0) Theme.accentGradient else Brush.linearGradient(listOf(palette.separator, palette.separator))))
                    }
                }
                PrimaryButton(tr("Continue"), onContinue)
            }
        }
    }
}

@Composable
private fun Feature(icon: String, title: String, modifier: Modifier) {
    Column(modifier.fillMaxHeight().glass(LocalPalette.current, RoundedCornerShape(18.dp)).padding(vertical = 14.dp, horizontal = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        IconTile(icon, 48.dp)
        Text(title, style = Typo.caption, color = LocalPalette.current.primary, textAlign = TextAlign.Center)
    }
}

/**
 * Home Wi-Fi: with location access Android reveals the current network's name, which becomes a home network
 * (local address there, remote elsewhere). Android can't list networks or their strength either, so another one is typed in.
 * Stateless: the permission and the reading come in (the app: [LiveWifiStep]; the catalog: presets).
 */
@Composable
fun OnboardingWifiStep(
    nav: OnboardingNav,
    saved: List<String>,
    granted: Boolean,
    denied: Boolean,
    current: String?,
    reading: Boolean = false,
    onRequest: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onLater: () -> Unit = nav.next,
    /** Saved with "Continue"; "Later" leaves the server's list as it was. */
    onSave: (List<String>) -> Unit,
) {
    val palette = LocalPalette.current
    var ssids by remember { mutableStateOf(saved) }
    var manual by remember { mutableStateOf("") }
    // The current network is taken as home unless the user already picked some.
    androidx.compose.runtime.LaunchedEffect(current) { if (current != null && ssids.isEmpty()) ssids = Onboarding.adding(current, ssids) }
    fun addManual() { ssids = Onboarding.adding(manual, ssids); manual = "" }

    OnboardingPage(nav, primary = tr("Continue"), action = { onSave(ssids); nav.next() }, later = onLater) {
        IconTile("wifi", 52.dp, ring = true)
        OnboardingTitle(tr("Home network"), tr("Homatic picks the fastest connection by itself."))
        // Once access is given, the networks take the explanation's place (it all fits on one screen).
        if (!granted) Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            BenefitRow("home-map-marker", tr("Recognises your home network"), tr("By its Wi-Fi name"))
            BenefitRow("lightning-bolt", tr("Local at home"), tr("Fast, direct connection to your server"))
            BenefitRow("earth", tr("Remote elsewhere"), tr("Over your remote address, securely"))
        }
        OnboardingCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconTile("map-marker", 36.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(tr("Allow location access"), style = Typo.cardTitle, color = palette.primary)
                    Text(tr("Android only reveals the Wi-Fi name with it"), style = Typo.caption, color = palette.secondary)
                }
                if (granted) MdiIcon("check-circle", OnboardingGreen, 26.dp, Modifier.semantics { contentDescription = tr("Enabled") })
                else Switch(false, { if (it) onRequest() }, enabled = !reading, colors = SwitchDefaults.colors(checkedTrackColor = Theme.accent, checkedThumbColor = Color.White))
            }
            if (denied && !granted) Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Location access is off for Homatic."), style = Typo.caption, color = palette.secondary, modifier = Modifier.weight(1f))
                Text(tr("Open in Settings"), style = Typo.caption, color = Theme.accent, modifier = Modifier.clickable(onClick = onOpenSettings).padding(4.dp))
            }
        }
        if (granted) OnboardingCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr("Your home Wi-Fi"), style = Typo.header, color = palette.secondary)
                if (current != null) Network(current, tr("Current network"), current in ssids) { ssids = toggle(ssids, current) }
                else if (reading) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
                else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    MdiIcon("wifi-off", palette.secondary, 20.dp)
                    Text(tr("Not on Wi-Fi right now"), style = Typo.rowName, color = palette.secondary)
                }
                ssids.filter { it != current }.forEach { s -> Network(s, null, true) { ssids = toggle(ssids, s) } }
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(palette.separator))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    MdiIcon("plus-circle-outline", Theme.accent, 22.dp)
                    androidx.compose.foundation.text.BasicTextField(
                        manual, { manual = it }, Modifier.weight(1f), singleLine = true,
                        textStyle = Typo.rowName.copy(color = palette.primary),
                        cursorBrush = Brush.linearGradient(listOf(Theme.accent, Theme.accent)),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, autoCorrectEnabled = false),
                        keyboardActions = KeyboardActions(onDone = { addManual() }),
                        decorationBox = { inner ->
                            Box(Modifier.heightIn(min = 32.dp), contentAlignment = Alignment.CenterStart) {
                                if (manual.isEmpty()) Text(tr("Other network"), style = Typo.rowName, color = palette.tertiary)
                                inner()
                            }
                        },
                    )
                    if (manual.isNotBlank()) Text(tr("Add"), style = Typo.cardTitle, color = Theme.accent, modifier = Modifier.clickable { addManual() }.padding(4.dp))
                }
            }
        }
    }
}

private fun toggle(list: List<String>, s: String) = if (s in list) list - s else Onboarding.adding(s, list)

/** Tap toggles whether it counts as home. */
@Composable
private fun Network(name: String, detail: String?, on: Boolean, onToggle: () -> Unit) {
    val palette = LocalPalette.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onToggle), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { com.istvanmakary.homatic.ui.onboarding.GradientGlyph("wifi", 20.dp) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(name, style = Typo.cardTitle, color = palette.primary)
            detail?.let { Text(it, style = Typo.caption, color = palette.secondary) }
        }
        if (on) MdiIcon("check-circle", OnboardingGreen, 24.dp) else MdiIcon("circle-outline", palette.tertiary, 24.dp)
    }
}

/** Notification permission as the push step sees it. */
enum class PushPermission { NotAsked, On, Denied }

/**
 * Notifications: a drawn phone with a sample alert, three benefits, and the button that asks for the permission
 * (Android 13+ `POST_NOTIFICATIONS`). Refused → a way to the system settings. Registering the phone in HA comes later.
 */
@Composable
fun OnboardingPushStep(nav: OnboardingNav, state: PushPermission, onEnable: () -> Unit = {}, onOpenSettings: () -> Unit = {}, error: String? = null,
                       onLater: () -> Unit = nav.next) {
    val palette = LocalPalette.current
    OnboardingPage(nav, primary = if (state == PushPermission.NotAsked) tr("Enable push notifications") else tr("Continue"),
        action = { if (state == PushPermission.NotAsked) onEnable() else nav.next() },
        later = if (state == PushPermission.NotAsked) onLater else null) {
        PhoneMockup(Modifier.padding(top = 4.dp))
        OnboardingTitle(tr("Notifications"), tr("Your automations reach you even when the app is closed."))
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            BenefitRow("alert-outline", tr("Alerts from automations"), tr("Leaks, doors, alarms – the moment they happen"))
            BenefitRow("gesture-tap-button", tr("Buttons in the notification"), tr("Answer without opening the app"))
            BenefitRow("open-in-app", tr("Straight to the device"), tr("A tap opens the right entity"))
        }
        when (state) {
            PushPermission.On -> EnabledBadge()
            PushPermission.Denied -> Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(tr("Notifications are turned off for Homatic in the system settings."), style = Typo.caption, color = palette.secondary, textAlign = TextAlign.Center)
                OutlinedButton(onOpenSettings) { Text(tr("Open in Settings")) }
            }
            PushPermission.NotAsked -> Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(tr("Adds this phone to Home Assistant as a device, so automations can send notifications to Homatic."),
                    style = Typo.caption, color = palette.secondary, textAlign = TextAlign.Center)
                error?.let { Text(it, style = Typo.caption, color = Color(0xFFFF3B30), textAlign = TextAlign.Center) }
            }
        }
    }
}

/** A phone outline with the time and one Homatic notification – vector, follows light / dark. */
@Composable
fun PhoneMockup(modifier: Modifier = Modifier) {
    val dark = LocalPalette.current.dark
    val screen = RoundedCornerShape(30.dp)
    Box(
        modifier.size(236.dp, 190.dp)
            .semantics { contentDescription = tr("Water leak in the boiler room!") }
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(0f to Color.Black, 0.5f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
            }
            .clip(screen)
            .background(Brush.linearGradient(listOf(Theme.accent.copy(alpha = 0.35f), Theme.violet.copy(alpha = 0.25f), Theme.cyan.copy(alpha = 0.15f))))
            .border(6.dp, if (dark) Color.White.copy(alpha = 0.35f) else Color.Black.copy(alpha = 0.75f), screen),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.padding(top = 15.dp).size(70.dp, 20.dp).background(Color.Black, CircleShape))
            Text("9:41", style = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = Color.White.copy(alpha = 0.95f))
            Notification(Modifier.padding(horizontal = 16.dp))
        }
    }
}

@Composable
private fun Notification(modifier: Modifier) {
    val palette = LocalPalette.current
    Row(modifier.fillMaxWidth().background(if (palette.dark) Color(0xFF2A3050).copy(alpha = 0.9f) else Color.White.copy(alpha = 0.85f), RoundedCornerShape(18.dp)).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(32.dp).background(Color(0xFF0F1A36), RoundedCornerShape(8.dp)).padding(5.dp)) { HouseMark(Modifier.fillMaxSize()) }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Homatic", style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = palette.primary, modifier = Modifier.weight(1f))
                Text(tr("now"), style = TextStyle(fontSize = 11.sp), color = palette.secondary)
            }
            Text(tr("Water leak in the boiler room!"), style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tr("The leak sensor detected water."), style = TextStyle(fontSize = 11.sp), color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Music Assistant was found: its players, and what the native Music screen does. Only in the flow with MA. */
@Composable
fun OnboardingMusicStep(nav: OnboardingNav, players: List<String>) {
    val palette = LocalPalette.current
    OnboardingPage(nav, primary = tr("Continue"), action = nav.next) {
        Box {
            IconTile("music-note", 52.dp, ring = true)
            Box(Modifier.align(Alignment.TopEnd).offset(x = (-22).dp, y = 22.dp).size(24.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
                MdiIcon("check-circle", OnboardingGreen, 24.dp)
            }
        }
        OnboardingTitle(tr("Music Assistant found"), tr("Your speakers play natively from Homatic."))
        OnboardingCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr("Players found"), style = Typo.header, color = palette.secondary)
                players.forEach { name ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { GradientGlyph("speaker", 20.dp) }
                        Text(name, style = Typo.cardTitle, color = palette.primary, modifier = Modifier.weight(1f))
                        MdiIcon("check-circle", OnboardingGreen, 22.dp)
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MusicFeature("bookshelf", tr("Library"), Modifier.weight(1f))
                MusicFeature("magnify", tr("Search"), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MusicFeature("play", tr("Playback"), Modifier.weight(1f))
                MusicFeature("speaker-multiple", tr("Grouping"), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MusicFeature(icon: String, title: String, modifier: Modifier) {
    Row(modifier.glass(LocalPalette.current, RoundedCornerShape(16.dp)).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(icon, 34.dp)
        Text(title, style = Typo.cardTitle, color = LocalPalette.current.primary, maxLines = 1)
    }
}
