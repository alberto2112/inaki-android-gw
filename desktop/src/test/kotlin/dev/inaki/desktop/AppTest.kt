package dev.inaki.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class AppTest : AppOnServer() {
    private fun fill(code: String) {
        open()
        waitFor("No servers yet.")
        click("Add server")
        compose.onNodeWithText("Alias").performTextInput("Home")
        compose.onNodeWithText("URL").performTextInput(server.url)
        compose.onNodeWithText("Port (optional)").performTextInput(server.port.toString())
        compose.onNodeWithText("Registration token or QR text").performTextInput(code)
        click("Save and pair")
        waitFor("Check the server’s fingerprint")
    }

    @Test
    fun `a server with its own certificate is paired once its fingerprint is confirmed`() {
        fill("ABCD-EFGH")
        assertEquals(0, server.pairings.size)

        click("It matches")

        waitFor("Connected")
        compose.onNodeWithText("Marta · usuario").assertIsDisplayed()
        compose.onNodeWithText("Atlas").assertIsDisplayed()
    }

    @Test
    fun `a fingerprint that does not match sends nothing`() {
        fill("ABCD-EFGH")

        click("It doesn’t match")

        waitFor("Pairing cancelled")
        assertEquals(0, server.pairings.size)
    }

    @Test
    fun `a rejected token says so`() {
        fill("WRONG")

        click("It matches")

        waitFor("The server rejected the token")
    }

    @Test
    fun `a denied key is explained and can be tried again`() {
        secrets.refusing = true
        open()
        waitFor("Iñaki needs its key")

        secrets.refusing = false
        click("Try again")

        waitFor("No servers yet.")
    }

    @Test
    fun `data that cannot be opened is explained`() {
        folder.root.resolve("inaki.db").writeText("this is not a database".repeat(1000))
        open()

        waitFor("Iñaki could not open its data")
    }

    @Test
    fun `it starts on the sessions, the inbox first`() {
        openPaired(
            "old" to server.session("old", "Garden", updated = "2026-01-02T10:00:00Z"),
            "new" to server.session("new", "Trip", unread = 3, updated = "2026-01-03T10:00:00Z"),
            "in" to server.session("in", null, kind = "bandeja", updated = "2026-01-01T10:00:00Z"),
        )

        waitFor("Garden")
        val top = listOf("Inbox", "Trip", "Garden").map { compose.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(top.sorted(), top)
        compose.onNodeWithText("3").assertIsDisplayed()
    }

    @Test
    fun `what happens on the server shows up without asking`() {
        openPaired("s1" to server.session("s1", "Garden"))
        waitFor("Garden")

        // Said until it is seen: the list asked for at the start may arrive after the first one.
        compose.waitUntil(10_000) {
            server.say("session.updated", """{"session":${server.session("s1", "Orchard", unread = 2)}}""")
            compose.onAllNodes(hasText("Orchard")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("2").assertIsDisplayed()
    }

    @Test
    fun `a new session is opened, and can be renamed`() {
        openPaired()
        waitFor("No sessions yet.")
        click("New session")
        waitFor("Write to start the conversation.")

        press("Rename")
        waitFor("Rename session")
        compose.onNodeWithText("Title").performTextInput("Trip")
        click("Save")

        waitFor("Trip")
        assertEquals(1, server.requests.count { it.method == "PATCH" })
    }

    @Test
    fun `opening a session marks it read, and marking it unread leaves it`() {
        openPaired("s1" to server.session("s1", "Garden", unread = 1))
        waitFor("Garden")
        click("Garden")
        waitForButton("Mark as unread")
        compose.waitUntil(10_000) { server.requests.any { it.url.encodedPath == "/v1/sessions/s1/unread" && "false" in it.body!!.utf8() } }

        press("Mark as unread")

        waitFor("Choose a session.")
        compose.waitUntil(10_000) { server.requests.any { it.url.encodedPath == "/v1/sessions/s1/unread" && "true" in it.body!!.utf8() } }
    }

    @Test
    fun `the search narrows the list and keeps what is open`() {
        openPaired("a" to server.session("a", "Garden"), "b" to server.session("b", "Trip"))
        waitFor("Garden")
        click("Garden")

        compose.onNodeWithText("Search sessions").performTextInput("tri")

        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Garden")).fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("Trip").assertIsDisplayed()
    }

    @Test
    fun `the servers are one click away, and back`() {
        openPaired("s1" to server.session("s1", "Garden"))
        waitFor("Garden")

        press("Servers")
        waitFor("Add server")
        click("See sessions")

        waitFor("Garden")
    }
}
