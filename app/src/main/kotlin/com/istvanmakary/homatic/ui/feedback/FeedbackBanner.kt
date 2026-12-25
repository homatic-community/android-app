package com.istvanmakary.homatic.ui.feedback

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.core.feedback.FeedbackSchedule
import com.istvanmakary.homatic.core.feedback.ScheduleStore
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.telemetry.AppInfo
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import kotlinx.coroutines.delay

/** [FeedbackSchedule]'s preferences in SharedPreferences (`feedback`); no entry in AppSettings needed. */
class SharedScheduleStore(context: Context) : ScheduleStore {
    private val p = context.applicationContext.getSharedPreferences("feedback", Context.MODE_PRIVATE)
    override fun long(key: String) = if (p.contains(key)) p.getLong(key, 0) else null
    override fun string(key: String) = p.getString(key, null)
    override fun int(key: String) = p.getInt(key, 0)
    override fun putLong(key: String, value: Long) = p.edit().putLong(key, value).apply()
    override fun putString(key: String, value: String) = p.edit().putString(key, value).apply()
    override fun putInt(key: String, value: Int) = p.edit().putInt(key, value).apply()
    override fun remove(key: String) = p.edit().remove(key).apply()

    companion object {
        /** Sign-out: the next setup counts again (call from the sign-out path). */
        fun reset(context: Context) = FeedbackSchedule.reset(SharedScheduleStore(context))
        /** The onboarding was just finished (optional: the first launch after it notes the same day). */
        fun setupFinished(context: Context) = FeedbackSchedule.setupFinished(SharedScheduleStore(context), Clock.nowMillis())
    }
}

/**
 * The feedback offer: a glass-like capsule at the top (not a sheet), gone after 10 s, on ✕ or a swipe up. A tap opens
 * the survey. Off the timer in previews / the catalog ([autoHide] = false).
 */
@Composable
fun FeedbackBanner(onOpen: () -> Unit, onDismiss: (byUser: Boolean) -> Unit, modifier: Modifier = Modifier, autoHide: Boolean = true) {
    val label = tr("Not now")
    Surface(
        onClick = onOpen,
        modifier = modifier.widthIn(max = 500.dp).fillMaxWidth()
            .pointerInput(Unit) {
                var total = 0f
                detectVerticalDragGestures(onDragStart = { total = 0f }, onDragEnd = { if (total < -12f) onDismiss(true) }) { _, dy -> total += dy }
            },
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp, shadowElevation = 6.dp,
    ) {
        Row(Modifier.padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MdiIcon("mdi:comment-text-multiple", MaterialTheme.colorScheme.primary, 24.dp)
            Column(Modifier.weight(1f)) {
                Text(tr("How do you like Homatic?"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                Text(tr("1 minute of feedback"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            IconButton({ onDismiss(true) }, modifier = Modifier.semantics { contentDescription = label }) {
                MdiIcon("mdi:close", MaterialTheme.colorScheme.onSurfaceVariant, 18.dp)
            }
        }
    }
    if (autoHide) LaunchedEffect(Unit) { delay(10_000); onDismiss(false) }
}

/**
 * The banner on top of the tabs (iOS `RootView` overlay + `offerFeedback`) and the survey it opens in a full-screen dialog.
 * A few seconds after the app comes to the foreground, if [FeedbackSchedule.due] and nothing else is up.
 */
@Composable
fun FeedbackOffer(haVersion: () -> String?, modifier: Modifier = Modifier, debugForceDue: Boolean = false) {
    val context = LocalContext.current
    val schedule = remember { SharedScheduleStore(context) }
    val version = remember { FeedbackSchedule.minor(AppInfo.versionName(context)) }
    var banner by remember { mutableStateOf<FeedbackSchedule.Trigger?>(null) }
    var survey by remember { mutableStateOf<FeedbackSchedule.Trigger?>(null) }
    val owner = LocalLifecycleOwner.current

    LaunchedEffect(Unit) {
        FeedbackSchedule.launch(schedule, onboarded = true, version = version, now = Clock.nowMillis())
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (banner != null || survey != null) return@repeatOnLifecycle
            delay(3_000)
            val t = FeedbackSchedule.due(schedule, version, Clock.nowMillis(), debugForceDue) ?: return@repeatOnLifecycle
            FeedbackSchedule.shown(schedule, version)
            Telemetry.signal("Feedback.shown", mapOf("trigger" to t.raw), null)
            AppLog.metrics.notice("feedback banner shown (${t.raw})")
            banner = t
        }
    }

    AnimatedVisibility(banner != null, modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
        val t = banner ?: FeedbackSchedule.Trigger.AutoSetup
        FeedbackBanner(
            onOpen = {
                FeedbackSchedule.answered(schedule, version)
                Telemetry.signal("Feedback.bannerTapped", mapOf("trigger" to t.raw), null)
                banner = null; survey = t
            },
            onDismiss = { byUser ->
                if (byUser) {
                    FeedbackSchedule.answered(schedule, version)
                    Telemetry.signal("Feedback.dismissed", mapOf("trigger" to t.raw), null)
                }
                banner = null
            },
        )
    }

    survey?.let { t ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { survey = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            FeedbackScreen(t, haVersion = haVersion(), onClose = { survey = null })
        }
    }
}
