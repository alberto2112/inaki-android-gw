package dev.inaki.app.data.devicetools.android

import android.Manifest
import android.app.Activity
import android.app.Application
import android.os.Looper
import android.telephony.SmsManager
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.devicetools.SmsSendResult
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** S5 send_sms, S12 permission. Real carrier results are not reproducible here; the sent reports are driven by hand. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidSmsSenderTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    private val sms = SmsManager.getDefault()
    private val longText = "a".repeat(400)

    private fun sender(timeoutMs: Long = 5_000) = AndroidSmsSender(app, timeoutMs, { sms }, { _, text -> text.chunked(153) })

    private fun receiversRegistered() = shadowOf(app).registeredReceivers.size

    /** Runs the send and, once the SmsManager got the message, reports its parts with [code] (all, or only index [only]). */
    private fun sendReporting(number: String, text: String, code: Int?, only: Int? = null, timeoutMs: Long = 5_000): SmsSendResult =
        runBlocking {
            // SmsManager.getDefault() is shared across tests: wait for a send newer than the one already recorded.
            val previous = shadowOf(sms).lastSentMultipartTextMessageParams
            val result = async { sender(timeoutMs).send(number, text) }
            if (code != null) {
                val shadow = shadowOf(sms)
                var tries = 0
                while (shadow.lastSentMultipartTextMessageParams === previous && tries++ < 200) delay(10)
                val intents = shadow.lastSentMultipartTextMessageParams!!.sentIntents
                intents.forEachIndexed { i, pi -> if (only == null || only == i) pi.send(app, code, null) }
                shadowOf(Looper.getMainLooper()).idle()
            }
            result.await()
        }

    @Test
    fun `without SEND_SMS the answer is permission denied and nothing is sent`() {
        shadowOf(app).denyPermissions(Manifest.permission.SEND_SMS)
        val previous = shadowOf(sms).lastSentMultipartTextMessageParams
        assertEquals(SmsSendResult.PERMISSION_DENIED, sendReporting("600111222", "hola", code = null))
        assertTrue(previous === shadowOf(sms).lastSentMultipartTextMessageParams, "nothing new was sent")
    }

    @Test
    fun `a short text is sent as one part to the right number and reports sent`() {
        shadowOf(app).grantPermissions(Manifest.permission.SEND_SMS)
        val before = receiversRegistered()

        assertEquals(SmsSendResult.SENT, sendReporting("600111222", "hola", Activity.RESULT_OK))

        val sent = shadowOf(sms).lastSentMultipartTextMessageParams!!
        assertEquals("600111222", sent.destinationAddress)
        assertEquals(listOf("hola"), sent.parts)
        assertEquals(before, receiversRegistered())
    }

    @Test
    fun `a long text goes in several parts with one sent intent each and needs all of them`() {
        shadowOf(app).grantPermissions(Manifest.permission.SEND_SMS)

        assertEquals(SmsSendResult.SENT, sendReporting("600111222", longText, Activity.RESULT_OK))

        val sent = shadowOf(sms).lastSentMultipartTextMessageParams!!
        assertTrue(sent.parts.size > 1)
        assertEquals(sent.parts.size, sent.sentIntents.size)
        assertEquals(longText, sent.parts.joinToString(""))
    }

    @Test
    fun `one failed part fails the whole send and the receiver is unregistered`() {
        shadowOf(app).grantPermissions(Manifest.permission.SEND_SMS)
        val before = receiversRegistered()

        val result = sendReporting("600111222", longText, SmsManager.RESULT_ERROR_GENERIC_FAILURE, only = 0)

        assertEquals(SmsSendResult.FAILED, result)
        assertEquals(before, receiversRegistered())
    }

    @Test
    fun `no sent report within the timeout fails the send and the receiver is unregistered`() {
        shadowOf(app).grantPermissions(Manifest.permission.SEND_SMS)
        val before = receiversRegistered()

        assertEquals(SmsSendResult.FAILED, sendReporting("600111222", "hola", code = null, timeoutMs = 150))

        assertEquals(before, receiversRegistered())
    }
}
