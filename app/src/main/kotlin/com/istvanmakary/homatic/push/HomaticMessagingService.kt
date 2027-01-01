package com.istvanmakary.homatic.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.istvanmakary.homatic.HomaticApp
import com.istvanmakary.homatic.MainActivity
import com.istvanmakary.homatic.R
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.HAQuickClient
import com.istvanmakary.homatic.core.doorbell.DoorbellPush
import com.istvanmakary.homatic.core.push.PushContent
import com.istvanmakary.homatic.doorbell.Doorbell
import com.istvanmakary.homatic.core.tr
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * FCM delivery: the relay sends data-only messages, so this always runs and builds the notification itself – picture
 * (a camera's current frame, or `image`) and buttons – like the iOS Notification Service Extension.
 */
class HomaticMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        val app = applicationContext as HomaticApp
        app.scope.launch { PushManager.of(app).tokenChanged(token) }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        // A doorbell call (the app's own automation, `homatic_call`): rings like a phone call instead of a notification.
        DoorbellPush.call(message.data)?.let { (config, id) ->
            val doorbell = Doorbell.of(this)
            if (!doorbell.enabled) { AppLog.doorbell.notice("doorbell: push ignored, off on this device"); return }
            android.os.Handler(mainLooper).post { doorbell.center.ring(config, id, push = true) }
            return
        }
        val content = PushContent.from(message.data) ?: return
        // Runs on a background thread with ~20 s for high-priority messages: the picture gets at most 8 of them.
        val picture = content.image?.let { image -> runBlocking { withTimeoutOrNull(8_000) { Notifier.picture(image) } } }
        Notifier.show(this, content, picture)
    }
}

object Notifier {
    const val CHANNEL = "home_assistant"
    const val EXTRA_ACTION = "push.action"
    const val EXTRA_CONTENT = "push.content"
    const val EXTRA_TAG = "push.tag"
    const val EXTRA_ID = "push.id"
    const val REPLY_KEY = "push.reply"
    const val EXTRA_LINK = "push.link"

    /** Android's limit for notification buttons. */
    private const val MAX_BUTTONS = 3
    /** Same cap as iOS: nothing bigger is read in. */
    private const val MAX_IMAGE_BYTES = 10L shl 20

    /** `interruption-level` passive: no sound or heads-up. */
    const val CHANNEL_PASSIVE = "home_assistant_passive"
    /** `interruption-level` time-sensitive: loud and heads-up like active, kept apart so the user can tune it. */
    const val CHANNEL_TIME_SENSITIVE = "home_assistant_time_sensitive"

    /** Channel and importance per level (none = active). */
    fun channelFor(level: PushContent.Interruption?): Pair<String, Int> = when (level) {
        PushContent.Interruption.Passive -> CHANNEL_PASSIVE to NotificationManager.IMPORTANCE_LOW
        PushContent.Interruption.TimeSensitive -> CHANNEL_TIME_SENSITIVE to NotificationManager.IMPORTANCE_HIGH
        else -> CHANNEL to NotificationManager.IMPORTANCE_HIGH
    }

    /** Idempotent: creating an existing channel changes nothing (the user's own channel settings stay). */
    fun createChannel(context: Context) {
        val m = context.getSystemService(NotificationManager::class.java)
        val name = tr("Home Assistant")
        for (level in listOf(null, PushContent.Interruption.Passive, PushContent.Interruption.TimeSensitive)) {
            val (id, importance) = channelFor(level)
            val title = when (level) {
                PushContent.Interruption.Passive -> "$name (${tr("Passive")})"
                PushContent.Interruption.TimeSensitive -> "$name (${tr("Time Sensitive")})"
                else -> name
            }
            m.createNotificationChannel(NotificationChannel(id, title, importance))
        }
    }

