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
import dev.inaki.core.devicetools.CaptureConfirmationRequest
import dev.inaki.core.devicetools.CommandConfirmationRequest
import dev.inaki.core.devicetools.Confirmation
import dev.inaki.core.devicetools.DeviceConfirmationRequest
import dev.inaki.core.devicetools.ListenSmsConfirmationRequest
import dev.inaki.core.devicetools.ScreenConfirmationRequest
import dev.inaki.core.devicetools.SmsConfirmationRequest

/** The confirmation notification (S9, capture-tools S4): Allow / Reject actions, text hidden on the lock screen. */
class AndroidConfirmationSurface(private val context: Context) : ConfirmationNotificationSurface {
    @SuppressLint("MissingPermission")
    override fun show(pending: PendingConfirmation) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val request = pending.request
        val channel = ensureChannel(request)
        val icon = if (request is CaptureConfirmationRequest) android.R.drawable.ic_menu_camera else android.R.drawable.ic_dialog_email
        val title = context.getString(request.titleRes)
        val public = NotificationCompat.Builder(context, channel)
            .setSmallIcon(icon)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.sms_confirm_public_text))
            .build()
        // Which agent asks (per-agent-device-tools S14), then another operator who asked (operator-sharing S8).
        val body = listOfNotNull(
            request.agent?.let { context.getString(R.string.device_tools_asking_agent, it.name) },
            request.requestedBy?.let { context.getString(R.string.device_tools_requested_by, it.name) },
            when (request) {
                is SmsConfirmationRequest ->
                    context.getString(R.string.sms_confirm_notification_text, request.recipients.joinToString(", "), request.text)
                is CaptureConfirmationRequest -> context.getString(request.detailRes)
                is ListenSmsConfirmationRequest -> context.getString(
                    R.string.sms_listen_confirm_text, request.who, context.resources.listenDuration(request.hours), request.purpose,
                )
                is CommandConfirmationRequest, is ScreenConfirmationRequest -> notOnAPhone()
            },
        ).joinToString("\n")
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(icon)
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
                    context, 0, MainActivity.reuseIntent(context),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .addAction(0, context.getString(R.string.sms_confirm_reject), action(pending.id, Confirmation.REJECTED))
            .addAction(
                NotificationCompat.Action.Builder(0, context.getString(request.allowRes), action(pending.id, Confirmation.APPROVED))
                    // From the lock screen the device must be unlocked first: a locked phone cannot approve anything.
                    .setAuthenticationRequired(true)
                    .build(),
            )
            .build()
        NotificationManagerCompat.from(context).notify(notificationId(pending.id), notification)
    }

    override fun cancel(id: Long) = NotificationManagerCompat.from(context).cancel(notificationId(id))

    private fun action(id: Long, answer: Confirmation): PendingIntent {
        val intent = Intent(context, ConfirmationReceiver::class.java)
            .setAction(ConfirmationReceiver.ACTION)
            .setData("inaki://sms-confirmation/$id/${answer.name}".toUri())
            .putExtra(ConfirmationReceiver.EXTRA_ID, id)
            .putExtra(ConfirmationReceiver.EXTRA_ANSWER, answer.name)
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun ensureChannel(request: DeviceConfirmationRequest): String {
        val (id, name) = when (request) {
            is SmsConfirmationRequest, is ListenSmsConfirmationRequest -> SMS_CHANNEL to R.string.sms_confirm_channel
            is CaptureConfirmationRequest -> CAPTURE_CHANNEL to R.string.capture_confirm_channel
            is CommandConfirmationRequest, is ScreenConfirmationRequest -> notOnAPhone()
        }
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(id, context.getString(name), NotificationManager.IMPORTANCE_HIGH))
        return id
    }

    companion object {
        private const val SMS_CHANNEL = "device_sms_confirmation"
        private const val CAPTURE_CHANNEL = "device_capture_confirmation"
        private const val ID_BASE = 7000

        fun notificationId(id: Long): Int = ID_BASE + (id % 10_000).toInt()
    }
}

/** Answers a confirmation from its notification; the broker dismisses the notification itself. */
class ConfirmationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val id = intent.getLongExtra(EXTRA_ID, -1)
        val answer = runCatching { Confirmation.valueOf(intent.getStringExtra(EXTRA_ANSWER).orEmpty()) }.getOrNull() ?: return
        (context.applicationContext as InakiApplication).confirmations.answer(id, answer)
        // The request may be gone with a process that died: the notification must not linger.
        NotificationManagerCompat.from(context).cancel(AndroidConfirmationSurface.notificationId(id))
    }

    companion object {
        const val ACTION = "dev.inaki.app.SMS_CONFIRMATION"
        const val EXTRA_ID = "id"
        const val EXTRA_ANSWER = "answer"
    }
}
