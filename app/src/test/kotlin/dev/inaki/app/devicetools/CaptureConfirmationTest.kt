package dev.inaki.app.devicetools

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.devicetools.CallAgent
import dev.inaki.core.devicetools.CameraSide
import dev.inaki.core.devicetools.CaptureConfirmationRequest
import dev.inaki.core.devicetools.ListenSmsConfirmationRequest
import dev.inaki.core.devicetools.SmsConfirmationRequest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The notification that asks for a capture (capture-tools S4), and the SMS one as it was (S9). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CaptureConfirmationTest {
    private val app = ApplicationProvider.getApplicationContext<Application>().also {
        shadowOf(it).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun shown(pending: PendingConfirmation): Notification {
        AndroidConfirmationSurface(app).show(pending)
        return shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.last()
    }

    private fun Notification.text(key: String) = extras.getCharSequence(key).toString()

    @Test
    fun `a photo names the agent and the camera`() {
        val shown = shown(PendingConfirmation(1, CaptureConfirmationRequest(CameraSide.FRONT, null, agent = CallAgent("dev", "Dev"))))

        assertEquals("Inaki wants to take a photo", shown.text(Notification.EXTRA_TITLE))
        assertEquals("Agent: Dev\nWith the front camera", shown.text(Notification.EXTRA_BIG_TEXT))
        assertEquals(listOf("Reject", "Allow"), shown.actions.map { it.title.toString() })
        assertEquals(true, shown.actions.last().isAuthenticationRequired)
    }

    @Test
    fun `a screenshot says what it captures`() {
        val shown = shown(PendingConfirmation(2, CaptureConfirmationRequest(null, null)))

        assertEquals("Inaki wants to take a screenshot", shown.text(Notification.EXTRA_TITLE))
        assertEquals("It will capture whatever is on the screen.", shown.text(Notification.EXTRA_BIG_TEXT))
    }

    @Test
    fun `an sms still shows who gets it and the text`() {
        val shown = shown(PendingConfirmation(3, SmsConfirmationRequest(listOf("611"), emptyList(), "hola", null)))

        assertEquals("Inaki wants to send an SMS", shown.text(Notification.EXTRA_TITLE))
        assertEquals("To 611: hola", shown.text(Notification.EXTRA_BIG_TEXT))
        assertEquals("device_sms_confirmation", shown.channelId)
        assertEquals(listOf("Reject", "Send"), shown.actions.map { it.title.toString() })
    }

    @Test
    fun `listening to SMS says who, for how long and why`() {
        val request = ListenSmsConfirmationRequest("600", "Isabelle", "dinner", 504, null, agent = CallAgent("dev", "Dev"))
        val shown = shown(PendingConfirmation(4, request))

        assertEquals("Inaki wants to listen to SMS", shown.text(Notification.EXTRA_TITLE))
        assertEquals("Agent: Dev\nIsabelle (600), for 21 days: dinner", shown.text(Notification.EXTRA_BIG_TEXT))
        assertEquals(listOf("Reject", "Allow"), shown.actions.map { it.title.toString() })
        assertEquals("30 hours", app.resources.listenDuration(30))
    }
}
