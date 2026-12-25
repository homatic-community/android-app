package com.istvanmakary.homatic.widgets

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.format.EntityActivityState
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme

/**
 * "Follow in a notification" (the iOS Live Activity): one entity's state in an ongoing notification, updated while the
 * app runs (`WidgetSync`). On Android 16+ it asks to be a Live Update (progress style, status bar chip); older versions get
 * the same content as a plain ongoing notification with a progress bar or a countdown.
 */
object FollowNotifications {
    private const val CHANNEL = "follow"
    private const val TAG = "follow"
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("follow", Context.MODE_PRIVATE)

    /** Last drawn content per entity: a change that looks the same isn't posted again. */
    private val last = HashMap<String, EntityActivityState>()

    fun following(context: Context): Set<String> = prefs(context).getStringSet("ids", emptySet()).orEmpty()
    fun isFollowing(context: Context, id: String) = id in following(context)

    private fun canPost(context: Context) =
        Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun start(context: Context, e: Entity) {
        if (!canPost(context)) return
        prefs(context).edit().putStringSet("ids", following(context) + e.id).apply()
        post(context, e)
    }

    fun stop(context: Context, entityID: String) {
        prefs(context).edit().putStringSet("ids", following(context) - entityID).apply()
        last.remove(entityID)
        NotificationManagerCompat.from(context).cancel(TAG, entityID.hashCode())
    }

    /** Sign out: nothing of the old account stays in the shade. */
    fun stopAll(context: Context) { following(context).toList().forEach { stop(context, it) } }

    /** A followed entity changed: new content, if it looks different. */
    fun update(context: Context, e: Entity) {
        if (!isFollowing(context, e.id)) return
        val state = EntityActivityState.of(e)
        // The countdown's end moves with every refresh of "remaining": compare it coarsely.
        val key = state.copy(endDate = state.endDate?.let { java.time.Instant.ofEpochSecond(it.epochSecond / 30 * 30) })
        if (last[e.id] == key) return
        post(context, e)
    }

    private fun post(context: Context, e: Entity) {
        val state = EntityActivityState.of(e)
        last[e.id] = state.copy(endDate = state.endDate?.let { java.time.Instant.ofEpochSecond(it.epochSecond / 30 * 30) })
        val nm = NotificationManagerCompat.from(context)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                androidx.core.app.NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                    .setName(tr("Followed devices")).setShowBadge(false).build(),
            )
        }
        val open = PendingIntent.getActivity(context, e.id.hashCode(), PhoneIntents.open(context, e.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getBroadcast(
            context, e.id.hashCode(), Intent(context, FollowStopReceiver::class.java).putExtra("entity_id", e.id).setPackage(context.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = e.name
        val text = listOfNotNull(state.stateText, state.detail).joinToString(" · ")
        val color = if (state.active) 0xFF739EFF.toInt() else WidgetIcons.MUTED
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(IconCompat.createWithBitmap(WidgetIcons.glyph(context, state.symbol, 0xFFFFFFFF.toInt(), (24 * context.resources.displayMetrics.density).toInt())))
            .setContentTitle(title).setContentText(text)
            .setColor(color).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, tr("Stop"), stop)
        state.progress?.let { b.setProgress(100, (it * 100).toInt(), false) }
        state.endDate?.let { end ->
            b.setWhen(end.toEpochMilli()).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        }
        if (Build.VERSION.SDK_INT >= 36) {
            // Android 16 Live Update: promoted ongoing notification with the progress style and a short chip text.
            b.setRequestPromotedOngoing(true).setShortCriticalText(state.stateText.take(7))
            state.progress?.let { b.setStyle(NotificationCompat.ProgressStyle().setProgress((it * 100).toInt())) }
        }
        if (!nm.areNotificationsEnabled()) return
        try { nm.notify(TAG, e.id.hashCode(), b.build()) } catch (_: SecurityException) {} // permission revoked meanwhile
    }
}

/** The notification's "Stop": only ends the following (a local change, never an action on the entity). */
class FollowStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra("entity_id")?.let { FollowNotifications.stop(context, it) }
    }
}

/**
 * The more-info sheet's follow row (iOS "Follow in Live Activity"): `row { FollowRow(e) }` in the sheet's details,
 * before the attributes.
 */
@Composable
fun FollowRow(e: Entity) {
    val context = LocalContext.current
    var following by remember(e.id) { mutableStateOf(FollowNotifications.isFollowing(context, e.id)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) { FollowNotifications.start(context, e); following = true }
    }
    val palette = LocalPalette.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable {
                if (following) { FollowNotifications.stop(context, e.id); following = false }
                else if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else { FollowNotifications.start(context, e); following = true }
            }.padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MdiIcon(if (following) "mdi:pin-off-outline" else "mdi:pin-outline", Theme.accent, 22.dp)
            Text(if (following) tr("Stop following") else tr("Follow in notification"), color = Theme.accent, modifier = Modifier.padding(start = 12.dp))
        }
        Text(tr("Shows the state in an ongoing notification. Updates while Homatic is running."), color = palette.secondary, modifier = Modifier.padding(bottom = 8.dp))
    }
}
