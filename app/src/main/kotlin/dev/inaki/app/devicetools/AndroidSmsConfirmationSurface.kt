package dev.inaki.app.devicetools

import androidx.core.net.toUri
import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.inaki.app.InakiApplication
import dev.inaki.app.MainActivity
import dev.inaki.app.R
import dev.inaki.core.devicetools.SmsConfirmation

/** The confirmation notification (S9): Send / Reject actions, text hidden on the lock screen. */
class AndroidSmsConfirmationSurface(private val context: Context) : SmsNotificationSurface {
    @SuppressLint("MissingPermission")
    override fun show(pending: PendingSms) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        ensureChannel()
        val request = pending.request
        val title = context.getString(R.string.sms_confirm_title)
        val public = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.sms_confirm_public_text))
            .build()
        // Which agent asks (per-agent-device-tools S14), then another operator who asked (operator-sharing S8).
        val body = listOfNotNull(
            request.agent?.let { context.getString(R.string.device_tools_asking_agent, it.name) },
            request.requestedBy?.let { context.getString(R.string.device_tools_requested_by, it.name) },
            context.getString(R.string.sms_confirm_notification_text, request.recipients.joinToString(", "), request.text),
        ).joinToString("\n")
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .addAction(0, context.getString(R.string.sms_confirm_reject), action(pending.id, SmsConfirmation.REJECTED))
            .addAction(
                NotificationCompat.Action.Builder(0, context.getString(R.string.sms_confirm_send), action(pending.id, SmsConfirmation.APPROVED))
                    // From the lock screen the device must be unlocked first: a locked phone cannot approve an SMS.
                    .setAuthenticationRequired(true)
                    .build(),
            )
            .build()
        NotificationManagerCompat.from(context).notify(notificationId(pending.id), notification)
    }

    override fun cancel(id: Long) = NotificationManagerCompat.from(context).cancel(notificationId(id))

    private fun action(id: Long, answer: SmsConfirmation): PendingIntent {
        val intent = Intent(context, SmsConfirmationReceiver::class.java)
            .setAction(SmsConfirmationReceiver.ACTION)
            .setData("inaki://sms-confirmation/$id/${answer.name}".toUri())
            .putExtra(SmsConfirmationReceiver.EXTRA_ID, id)
            .putExtra(SmsConfirmationReceiver.EXTRA_ANSWER, answer.name)
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.sms_confirm_channel), NotificationManager.IMPORTANCE_HIGH),
        )
    }

    companion object {
        private const val CHANNEL = "device_sms_confirmation"
        private const val ID_BASE = 7000

        fun notificationId(id: Long): Int = ID_BASE + (id % 10_000).toInt()
    }
}

/** Answers a confirmation from its notification; the broker dismisses the notification itself. */
class SmsConfirmationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val id = intent.getLongExtra(EXTRA_ID, -1)
        val answer = runCatching { SmsConfirmation.valueOf(intent.getStringExtra(EXTRA_ANSWER).orEmpty()) }.getOrNull() ?: return
        (context.applicationContext as InakiApplication).smsBroker.answer(id, answer)
        // The request may be gone with a process that died: the notification must not linger.
        NotificationManagerCompat.from(context).cancel(AndroidSmsConfirmationSurface.notificationId(id))
    }

    companion object {
        const val ACTION = "dev.inaki.app.SMS_CONFIRMATION"
        const val EXTRA_ID = "id"
        const val EXTRA_ANSWER = "answer"
    }
}
