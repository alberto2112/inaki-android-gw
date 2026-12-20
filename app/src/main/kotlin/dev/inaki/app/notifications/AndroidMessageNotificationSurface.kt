package dev.inaki.app.notifications

import androidx.core.net.toUri
import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.inaki.app.MainActivity
import dev.inaki.app.R
import java.util.concurrent.atomic.AtomicInteger

/**
 * Received messages as notifications: tapping one opens its chat; text hidden on the lock screen.
 * Each notification goes to the channel of its agent's sound, from [sounds].
 */
class AndroidMessageNotificationSurface(
    private val context: Context,
    private val sounds: () -> NotificationSounds = { NotificationSounds() },
) : MessageNotificationSurface {
    private val manager get() = context.getSystemService(NotificationManager::class.java)

    @SuppressLint("MissingPermission")
    override fun show(message: IncomingMessage) {
        val granted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!granted) return
        val channel = ensureChannel(sounds().soundFor(message.serverId, message.agentId))
        val title = message.title?.takeIf { it.isNotBlank() } ?: context.getString(R.string.message_notification_untitled)
        val public = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(context.getString(R.string.message_notification_public))
            .build()
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(message.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message.text))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(openChat(message, title))
            .build()
        val id = message.messageId?.let { (it % Int.MAX_VALUE).toInt() } ?: fallbackId.getAndIncrement()
        NotificationManagerCompat.from(context).notify(tag(message.serverId, message.sessionId), id, notification)
    }

    override fun clear(serverId: String, sessionId: String) {
        val tag = tag(serverId, sessionId)
        manager.activeNotifications.filter { it.tag == tag }.forEach { manager.cancel(it.tag, it.id) }
    }

    private fun openChat(message: IncomingMessage, title: String): PendingIntent =
        openChatIntent(context, message.serverId, message.sessionId, title)

    /**
     * Deletes the sound channels no setting uses any more, so the system settings list only the
     * sounds in use. The `messages` channel of the system default is never deleted.
     */
    fun syncChannels(sounds: NotificationSounds) {
        val keep = sounds.channelsInUse
        manager.notificationChannels
            .filter { it.id.startsWith(NotificationSounds.CHANNEL_PREFIX) && it.id !in keep }
            .forEach { manager.deleteNotificationChannel(it.id) }
    }

    /** The channel of [sound], created the first time it is needed: its sound can never change after. */
    private fun ensureChannel(sound: NotificationSound): String {
        val id = NotificationSounds.channelIdFor(sound)
        // The default channel is created every time so its name follows the app language.
        if (sound != NotificationSound.SystemDefault && manager.getNotificationChannel(id) != null) return id
        val name = when (sound) {
            NotificationSound.SystemDefault -> context.getString(R.string.message_notification_channel)
            else -> context.getString(R.string.message_notification_channel_sound, soundLabel(context, sound))
        }
        val channel = NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH)
        when (sound) {
            NotificationSound.SystemDefault -> Unit
            NotificationSound.Silent -> channel.setSound(null, null)
            is NotificationSound.Tone -> channel.setSound(sound.uri.toUri(), TONE_ATTRIBUTES)
        }
        manager.createNotificationChannel(channel)
        return id
    }

    companion object {
        private val TONE_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        const val ACTION_OPEN_CHAT = "dev.inaki.app.OPEN_CHAT"
        const val EXTRA_SERVER_ID = "server_id"
        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_TITLE = "title"
        private val fallbackId = AtomicInteger(0x7002_0000)

        /** What opens the chat of a session: a tapped message notification, or the audio notification. */
        fun openChatIntent(context: Context, serverId: String, sessionId: String, title: String): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN_CHAT)
                // One PendingIntent per session: the extras of another chat must not replace these.
                .setData("inaki://chat/${Uri.encode(serverId)}/${Uri.encode(sessionId)}".toUri())
                .putExtra(EXTRA_SERVER_ID, serverId)
                .putExtra(EXTRA_SESSION_ID, sessionId)
                .putExtra(EXTRA_TITLE, title)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        private fun tag(serverId: String, sessionId: String) = "message/$serverId/$sessionId"
    }
}

/** The chat a tapped message notification asks to open. */
data class ChatToOpen(val serverId: String, val sessionId: String, val title: String?)

fun chatToOpen(intent: Intent?): ChatToOpen? {
    if (intent?.action != AndroidMessageNotificationSurface.ACTION_OPEN_CHAT) return null
    val serverId = intent.getStringExtra(AndroidMessageNotificationSurface.EXTRA_SERVER_ID) ?: return null
    val sessionId = intent.getStringExtra(AndroidMessageNotificationSurface.EXTRA_SESSION_ID) ?: return null
    return ChatToOpen(serverId, sessionId, intent.getStringExtra(AndroidMessageNotificationSurface.EXTRA_TITLE))
}
