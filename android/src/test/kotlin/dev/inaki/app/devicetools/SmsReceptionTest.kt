package dev.inaki.app.devicetools

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** What the receiver makes of an SMS (listen-sms S11). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SmsReceptionTest {
    @Test
    fun `the parts of a long SMS are one text`() {
        assertEquals("600" to "hola mundo", SmsReceiver.joined(listOf("600" to "hola ", "600" to "mundo")))
        assertEquals(null, SmsReceiver.joined(emptyList()))
        assertEquals(null, SmsReceiver.joined(listOf(null to "hola")))
        assertEquals(null, SmsReceiver.joined(listOf("600" to null)))
    }

    @Test
    fun `a number is the same with and without its country, and a name is never a number`() {
        assertEquals(true, SmsReceiver.sameNumber("+34600111222", "600 111 222"))
        assertEquals(true, SmsReceiver.sameNumber("+34600111222", "0034600111222"))
        assertEquals(false, SmsReceiver.sameNumber("+34600111222", "+34600111223"))
        assertEquals(false, SmsReceiver.sameNumber("+34600111222", "MyBank"))
        assertEquals(false, SmsReceiver.sameNumber("MyBank", "MyBank"))
    }

    @Test
    fun `an ending in common does not make two numbers the same`() {
        assertEquals(true, SmsReceiver.sameNumber("+447700900123", "07700 900-123"))
        assertEquals(true, SmsReceiver.sameNumber("+12025550123", "(202) 555-0123"))
        assertEquals(true, SmsReceiver.sameNumber("1234", "1234"))
        listOf("0123456", "00123456", "123456", "600123456;999", "600123456,1", "+44600123456", "").forEach {
            assertEquals(false, SmsReceiver.sameNumber("+34600123456", it), it)
        }
    }
}
