package dev.inaki.app.ui.notifications

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import dev.inaki.app.notifications.NotificationSound

/** The system's notification tone picker, with "Default" and "Silent"; null when cancelled. */
class PickNotificationSound : ActivityResultContract<NotificationSound, NotificationSound?>() {
    override fun createIntent(context: Context, input: NotificationSound): Intent {
        val existing: Uri? = when (input) {
            NotificationSound.SystemDefault -> Settings.System.DEFAULT_NOTIFICATION_URI
            NotificationSound.Silent -> null
            is NotificationSound.Tone -> input.uri.toUri()
        }
        return Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, Settings.System.DEFAULT_NOTIFICATION_URI)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, existing)
    }

    override fun parseResult(resultCode: Int, intent: Intent?): NotificationSound? {
        if (resultCode != Activity.RESULT_OK || intent == null) return null
        val picked = IntentCompat.getParcelableExtra(intent, RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        return NotificationSound.fromPicked(picked?.toString(), Settings.System.DEFAULT_NOTIFICATION_URI.toString())
    }
}

/** Opens the picker on [current]; [onPicked] gets the new sound, never called when cancelled. */
@Composable
fun rememberSoundPicker(onPicked: (NotificationSound) -> Unit): (current: NotificationSound) -> Unit {
    val launcher = rememberLauncherForActivityResult(PickNotificationSound()) { picked -> picked?.let(onPicked) }
    return { current -> launcher.launch(current) }
}
