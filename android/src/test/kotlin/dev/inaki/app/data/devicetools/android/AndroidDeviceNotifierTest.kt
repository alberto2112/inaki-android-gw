package dev.inaki.app.data.devicetools.android

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.devicetools.NotifyResult
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** S5 notify, S12 permission_denied. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidDeviceNotifierTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @Test
    fun `posts a notification with title and text on its own channel`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        assertEquals(NotifyResult.SHOWN, AndroidDeviceNotifier(app).notify("Hola", "Cuerpo del aviso"))

        val posted = shadowOf(manager).allNotifications.single()
        assertEquals("Hola", posted.extras.getString("android.title"))
        assertEquals("Cuerpo del aviso", posted.extras.getCharSequence("android.text").toString())
        assertEquals(AndroidDeviceNotifier.CHANNEL_ID, posted.channelId)
        assertEquals("Inaki tools", manager.getNotificationChannel(AndroidDeviceNotifier.CHANNEL_ID).name.toString())
    }

    @Test
    fun `answers permission_denied and posts nothing without the notification permission`() = runBlocking {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

        assertEquals(NotifyResult.PERMISSION_DENIED, AndroidDeviceNotifier(app).notify("a", "b"))
        assertEquals(0, shadowOf(manager).allNotifications.size)
    }

    @Test
    fun `answers permission_denied when notifications are blocked for the app`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(false)

        assertEquals(NotifyResult.PERMISSION_DENIED, AndroidDeviceNotifier(app).notify("a", "b"))
        assertEquals(0, shadowOf(manager).allNotifications.size)
    }
}
