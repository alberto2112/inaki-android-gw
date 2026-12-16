package dev.inaki.app.playback

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** audio-autoplay S6: discreet auto-play sounds only with headphones connected and the ringer in normal mode. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidAudioRouteTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val route = AndroidAudioRoute(context)

    private fun outputs(vararg types: Int) =
        shadowOf(audio).setOutputDevices(types.map { AudioDeviceInfoBuilder.newBuilder().setType(it).build() })

    @Test
    fun `wired and bluetooth headphones count as headphones, the phone's speaker does not`() {
        outputs(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        assertFalse(route.headphones())

        listOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
        ).forEach { type ->
            outputs(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, type)
            assertTrue(route.headphones(), "type $type")
        }
    }

    @Test
    fun `only the normal ringer mode counts as not silenced`() {
        audio.ringerMode = AudioManager.RINGER_MODE_NORMAL
        assertTrue(route.ringerNormal())
        audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
        assertFalse(route.ringerNormal())
        audio.ringerMode = AudioManager.RINGER_MODE_SILENT
        assertFalse(route.ringerNormal())
    }
}
