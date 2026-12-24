package com.istvanmakary.homatic.ui.feedback

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.core.feedback.FeedbackClient
import com.istvanmakary.homatic.core.feedback.FeedbackSchedule
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.telemetry.AppInfo
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.AppBackground
import com.istvanmakary.homatic.ui.theme.HomaticTheme
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Fixed answers and state instead of an empty form (previews / catalog; iOS `FeedbackView.Preset`). */
data class FeedbackPreset(
    val rating: Int = 0, val liked: String = "", val disliked: String = "", val nps: Int? = null, val email: String = "",
    val attachLog: Boolean = false, val phase: FeedbackPhase = FeedbackPhase.Editing,
)

sealed interface FeedbackPhase {
    data object Editing : FeedbackPhase
    data object Sending : FeedbackPhase
    data object Sent : FeedbackPhase
    data class Failed(val message: String) : FeedbackPhase
}

/**
 * The short in-app survey (Profile → Feedback, or the feedback banner). Sent anonymously to auth.homatic.app/feedback.
 * [haVersion]: `store.connection.haVersion` (the host passes it; null in previews). [onClose]: cancel, or 1.2 s after sending.
 * With a [preset] nothing is sent and no signal goes out.
 */
@Composable
fun FeedbackScreen(trigger: FeedbackSchedule.Trigger, modifier: Modifier = Modifier, preset: FeedbackPreset? = null,
                   haVersion: String? = null, onClose: () -> Unit = {}) {
    val p = preset ?: FeedbackPreset()
    var rating by remember { mutableIntStateOf(p.rating) }
    var liked by remember { mutableStateOf(p.liked) }
    var disliked by remember { mutableStateOf(p.disliked) }
    var nps by remember { mutableStateOf(p.nps) }
    var email by remember { mutableStateOf(p.email) }
    var attachLog by remember { mutableStateOf(p.attachLog) }
    var phase by remember { mutableStateOf(p.phase) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = LocalPalette.current

    LaunchedEffect(Unit) { if (preset == null) Telemetry.signal("Feedback.opened", mapOf("trigger" to trigger.raw), null) }

    fun send() {
        if (preset != null) return
        phase = FeedbackPhase.Sending
        val withLog = attachLog
        scope.launch {
            try {
                val log = if (withLog) withContext(Dispatchers.Default) {
                    FeedbackClient.logAttachment(AppLog.recent(), "Homatic ${AppInfo.versionName(context)} (${AppInfo.build(context)}) · Android ${Build.VERSION.RELEASE}")
                } else null
                FeedbackClient.send(FeedbackClient.Payload(
                    trigger = trigger.raw, rating = rating, nps = nps, liked = liked, disliked = disliked, email = email.trim(),
                    appVersion = AppInfo.versionName(context), build = AppInfo.build(context), osVersion = Build.VERSION.RELEASE,
                    device = Build.MODEL, lang = Locale.getDefault().toLanguageTag(), haVersion = haVersion, log = log))
                Telemetry.signal("Feedback.submitted", mapOf("trigger" to trigger.raw, "rating" to rating.toString(),
                    "nps" to (nps?.toString() ?: "-"), "log" to withLog.toString()), null)
                FeedbackSchedule.answered(SharedScheduleStore(context), FeedbackSchedule.minor(AppInfo.versionName(context)))
                phase = FeedbackPhase.Sent
                delay(1_200)
                onClose()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                phase = FeedbackPhase.Failed(e.message ?: Telemetry.kind(e))
            }
        }
    }

    AppBackground(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClose) { Text(tr("Cancel"), color = Theme.accent) }
                Text(tr("Feedback"), Modifier.weight(1f), style = Typo.sectionTitle, color = palette.primary, textAlign = TextAlign.Center)
                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                    when {
                        phase == FeedbackPhase.Sending -> CircularProgressIndicator(Modifier.size(22.dp).padding(end = 0.dp), strokeWidth = 2.dp, color = Theme.accent)
                        phase != FeedbackPhase.Sent -> TextButton(::send, enabled = rating > 0) { Text(tr("Send"), color = if (rating > 0) Theme.accent else palette.tertiary) }
                        else -> Box(Modifier.size(64.dp))
                    }
                }
            }
            if (phase == FeedbackPhase.Sent) {
                Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    MdiIcon("mdi:check-circle", Color(0xFF34C759), 44.dp)
                    Text(tr("Thanks for the feedback!"), style = Typo.sectionTitle, color = palette.primary)
                }
            } else {
                val enabled = phase != FeedbackPhase.Sending
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    Section(tr("How happy are you with Homatic?")) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
                            for (i in 1..5) {
                                val stars = tr("%lld stars", i)
                                Box(Modifier.size(40.dp).clickable(enabled) { rating = i }.androidSemantics(stars), contentAlignment = Alignment.Center) {
                                    MdiIcon(if (i <= rating) "mdi:star" else "mdi:star-outline", if (i <= rating) Color(0xFFFFCC00) else palette.secondary, 32.dp)
                                }
                            }
                        }
                    }
                    Section(tr("What do you like?")) { Field(liked, { liked = it }, enabled) }
                    Section(tr("What bothers you, what's missing?")) { Field(disliked, { disliked = it }, enabled) }
                    Section(tr("How likely are you to recommend it to a friend?")) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            for (i in 0..10) {
                                val on = nps == i
                                Box(Modifier.weight(1f).heightIn(min = 32.dp).background(if (on) Theme.accent else palette.cardFill, CircleShape)
                                    .clickable(enabled) { nps = if (on) null else i }, contentAlignment = Alignment.Center) {
                                    Text("$i", style = Typo.tileValue.copy(fontWeight = if (on) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal),
                                        color = if (on) Color.White else palette.primary)
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(tr("Not at all"), style = Typo.caption, color = palette.secondary)
                            Text(tr("Very likely"), style = Typo.caption, color = palette.secondary)
                        }
                    }
                    Section(null) {
                        OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
                            label = { Text(tr("Email")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("Attach diagnostic log"), Modifier.weight(1f), style = Typo.rowName, color = palette.primary)
                            Switch(attachLog, { attachLog = it }, enabled = enabled)
                        }
                        Text(tr("Email only if we may write back. Sent along: app and Android version, device model, language, Home Assistant version – nothing that names your home."),
                            Modifier.padding(top = 6.dp), style = Typo.caption, color = palette.secondary)
                    }
                    (phase as? FeedbackPhase.Failed)?.let {
                        Text(tr("Couldn't send: %@", it.message), style = Typo.rowName, color = Color(0xFFFF453A))
                    }
                }
            }
        }
    }
}

