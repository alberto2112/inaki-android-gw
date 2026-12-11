package dev.inaki.app.data.devicetools.android

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import dev.inaki.app.R
import dev.inaki.core.devicetools.DeviceNotifier
import dev.inaki.core.devicetools.NotifyResult
import java.util.concurrent.atomic.AtomicInteger

/** `notify` tool (S5): posts on its own channel; answers PERMISSION_DENIED when notifications are off (S12). */
class AndroidDeviceNotifier(private val context: Context) : DeviceNotifier {
    override suspend fun notify(title: String, text: String): NotifyResult {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return NotifyResult.PERMISSION_DENIED
        val granted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!granted || !manager.areNotificationsEnabled()) return NotifyResult.PERMISSION_DENIED
        ensureChannel(manager)
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(smallIcon())
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .build()
        manager.notify(nextId.getAndIncrement(), notification)
        return NotifyResult.SHOWN
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.device_tools_channel_name), NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    // The manifest declares no launcher icon, so fall back to a platform glyph.
    private fun smallIcon(): Int = context.applicationInfo.icon.takeIf { it != 0 } ?: android.R.drawable.stat_notify_chat

    companion object {
        const val CHANNEL_ID = "inaki_tools"
        private val nextId = AtomicInteger(0x7001_0000)
    }
}
