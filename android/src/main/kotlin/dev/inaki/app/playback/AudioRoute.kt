package dev.inaki.app.playback

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager

/** Where the phone's sound goes now: what discreet auto-play asks before sounding (audio-autoplay S6). */
interface AudioRoute {
    /** Headphones are connected, wired or Bluetooth. */
    fun headphones(): Boolean

    /** The ringer is in normal mode: neither silent nor on vibrate. */
    fun ringerNormal(): Boolean
}

/**
 * Whether an auto-play may sound (S6): always, unless discreet auto-play is on; then only with
 * headphones connected and the ringer in normal mode, both together.
 */
fun mayAutoPlay(discreet: Boolean, route: AudioRoute): Boolean =
    !discreet || (route.headphones() && route.ringerNormal())

/** [AudioRoute] read from the system's [AudioManager] each time it is asked. */
class AndroidAudioRoute(context: Context) : AudioRoute {
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)

    override fun headphones(): Boolean =
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in HEADPHONES }

    override fun ringerNormal(): Boolean = audio.ringerMode == AudioManager.RINGER_MODE_NORMAL

    private companion object {
        /**
         * Outputs worn by the person. A Bluetooth A2DP device may also be a speaker or a car: Android
         * does not tell them apart, so any of them counts.
         */
        val HEADPHONES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            // Inlined constant: before API 31 no device reports it, so it simply never matches.
            @SuppressLint("InlinedApi") AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
    }
}
