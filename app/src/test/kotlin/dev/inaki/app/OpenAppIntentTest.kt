package dev.inaki.app

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.devicetools.DeviceToolsService
import dev.inaki.app.notifications.AndroidMessageNotificationSurface
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** Tapping a notification reuses the open app: it never stacks a second copy of it for Back to undo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OpenAppIntentTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val reuse = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP

    @Test
    fun `the background mode notification reuses the open app`() {
        val service = Robolectric.buildService(DeviceToolsService::class.java).create().startCommand(0, 1).get()
        val notification = shadowOf(service).lastForegroundNotification
        assertEquals(reuse, shadowOf(notification.contentIntent).savedIntent.flags and reuse)
    }

    @Test
    fun `a message notification reuses the open app`() {
        val intent = AndroidMessageNotificationSurface.openChatIntent(context, "s", "c", "title")
        assertEquals(reuse, shadowOf(intent).savedIntent.flags and reuse)
    }
}
