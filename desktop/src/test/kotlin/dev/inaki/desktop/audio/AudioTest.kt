package dev.inaki.desktop.audio

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import dev.inaki.desktop.AppOnServer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Audios that play in the app, over every screen, one after another or by themselves. */
@OptIn(ExperimentalTestApi::class)
class AudioTest : AppOnServer() {
    private fun audio(id: String, name: String = "$id.mp3") =
        ""","adjuntos":[{"file_id":"$id","nombre":"$name","mime":"audio/mpeg","tamano":2048,"duracion_ms":65000}]"""

    // The list goes from the newest to the oldest, after the player: the last button is the one of the first audio.
    private fun keep(vararg ids: String) = ids.forEach { server.files[it] = it.toByteArray() }

    private fun openChat() {
        openPaired("s1" to server.session("s1", "Trip"), "s2" to server.session("s2", "Work"))
        waitFor("Trip")
        click("Trip")
        waitFor("Listen")
    }

    private fun waitUntil(what: String, condition: () -> Boolean) = runCatching { compose.waitUntil(10_000, condition) }
        .getOrElse { throw AssertionError(what, it) }

    private fun shown(description: String) = compose.onAllNodes(hasContentDescription(description)).fetchSemanticsNodes().size

    /** How many sounds were opened, once there are [count]; the last one is of [file]. */
    private fun waitForSound(count: Int, file: String) {
        waitUntil("no sound $count") { sounds.opened.size == count }
        assertEquals("$file.mp3", sounds.last.file.name)
    }

