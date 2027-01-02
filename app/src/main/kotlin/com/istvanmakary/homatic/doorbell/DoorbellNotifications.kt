package com.istvanmakary.homatic.doorbell

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import com.istvanmakary.homatic.R
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.HAQuickClient
import com.istvanmakary.homatic.core.doorbell.DoorbellCall
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.push.Notifier

/**
 * The doorbell's notifications (the Android stand-in for CallKit): an incoming call (CallStyle, full-screen intent to
 * [DoorbellActivity] over the lock screen, the doorbell sound looping on its own channel) and the missed ring with the
 * camera's picture.
 */
object DoorbellNotifications {
    const val CHANNEL = "doorbell_calls"
    private const val TAG_CALL = "doorbell-call"
    private const val TAG_MISSED = "doorbell-missed"

    fun sound(context: Context): Uri =
        Uri.parse("${ContentResolver.SCHEME_ANDROID_RESOURCE}://${context.packageName}/${R.raw.doorbell}")

    /** Idempotent; the doorbell sound as the channel's (the user may change it in the system settings). */
    fun createChannel(context: Context) {
        val ch = NotificationChannel(CHANNEL, tr("Doorbell calls"), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(sound(context), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun permitted(context: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Android 14+ grants full-screen intents only to calling / alarm apps by default: without it the call is a heads-up. */
    fun canFullScreen(context: Context): Boolean =
        Build.VERSION.SDK_INT < 34 || context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    /** Ringing with the app closed: a call notification that rings (insistent) until answered, declined or over. */
    fun showIncoming(context: Context, call: DoorbellCall) {
        if (!permitted(context)) { AppLog.doorbell.error("doorbell: notifications not allowed, the ring is silent"); return }
        createChannel(context)
        val code = call.id.hashCode()
        val screen = PendingIntent.getActivity(context, code, DoorbellActivity.intent(context, null),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val answer = PendingIntent.getActivity(context, code + 1, DoorbellActivity.intent(context, DoorbellActivity.ACTION_ANSWER),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val decline = PendingIntent.getBroadcast(context, code + 2, Intent(context, DoorbellActionReceiver::class.java).setAction(DoorbellActionReceiver.DECLINE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val caller = Person.Builder().setName(call.config.name).setImportant(true).build()
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_homatic)
            .setContentTitle(call.config.name)
            .setContentText(tr("Someone is at the door"))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setSound(sound(context))
            .setContentIntent(screen)
            // A CallStyle notification needs it (the system refuses it otherwise); without the grant (Android 14+) it's a heads-up.
            .setFullScreenIntent(screen, true)
            .setTimeoutAfter(call.config.timeout?.let { it * 1_000L } ?: Doorbell.of(context).center.ringTimeoutMs)
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(caller, decline, answer).setIsVideo(true))
        val n = b.build().apply { flags = flags or Notification.FLAG_INSISTENT }
        if (!canFullScreen(context)) AppLog.doorbell.notice("doorbell: no full-screen permission, ringing as a heads-up")
        try {
            NotificationManagerCompat.from(context).notify(TAG_CALL, code, n)
        } catch (e: SecurityException) {
            AppLog.doorbell.error("doorbell: call notification refused (${e::class.simpleName})")
        } catch (e: IllegalArgumentException) {
            AppLog.doorbell.error("doorbell: call notification refused (${e::class.simpleName})")
        }
    }

    fun cancelIncoming(context: Context, call: DoorbellCall) =
        NotificationManagerCompat.from(context).cancel(TAG_CALL, call.id.hashCode())

    /** Nobody answered: a notification with the camera's picture, like a missed call. */
    suspend fun showMissed(context: Context, call: DoorbellCall) {
        if (!permitted(context)) return
        Notifier.createChannel(context)
        val picture = call.config.camera?.let { camera ->
            runCatching { HAQuickClient.data("api/camera_proxy/$camera", 10L shl 20) }.getOrNull()?.let { bytes ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 1024) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            }
        }
        val b = NotificationCompat.Builder(context, Notifier.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_homatic)
            .setContentTitle(call.config.name)
            .setContentText(tr("Missed doorbell ring"))
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setAutoCancel(true)
            .setGroup("doorbell")
            .setContentIntent(PendingIntent.getActivity(context, call.id.hashCode(), Notifier.appIntent(context, null),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        if (picture != null) b.setLargeIcon(picture).setStyle(NotificationCompat.BigPictureStyle().bigPicture(picture).bigLargeIcon(null as android.graphics.Bitmap?))
        try {
            NotificationManagerCompat.from(context).notify(TAG_MISSED, call.id.hashCode(), b.build())
        } catch (e: SecurityException) {
            AppLog.doorbell.error("doorbell: missed-ring notification refused")
        }
    }
}
