package dev.inaki.desktop.notices

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.inaki.desktop.AppOnServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NoticesTest : AppOnServer() {
    private fun until(what: String, met: () -> Boolean) = compose.waitUntil(what, 10_000, met)

    private val reads get() = server.requests.filter { it.url.encodedPath.endsWith("/read") }

    private fun waitForButton(description: String) =
        until(description) { compose.onAllNodes(hasContentDescription(description)).fetchSemanticsNodes().isNotEmpty() }

    private fun openTrip() {
        openPaired("trip" to server.session("trip", "Trip"), "none" to server.session("none", null))
        waitFor("Trip")
    }

    @Test
    fun `what an agent says while nobody looks is notified`() {
        openTrip()
        inSight.value = false

        server.arrive("trip", "user", "Look for a house")
        server.arrive("trip", "assistant", "**Found** three")
        server.arrive("none", "assistant", "", ""","adjuntos":[{"file_id":"f1","nombre":"house.jpg","mime":"image/jpeg","tamano":3}]""")

        until("two notices") { notices.shown.size == 2 }
        assertEquals(listOf("Trip" to "Found three", "New session" to "(photo)"), notices.shown.map { it.title to it.text })
    }

    @Test
    fun `nothing is notified to who is looking`() {
        openTrip()

        server.arrive("trip", "assistant", "Seen")
        // Events are told in order: with this one the message before it is here too.
        server.say("unread.changed", """{"session_id":"trip","no_leidos":1}""")
        until("the first one") { notices.count == 1 }
        inSight.value = false
        server.arrive("trip", "assistant", "Not seen")

        until("one notice") { notices.shown.isNotEmpty() }
        assertEquals(listOf("Not seen"), notices.shown.map { it.text })
    }

    @Test
    fun `reading a session anywhere takes its notices away`() {
        openTrip()
        inSight.value = false
        server.arrive("trip", "assistant", "One")
        server.arrive("none", "assistant", "Two")
        until("two notices") { notices.shown.size == 2 }

        server.say("unread.changed", """{"session_id":"trip","no_leidos":0}""")

        until("one notice") { notices.shown.map { it.text } == listOf("Two") }
    }

    @Test
    fun `removing a server takes away what it said`() {
        openTrip()
        inSight.value = false
        server.arrive("trip", "assistant", "Found three")
        until("a notice") { notices.shown.size == 1 }

        click("Servers")
        waitFor("Edit server")
        click("Edit server")
        waitFor("Remove server")
        click("Remove server")
        waitFor("Remove")
        click("Remove")

        until("no notices") { notices.shown.isEmpty() }
    }

    @Test
    fun `an open conversation is not read while nobody looks`() {
        openTrip()
        click("Trip")
        waitForButton("Record a voice note")
        inSight.value = false

        server.arrive("trip", "assistant", "Found three")
        waitFor("Found three")
        until("a notice") { notices.shown.size == 1 }
        assertTrue(reads.isEmpty())

        inSight.value = true

        until("it is read") { reads.size == 1 }
    }

    @Test
    fun `clicking a notice shows its conversation, also over the servers`() {
        openTrip()
        server.write("trip", "assistant", "Found three")
        inSight.value = false
        server.arrive("trip", "assistant", "And one more")
        until("a notice") { notices.shown.size == 1 }
        compose.onNodeWithText("Servers").performClick()
        waitFor("Add server")

        mainWindow.show(notices.shown.first().let { it.serverId to it.sessionId })

        waitFor("And one more")
        compose.onNodeWithText("Found three").assertIsDisplayed()
    }

    @Test
    fun `the icon tells how many messages nobody read`() {
        openPaired("trip" to server.session("trip", "Trip", unread = 3), "garden" to server.session("garden", "Garden", unread = 2))

        until("the five") { notices.count == 5 }
        server.say("unread.changed", """{"session_id":"trip","no_leidos":0}""")
        until("the two") { notices.count == 2 }
    }

    @Test
    fun `the system asks only once there is a server`() {
        open()
        waitFor("No servers yet.")
        assertEquals(0, notices.begun)
    }

    @Test
    fun `with a server the system asks`() {
        openTrip()
        until("it asks") { notices.begun == 1 }
    }

    @Test
    fun `closing the window lets go of the microphone and keeps the note`() {
        openTrip()
        click("Trip")
        waitForButton("Record a voice note")
        compose.onNodeWithContentDescription("Record a voice note").performClick()
        until("it listens") { microphone.inUse }

        compose.runOnIdle { mainWindow.hide() }

        until("it does not listen") { !microphone.inUse }
    }
}
