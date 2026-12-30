package dev.inaki.app.notifications

import android.content.Context
import android.media.RingtoneManager
import androidx.core.net.toUri
import dev.inaki.app.R

/** The name a person knows a sound by: the tone's own title, as the system picker shows it. */
fun soundLabel(context: Context, sound: NotificationSound): String = when (sound) {
    NotificationSound.SystemDefault -> context.getString(R.string.notification_sound_default)
    NotificationSound.Silent -> context.getString(R.string.notification_sound_silent)
    is NotificationSound.Tone -> toneTitle(context, sound.uri) ?: context.getString(R.string.notification_sound_unknown)
}

private fun toneTitle(context: Context, uri: String): String? = try {
    RingtoneManager.getRingtone(context, uri.toUri())?.getTitle(context)?.takeIf { it.isNotBlank() }
} catch (_: RuntimeException) {
    // A tone of an app since removed, or one this app may no longer read.
    null
}