    private fun choose(option: String) {
        compose.onNodeWithContentDescription("Audio").performClick()
        waitFor(option)
        click(option)
        waitUntil("the menu stays") { compose.onAllNodes(isToggleable()).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun `an audio plays in its message and in the player over every screen`() {
        keep("a1")
        server.write("s1", "assistant", "Listen", audio("a1"))
        openChat()
        waitFor("1:05")
        assertEquals(0, shown("Stop"))
        compose.onNodeWithContentDescription("Play").performClick()
        waitForSound(1, "a1")
        waitUntil("not in both places") { shown("Pause") == 2 && shown("Playback position") == 2 }

        // From the message.
        compose.onAllNodes(hasContentDescription("Playback position")).onLast().performSemanticsAction(SemanticsActions.SetProgress) { it(30_000f) }
        assertEquals(30_000, sounds.last.position)
        waitFor("0:30 / 1:05")
        // From the player.
        compose.onNodeWithContentDescription("Forward 5 seconds").performClick()
        assertEquals(35_000, sounds.last.position)
        compose.onAllNodes(hasContentDescription("Pause")).onFirst().performClick()
        waitUntil("not paused in both") { shown("Play") == 2 }
        assertEquals(SoundState.PAUSED, sounds.last.state.value)

        // Another conversation, and the servers: it is still there.
        compose.onNodeWithText("Work").performClick()
        waitUntil("still in the message") { shown("Play") == 1 }
        click("Servers")
        waitFor("a1.mp3  Trip")
        compose.onNodeWithContentDescription("Play").performClick()
        assertEquals(SoundState.PLAYING, sounds.last.state.value)
        click("a1.mp3  Trip")
        waitFor("Listen")

        compose.onNodeWithContentDescription("Stop").performClick()
        waitUntil("the player stays") { shown("Stop") == 0 && shown("Play") == 1 }
        assertTrue(sounds.last.closed)
    }

    @Test
    fun `the name in the player goes to the message, however far it is`() {
        keep("a1")
        server.write("s1", "assistant", "Listen", audio("a1"))
        openChat()
        compose.onNodeWithContentDescription("Play").performClick()
        waitForSound(1, "a1")
        repeat(60) { server.arrive("s1", "assistant", "Later $it") }
        waitUntil("nothing new") { shown("Go to latest messages") == 1 }
        waitUntil("not at the end") {
            if (shown("Go to latest messages") == 1) compose.onNodeWithContentDescription("Go to latest messages").performClick()
            compose.onAllNodes(hasText("Later 59")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Listen").assertDoesNotExist()
        click("a1.mp3  Trip")
        waitFor("Listen")
        compose.onNodeWithText("Listen").assertIsDisplayed()

        // The same from another conversation, which opens on it.
        click("Work")
        waitFor("Write to start the conversation.")
        click("a1.mp3  Trip")

        waitFor("Listen")
        compose.onNodeWithText("Listen").assertIsDisplayed()
    }

    @Test
    fun `what cannot be played says so`() {
        keep("a1")
        server.write("s1", "assistant", "Listen", audio("a1"))
        openChat()
        sounds.start = { SoundState.FAILED }
        compose.onNodeWithContentDescription("Play").performClick()
        waitFor("The audio could not be played.")
        assertEquals(0, shown("Stop"))
        click("Open")
        waitUntil("not opened") { system.opened.isNotEmpty() }
    }

    @Test
    fun `one that breaks while it plays is told in every screen`() {
        keep("a1")
        server.write("s1", "assistant", "Listen", audio("a1"))
        openChat()
        compose.onNodeWithContentDescription("Play").performClick()
        waitForSound(1, "a1")
        click("Servers")
        sounds.last.state.value = SoundState.FAILED
        waitFor("The audio could not be played.")
    }

    @Test
    fun `without a length from the server it cannot be moved until the player knows it`() {
        compose.setContent { ProgressLine("a1", read = { null }, onSeek = {}, known = 0) }
        compose.onNodeWithContentDescription("Playback position").assertIsNotEnabled()
    }

    @Test
    fun `a voice note plays as such`() {
        keep("a1")
        server.write("s1", "user", "@audio received at file:a1\n@transcription: Listen", audio("a1"))
        openChat()
        compose.onNodeWithContentDescription("Play").performClick()
        waitForSound(1, "a1")
        waitFor("Voice note  Trip")
    }

    @Test
    fun `in cascade the audios of the conversation play one after another`() {
        keep("a1", "a2", "a3")
        server.write("s1", "assistant", "Listen", audio("a1"))
        server.write("s1", "assistant", "More", audio("a2"))
        openChat()
        choose("Play in cascade")
        compose.onAllNodes(hasContentDescription("Play")).onLast().performClick()
        waitForSound(1, "a1")
        waitUntil("the next one is not ready") { "/v1/files/a2" in server.answered }
        compose.onNodeWithContentDescription("Next audio").performClick()
        waitForSound(2, "a2")
        compose.onNodeWithContentDescription("Previous audio").performClick()
        waitForSound(3, "a1")
        sounds.last.end()
        waitForSound(4, "a2")

        // One that arrives meanwhile joins it.
        server.arrive("s1", "assistant", "The last", audio("a3"))
        waitUntil("the new one is not ready") { "/v1/files/a3" in server.answered }
        sounds.last.end()
        waitForSound(5, "a3")
        sounds.last.end()
        waitUntil("the player stays") { shown("Stop") == 0 }
        assertEquals(5, sounds.opened.size)
    }

    @Test
    fun `without the cascade an audio ends alone, and the choice is kept`() {
        keep("a1", "a2")
        server.write("s1", "assistant", "Listen", audio("a1"))
        server.write("s1", "assistant", "More", audio("a2"))
        openChat()
        compose.onAllNodes(hasContentDescription("Play")).onLast().performClick()
        waitForSound(1, "a1")
        assertEquals(0, shown("Next audio"))
        sounds.last.end()
        waitUntil("the player stays") { shown("Stop") == 0 }
        assertEquals(1, sounds.opened.size)

        choose("Play in cascade")
        restart()
        click("Trip")
        waitFor("Listen")
        compose.onNodeWithContentDescription("Audio").performClick()
        waitFor("Play in cascade")
        compose.onNode(isToggleable() and hasText("Play in cascade")).assertIsOn()
        compose.onNode(isToggleable() and hasText("Play audio replies when they arrive")).assertIsOff()
    }

    @Test
    fun `the audio replies of a conversation play by themselves when it is asked`() {
        keep("a1", "a2", "a3", "b1")
        server.write("s1", "assistant", "Listen")
        openChat()
        server.arrive("s1", "assistant", "Not asked yet", audio("a1"))
        waitFor("Not asked yet")
        choose("Play audio replies when they arrive")
        waitFor("Automatic audio replies · 7 min left")
        compose.onNode(hasSetTextAction() and hasText("Message")).performTextInput("Tell me")
        click("Send")

        val now = java.time.Instant.now()
        server.arrive("s2", "assistant", "Another one", audio("b1") + ""","timestamp":"$now"""")
        server.arrive("s1", "assistant", "First", audio("a2") + ""","timestamp":"$now"""")
        waitForSound(1, "a2")
        server.arrive("s1", "assistant", "Second", audio("a3") + ""","timestamp":"$now"""")
        waitUntil("the second is not ready") { "/v1/files/a3" in server.answered }
        assertEquals(1, sounds.opened.size, "it does not cut the one playing")
        sounds.last.end()
        waitForSound(2, "a3")
        sounds.last.end()

        click("Turn off")
        waitUntil("the strip stays") { compose.onAllNodes(hasText("Automatic audio", substring = true)).fetchSemanticsNodes().isEmpty() }
        server.arrive("s1", "assistant", "Quiet", audio("a1") + ""","timestamp":"$now"""")
        waitFor("Quiet")
        assertEquals(2, sounds.opened.size)
    }

    @Test
    fun `nothing plays once the app is closed`() {
        keep("a1")
        server.write("s1", "assistant", "Listen", audio("a1"))
        openChat()
        compose.onNodeWithContentDescription("Play").performClick()
        waitForSound(1, "a1")
        restart()
        assertTrue(sounds.last.closed)
    }
}