private fun Modifier.androidSemantics(label: String) = this.then(Modifier.semantics { contentDescription = label })

@Composable
private fun Section(title: String?, content: @Composable () -> Unit) {
    val palette = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        title?.let { Text(it, style = Typo.header, color = palette.secondary) }
        Column(Modifier.fillMaxWidth().background(palette.cardFill, Theme.cardShape).padding(12.dp)) { content() }
    }
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, enabled: Boolean) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), enabled = enabled, minLines = 2, maxLines = 6, placeholder = { Text(tr("Optional")) })
}

private val filled = FeedbackPreset(4, "Gyors, és a kamerák végre azonnal betöltenek.", "Hiányzik a naptár kártya.", 8, "teszt@example.com", true)

@Preview(widthDp = 390, heightDp = 1000) @Composable private fun PreviewEmpty() = HomaticTheme(true) { FeedbackScreen(FeedbackSchedule.Trigger.Profile, preset = FeedbackPreset()) }
@Preview(widthDp = 390, heightDp = 1000) @Composable private fun PreviewFilled() = HomaticTheme(true) { FeedbackScreen(FeedbackSchedule.Trigger.Profile, preset = filled) }
@Preview(widthDp = 390, heightDp = 1000) @Composable private fun PreviewSending() = HomaticTheme(true) { FeedbackScreen(FeedbackSchedule.Trigger.Profile, preset = filled.copy(phase = FeedbackPhase.Sending)) }
@Preview(widthDp = 390, heightDp = 1080) @Composable private fun PreviewFailed() = HomaticTheme(true) { FeedbackScreen(FeedbackSchedule.Trigger.Profile, preset = filled.copy(phase = FeedbackPhase.Failed("The Internet connection appears to be offline."))) }
@Preview(widthDp = 390, heightDp = 300) @Composable private fun PreviewSent() = HomaticTheme(true) { FeedbackScreen(FeedbackSchedule.Trigger.Profile, preset = filled.copy(phase = FeedbackPhase.Sent)) }
@Preview(widthDp = 390, heightDp = 160) @Composable private fun PreviewBanner() = HomaticTheme(true) { FeedbackBanner({}, {}, autoHide = false) }
