package dev.inaki.app.devicetools

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.inaki.app.InakiApplication
import dev.inaki.app.MainActivity
import dev.inaki.app.R

/**
 * Background mode (S11): while it runs the process stays alive, so the streams that
 * [StreamHost] keeps open (background on) keep serving the agent. It holds no logic of its own.
 */
class DeviceToolsService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.device_service_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(getString(R.string.device_service_title))
            .setContentText(getString(R.string.device_service_text))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (_: RuntimeException) {
            // Android refused a foreground start from here: background mode simply is not available now.
            stopSelf()
            return START_NOT_STICKY
        }
        // A restart by the system brings the process back with no activity: streams must still run.
        (application as InakiApplication).startStreams()
        return START_STICKY
    }

    companion object {
        private const val CHANNEL = "device_background"
        private const val NOTIFICATION_ID = 6001

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, DeviceToolsService::class.java))

        fun stop(context: Context) {
            context.stopService(Intent(context, DeviceToolsService::class.java))
        }
    }
}
