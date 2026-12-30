package dev.inaki.desktop.voice

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import dev.inaki.desktop.AppOnServer
import org.junit.Test
import java.util.concurrent.CountDownLatch
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Voice notes in the conversation, from the button to the server. */
@OptIn(ExperimentalTestApi::class)
class VoiceTest : AppOnServer() {
    private fun openChat() {
        openPaired("s1" to server.session("s1", "Trip"), "s2" to server.session("s2", "Work"))
        waitFor("Trip")
        click("Trip")
        waitForButton("Record a voice note")
    }

    private fun waitUntil(what: String, condition: () -> Boolean) = runCatching { compose.waitUntil(10_000, condition) }
        .getOrElse { throw AssertionError(what, it) }

    private fun shown(description: String) = compose.onAllNodes(hasContentDescription(description)).fetchSemanticsNodes().isNotEmpty()

    private fun waitForButton(description: String) = waitUntil("no \"$description\"") { shown(description) }

    private fun press(description: String) = compose.onNodeWithContentDescription(description).performClick()

    private fun press(key: Key) = compose.onAllNodes(isRoot())[0].performKeyInput { pressKey(key) }

    private fun record(tenths: Int) {
        press("Record a voice note")
        waitForButton("Pause recording")
        microphone.last.hear(tenths)
        waitFor(voiceTime(tenths * 100L))
    }

    private fun waitForNote(count: Int = 1) = waitUntil("not sent") { server.files.size == count }

    @Test
    fun `a note is recorded and sent`() {
        openChat()
        record(5)
        compose.onNodeWithText("Send").assertIsNotEnabled()
        microphone.last.hear(16)
        waitFor("0:02")
        compose.onNodeWithText("Send").assertIsEnabled().performClick()
        waitForNote()
        assertEquals(44 + 21 * VoiceNote.MOMENT_BYTES, server.files.values.single().size)
        waitFor("what was said")
        waitForButton("Record a voice note")
        waitUntil("still listening") { !microphone.inUse }
    }

    @Test
    fun `Enter sends it and Escape throws it away`() {
        openChat()
        record(10)
        press(Key.Escape)
        waitForButton("Record a voice note")
        assertEquals(0, server.files.size)
        record(20)
        press(Key.Enter)
        waitForNote()
        assertEquals(44 + 20 * VoiceNote.MOMENT_BYTES, server.files.values.single().size)
        // Back to writing.
        waitForButton("Record a voice note")
        compose.onAllNodes(hasSetTextAction())[1].assertIsFocused().performTextInput("hi")
        waitUntil("both at once") { !shown("Record a voice note") }
    }

    @Test
    fun `a note waits paused in its conversation`() {
        openChat()
        record(10)
        click("Work")
        waitUntil("still listening") { !microphone.inUse }
        waitForButton("Record a voice note")
        click("Trip")
        waitForButton("Resume recording")
        waitFor("0:01")
        press("Resume recording")
        waitForButton("Pause recording")
        microphone.last.hear(10)
        waitFor("0:02")
        press("Discard voice note")
        waitForButton("Record a voice note")
    }

    @Test
    fun `without permission it leads to the settings`() {
        openChat()
        microphone.trouble = MicrophoneTrouble.NOT_ALLOWED
        press("Record a voice note")
        waitFor("is not allowed to use the microphone")
        click("Open Settings")
        waitUntil("not there") { browser.opened.isNotEmpty() }
        assertTrue(browser.opened.single().endsWith("Privacy_Microphone"))
        waitForButton("Record a voice note")
    }

    @Test
    fun `a note the server refuses comes back to be sent again`() {
        openChat()
        server.refusal = 413 to "adjunto_demasiado_grande"
        record(10)
        press(Key.Enter)
        waitFor("does not take files this large")
        waitForButton("Resume recording")
        server.refusal = null
        press(Key.Enter)
        waitForNote()
        assertEquals(44 + 10 * VoiceNote.MOMENT_BYTES, server.files.values.single().size)
    }

    @Test
    fun `refused notes wait for the one being recorded, also in another conversation`() {
        openChat()
        val answer = CountDownLatch(1).also { server.sendingHeld = it }
        server.refusal = 413 to "adjunto_demasiado_grande"
        for (tenths in listOf(10, 20)) {
            record(tenths)
            press(Key.Enter)
            waitForButton("Record a voice note")
        }
        record(30)
        answer.countDown()
        waitFor("does not take files this large")
        waitUntil("not refused") { compose.onAllNodes(hasText("Voice note")).fetchSemanticsNodes().isEmpty() }
        click("Work")
        waitForButton("Record a voice note")
        click("Trip")
        waitForButton("Resume recording")
        waitFor("0:03")
        press("Discard voice note")
        waitFor("0:01")
        press("Discard voice note")
        waitFor("0:02")
        press("Discard voice note")
        waitForButton("Record a voice note")
    }

    @Test
    fun `a refused note does not take the place of what is being written`() {
        openChat()
        val answer = CountDownLatch(1).also { server.sendingHeld = it }
        server.refusal = 413 to "adjunto_demasiado_grande"
        record(10)
        press(Key.Enter)
        waitForButton("Record a voice note")
        val message = compose.onAllNodes(hasSetTextAction())[1]
        message.performTextInput("hi")
        answer.countDown()
        waitFor("does not take files this large")
        message.assertIsFocused().performTextClearance()
        waitForButton("Resume recording")
        waitFor("0:01")
    }

    @Test
    fun `Enter sends it also after pausing with the mouse`() {
        openChat()
        record(10)
        compose.onNodeWithContentDescription("Pause recording").performMouseInput { click() }
        waitForButton("Resume recording")
        press(Key.Enter)
        waitForNote()
    }

    @Test
    fun `a note that could not be transcribed says so`() {
        openChat()
        server.voiceWarning = "voz_deshabilitada"
        record(10)
        press(Key.Enter)
        waitFor("Atlas does not take voice notes")
    }
}