    fun show(context: Context, content: PushContent, picture: Bitmap?) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 33) return
        createChannel(context)
        val tag = content.tag
        // A tag replaces the earlier notification with the same tag; untagged ones each get their own id.
        val id = if (tag != null) 0 else (System.currentTimeMillis() and 0x7fffffff).toInt()
        val (channel, importance) = channelFor(content.interruption)
        val b = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_homatic)
            .setContentText(content.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.message))
            .setAutoCancel(true)
            .setPriority(if (importance == NotificationManager.IMPORTANCE_LOW) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(openApp(context, content.link, tag, id))
        content.title?.let { b.setContentTitle(it) }
        content.subtitle?.let { b.setSubText(it) }
        content.ttlSeconds?.let { b.setTimeoutAfter(it * 1000L) }
        content.group?.let { b.setGroup(it) }
        if (picture != null) {
            b.setLargeIcon(picture)
            b.setStyle(NotificationCompat.BigPictureStyle().bigPicture(picture).bigLargeIcon(null as Bitmap?).setSummaryText(content.message))
        }
        for (a in content.actions.take(MAX_BUTTONS)) b.addAction(button(context, content, a, tag, id))
        val manager = NotificationManagerCompat.from(context)
        manager.notify(tag, id, b.build())
        // A group needs a summary to stack under (iOS thread-id); it stays silent, the children alert.
        content.group?.let { g ->
            manager.notify(GROUP_PREFIX + g, 0, NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_stat_homatic).setGroup(g).setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN).setAutoCancel(true)
                .setContentIntent(openApp(context, null, GROUP_PREFIX + g, 0)).build())
        }
        AppLog.push.info("notification shown (level ${content.interruption ?: "default"}, ${content.actions.size} buttons, group ${content.group != null})")
    }

    private const val GROUP_PREFIX = "group:"

    private fun button(context: Context, content: PushContent, a: PushContent.Action, tag: String?, id: Int): NotificationCompat.Action {
        val requestCode = (tag ?: id.toString()).hashCode() * 31 + a.id.hashCode()
        // A button with a link fires the event in a non-exported activity, which then opens the app (Android forbids
        // starting an activity from a receiver after a notification tap; MainActivity is exported, so it never takes
        // button data from an intent). A typed reply travels the same way: the activity reads the RemoteInput result.
        val uri = a.uri
        val intent = if (uri != null) PendingIntent.getActivity(context, requestCode,
            Intent(context, PushActionActivity::class.java).putExtras(extras(content, a.id, tag, id)).putExtra(EXTRA_LINK, uri),
            PendingIntent.FLAG_UPDATE_CURRENT or if (a.textInput) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)
        else PendingIntent.getBroadcast(context, requestCode,
            Intent(context, NotificationActionReceiver::class.java).putExtras(extras(content, a.id, tag, id)),
            PendingIntent.FLAG_UPDATE_CURRENT or if (a.textInput) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Action.Builder(null, a.title, intent)
            .setAuthenticationRequired(a.authenticationRequired)
        if (a.textInput) builder.addRemoteInput(RemoteInput.Builder(REPLY_KEY).setLabel(a.title).build())
        return builder.build()
    }

    /** The app, opening `link` (only `homatic://entity/…` does anything there). */
    private fun openApp(context: Context, link: String?, tag: String?, id: Int): PendingIntent =
        PendingIntent.getActivity(context, (tag ?: id.toString()).hashCode() * 31, appIntent(context, link),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun appIntent(context: Context, link: String?): Intent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (link != null && runCatching { Uri.parse(link).scheme }.getOrNull() == "homatic") {
            intent.action = Intent.ACTION_VIEW
            intent.data = Uri.parse(link)
        }
        return intent
    }

    private fun extras(content: PushContent, action: String, tag: String?, id: Int) = Bundle().apply {
        putString(EXTRA_ACTION, action)
        putBundle(EXTRA_CONTENT, Bundle().apply { content.toFcmData().forEach { (k, v) -> putString(k, v) } })
        putString(EXTRA_TAG, tag)
        putInt(EXTRA_ID, id)
    }

    /** The pressed button's notification data back from an intent. */
    fun content(extras: Bundle?): PushContent? {
        val b = extras?.getBundle(EXTRA_CONTENT) ?: return null
        return PushContent.from(b.keySet().associateWith { b.getString(it).orEmpty() })
    }

    fun cancel(context: Context, extras: Bundle?) {
        extras ?: return
        NotificationManagerCompat.from(context).cancel(extras.getString(EXTRA_TAG), extras.getInt(EXTRA_ID))
    }

    /** HA pictures with the token (same local / remote routing as everything else); others without, https only, no cookies. */
    suspend fun picture(image: PushContent.Image): Bitmap? = runCatching {
        val bytes = when (image) {
            is PushContent.Image.Ha -> HAQuickClient.data(image.path, MAX_IMAGE_BYTES)
            is PushContent.Image.External -> external(image.url)
        }
        decode(bytes)
    }.getOrNull()

    private val plain by lazy {
        OkHttpClient.Builder().followRedirects(false).addNetworkInterceptor(com.istvanmakary.homatic.core.LocalCleartextOnly)
            .callTimeout(8, TimeUnit.SECONDS).build()
    }

    private fun external(url: String): ByteArray {
        plain.newCall(Request.Builder().url(url).build()).execute().use { r ->
            require(r.isSuccessful) { "HTTP ${r.code}" }
            val body = r.body
            require(body.contentLength() <= MAX_IMAGE_BYTES) { "too big" }
            val source = body.source()
            require(!source.request(MAX_IMAGE_BYTES + 1)) { "too big" }
            return source.readByteArray()
        }
    }

    /** Scaled down to a notification-sized bitmap (a camera snapshot can be 4K). */
    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 1024) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
