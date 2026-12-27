package dev.inaki.app.devicetools

import android.app.Notification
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
                    this, 0, MainActivity.reuseIntent(this),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0
        // A restart by the system has no intent and no visible app: Android refuses the camera there.
        holdsCamera = intent?.getBooleanExtra(EXTRA_CAMERA, false) == true && Build.VERSION.SDK_INT >= 30 &&
            foreground(notification, type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        if (!holdsCamera && !foreground(notification, type)) {
            // Android refused a foreground start from here: background mode simply is not available now.
            stopSelf()
            return START_NOT_STICKY
        }
        // A restart by the system brings the process back with no activity: streams must still run.
        (application as InakiApplication).startStreams()
        return START_STICKY
    }

    override fun onDestroy() {
        holdsCamera = false
        super.onDestroy()
    }

    /** False when Android refuses this start or one of the types. */
    private fun foreground(notification: Notification, type: Int): Boolean = try {
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        true
    } catch (_: RuntimeException) {
        false
    }

    companion object {
        private const val EXTRA_CAMERA = "camera"

        /** Whether the camera works with the app out of sight (capture-tools S6). */
        @Volatile
        var holdsCamera = false
            private set

        private const val CHANNEL = "device_background"
        private const val NOTIFICATION_ID = 6001

        /** [camera]: some agent may take photos. Only holds when started with the app visible. */
        fun start(context: Context, camera: Boolean) =
            ContextCompat.startForegroundService(context, Intent(context, DeviceToolsService::class.java).putExtra(EXTRA_CAMERA, camera))

        fun stop(context: Context) {
            context.stopService(Intent(context, DeviceToolsService::class.java))
        }
    }
}
