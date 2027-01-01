package dev.inaki.desktop.sessions

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.rightClick
import dev.inaki.desktop.AppOnServer
import kotlin.test.Test
import kotlin.test.assertEquals

/** The folders of the sessions list, only on this computer. */
@OptIn(ExperimentalTestApi::class)
class FoldersTest : AppOnServer() {
    private fun count(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size

    private fun waitForCount(text: String, count: Int) = compose.waitUntil("$count of \"$text\"", 10_000) { count(text) == count }

    private fun top(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().positionInRoot.y

    /** Chooses one of the options a right click on [text] gives. */
    private fun choose(text: String, option: String) {
        compose.onNodeWithText(text).performMouseInput { rightClick() }
        waitFor(option)
        click(option)
    }

    /** Files a session that is not open in a folder that does not exist yet; [first] of them all, or not. */
    private fun fileInNew(session: String, folder: String, first: Boolean = true) {
        choose(session, "Move to folder")
        if (!first) {
            waitFor("New folder")
            click("New folder")
        }
        waitFor("Create and move")
        compose.onNodeWithText("Name").performTextInput(folder)
        click("Create and move")
        waitFor(folder)
        waitForCount("Create and move", 0)
    }

    private fun openThree() {
        openPaired(
            "in" to server.session("in", null, kind = "bandeja", updated = "2026-01-01T10:00:00Z"),
            "a" to server.session("a", "Garden", unread = 2, updated = "2026-01-02T10:00:00Z"),
            "b" to server.session("b", "Trip", unread = 3, updated = "2026-01-03T10:00:00Z"),
            "c" to server.session("c", "Recipes", updated = "2026-01-04T10:00:00Z"),
        )
        waitFor("Garden")
    }

    @Test
    fun `a folder goes between the inbox and the rest, and adds up its unread messages folded or not`() {
        openThree()
        fileInNew("Garden", "Home things")
        choose("Trip", "Move to folder")
        waitForCount("Home things", 2)
        compose.onAllNodes(hasText("Home things"))[1].performClick()
        waitFor("2 sessions")

        val order = listOf("Inbox", "Home things", "Trip", "Garden", "Recipes").map(::top)
        assertEquals(order.sorted(), order)
        compose.onNodeWithText("5").assertIsDisplayed()

        click("Home things")

        waitForCount("Garden", 0)
        compose.onNodeWithText("5").assertIsDisplayed()
    }

    @Test
    fun `a session in a folder opens, and stays open with its folder folded`() {
        openThree()
        fileInNew("Recipes", "Home things")

        click("Recipes")
        waitFor("Write to start the conversation.")
        click("Home things")

        compose.waitForIdle()
        compose.onNodeWithText("Write to start the conversation.").assertIsDisplayed()
    }

    @Test
    fun `folders, what they hold and their fold are there after opening the app again`() {
        openThree()
        fileInNew("Recipes", "Home things")
        click("Home things")
        waitForCount("1 session", 0)

        restart()

        waitFor("Home things")
        assertEquals(0, count("1 session"))
        click("Home things")
        waitFor("1 session")
        compose.onNodeWithText("Recipes").assertIsDisplayed()
    }

    @Test
    fun `the folders with nothing unread are hidden, also after opening the app again, and come back`() {
        openThree()
        fileInNew("Recipes", "Kitchen")
        fileInNew("Garden", "Home things", first = false)

        click("Hide read folders")

        waitFor("1 more folder")
        assertEquals(0, count("Kitchen"))
        assertEquals(0, count("Recipes"))
        compose.onNodeWithText("Home things").assertIsDisplayed()
        compose.onNodeWithContentDescription("2 unread messages").assertIsDisplayed()

        restart()

        waitFor("1 more folder")
        assertEquals(0, count("Kitchen"))
        click("1 more folder")
        waitFor("Kitchen")
        compose.onNodeWithText("Hide read folders").assertIsDisplayed()
    }

    @Test
    fun `the search ignores folders and says which one each result is in`() {
        openThree()
        fileInNew("Garden", "Home things")
        click("Home things")

        press("Search sessions")
        compose.onNodeWithContentDescription("Search sessions").performTextInput("gar")

        waitFor("In Home things · Atlas")
        assertEquals(0, count("Home things"))
        assertEquals(0, count("Trip"))

        compose.onNodeWithContentDescription("Search sessions").performTextReplacement("")

        waitForCount("Home things", 1)
        waitForCount("Trip", 1)
    }

    @Test
    fun `a session is taken out of its folder, and the empty folder stays`() {
        openThree()
        fileInNew("Garden", "Home things")

        choose("Garden", "Move to folder")
        waitFor("Take out of the folder")
        click("Take out of the folder")

        waitFor("empty")
        waitForCount("Garden", 1)
        assertEquals(true, top("Garden") > top("Home things"))
    }

    @Test
    fun `a folder is renamed and moved up`() {
        openThree()
        fileInNew("Garden", "Below")
        fileInNew("Trip", "Above", first = false)
        assertEquals(true, top("Above") < top("Below"))

        choose("Below", "Move up")
        compose.waitUntil(10_000) { top("Below") < top("Above") }

        choose("Below", "Rename folder")
        waitFor("Save")
        compose.onNodeWithText("Name").performTextReplacement("Plants")
        click("Save")

        waitForCount("Plants", 1)
        assertEquals(0, count("Below"))
    }

    /** folder-sync S3. */
    @Test
    fun `two folders cannot have the same name, and a new one with it is the one there is`() {
        openThree()
        fileInNew("Garden", "Home things")
        fileInNew("Trip", "Away", first = false)

        choose("Away", "Rename folder")
        waitFor("Save")
        compose.onNodeWithText("Name").performTextReplacement(" Home things ")
        waitFor("There is already a folder with this name.")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        click("Cancel")
        waitForCount("Save", 0)

        choose("Recipes", "Move to folder")
        waitFor("New folder")
        click("New folder")
        waitFor("Create and move")
        compose.onNodeWithText("Name").performTextInput("Home things")
        waitFor("There is already a folder with this name: it goes into that one.")
        click("Create and move")
        waitForCount("Create and move", 0)
        assertEquals(1, count("Home things"))
    }

    @Test
    fun `deleting a folder asks first and keeps its sessions`() {
        openThree()
        fileInNew("Garden", "Home things")

        choose("Home things", "Delete folder")
        waitFor("Delete “Home things”?")
        click("Delete folder")

        waitForCount("Home things", 0)
        compose.onNodeWithText("Garden").assertIsDisplayed()
        assertEquals(0, server.requests.count { it.method == "DELETE" })
    }

    @Test
    fun `an open session is filed from its own header, but the inbox is not`() {
        openThree()
        click("Inbox")
        waitFor("Write to start the conversation.")
        assertEquals(0, compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Move to folder")).fetchSemanticsNodes().size)

        click("Recipes")
        compose.waitUntil(10_000) { count("Recipes") == 2 }
        press("Move to folder")
        waitFor("Create and move")
        compose.onNodeWithText("Name").performTextInput("Kitchen")
        click("Create and move")

        waitFor("Kitchen")
        waitFor("1 session")
    }

    private fun middle(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.center

    /** Presses the mouse on [text] and takes it to [to], without letting go. */
    private fun drag(text: String, to: Offset) {
        val from = middle(text)
        compose.onRoot().performMouseInput {
            moveTo(from)
            press()
            moveTo(from + Offset(0f, 20f))
            moveTo(to)
        }
        compose.waitForIdle()
    }

    private fun drop() {
        compose.onRoot().performMouseInput { release() }
        compose.waitForIdle()
    }

    @Test
    fun `a session dragged to a folder goes in, even with the folder folded`() {
        openThree()
        fileInNew("Garden", "Home things")
        click("Home things")
        waitForCount("1 session", 0)

        drag("Recipes", middle("Home things"))
        drop()

        waitForCount("Recipes", 0)
        click("Home things")
        waitFor("2 sessions")
        compose.onNodeWithText("Recipes").assertIsDisplayed()
    }

    @Test
    fun `a session dropped on one that is in a folder goes to that folder`() {
        openThree()
        fileInNew("Garden", "Home things")

        drag("Recipes", middle("Garden"))
        drop()

        waitFor("2 sessions")
    }

    @Test
    fun `a session is dragged from one folder to another`() {
        openThree()
        fileInNew("Garden", "Below")
        fileInNew("Trip", "Above", first = false)

        drag("Trip", middle("Below"))
        drop()

        waitFor("2 sessions")
        waitFor("empty")
        assertEquals(true, top("Trip") > top("Below"))
    }

    @Test
    fun `a session dragged to the conversations leaves its folder`() {
        openThree()
        fileInNew("Garden", "Home things")

        drag("Garden", middle("Recipes"))
        drop()

        waitFor("empty")
        compose.onNodeWithText("Garden").assertIsDisplayed()
    }

    @Test
    fun `with every session in a folder there is still somewhere to take one out`() {
        openPaired("a" to server.session("a", "Garden", updated = "2026-01-02T10:00:00Z"))
        waitFor("Garden")
        fileInNew("Garden", "Home things")
        assertEquals(0, count("Conversations"))

        drag("Garden", middle("Garden") + Offset(0f, 30f))
        waitForCount("Conversations", 1)
        val outside = middle("Conversations")
        compose.onRoot().performMouseInput { moveTo(outside) }
        drop()

        waitFor("empty")
    }

    @Test
    fun `an ephemeral is dragged into a folder and back out like any other session`() {
        openPaired("a" to server.session("a", "Garden"))
        waitFor("Garden")
        listOf("News", "Weather").forEachIndexed { sent, title ->
            press("New ephemeral session")
            waitFor("Ephemeral message")
            compose.onNodeWithText("Ephemeral message").performTextInput(title)
            click("Send")
            compose.waitUntil("\"$title\" was not sent", 10_000) { server.turns.size == sent + 1 }
            server.answerTurn(title, "Here it is", title = title)
            waitFor(title)
        }
        // With another one open, their names are only in the list.
        click("Persistent")
        click("Garden")
        waitFor("Write to start the conversation.")
        click("Ephemeral")
        waitForCount("Weather", 1)
        fileInNew("News", "Doubts")

        drag("Weather", middle("Doubts"))
        drop()
        waitFor("2 sessions")

        drag("Weather", middle("Weather") + Offset(0f, 30f))
        waitForCount("Conversations", 1)
        val outside = middle("Conversations")
        compose.onRoot().performMouseInput { moveTo(outside) }
        drop()

        waitFor("1 session")
        assertEquals(true, top("Weather") > top("Conversations"))
    }

    @Test
    fun `the inbox is not dragged, and a session let go outside the list stays where it was`() {
        openThree()
        fileInNew("Garden", "Home things")

        drag("Inbox", middle("Home things"))
        drop()
        drag("Garden", Offset(middle("Garden").x, 5f))
        drop()

        waitFor("1 session")
        assertEquals(0, count("empty"))
    }

    @Test
    fun `a click that shakes a little still opens the session`() {
        openThree()
        fileInNew("Garden", "Home things")
        val from = middle("Recipes")

        compose.onRoot().performMouseInput {
            moveTo(from)
            press()
            moveTo(from + Offset(2f, 2f))
            release()
        }

        waitFor("Write to start the conversation.")
    }

    @Test
    fun `dragging to the edge scrolls to a folder that is out of sight`() {
        openPaired(*(10..49).map { "s$it" to server.session("s$it", "Session $it", updated = "2026-01-02T10:$it:00Z") }.toTypedArray())
        waitFor("Session 49")
        fileInNew("Session 49", "Home things")
        val list = middle("Session 48")
        compose.onRoot().performMouseInput {
            moveTo(list)
            repeat(30) { scroll(10f) }
        }
        waitForCount("Home things", 0)
        waitFor("Session 10")

        drag("Session 10", Offset(list.x, top("Session 10")))
        val edge = compose.onNodeWithContentDescription("Search sessions").fetchSemanticsNode().boundsInRoot.bottom + 20f
        compose.onRoot().performMouseInput { moveTo(Offset(list.x, edge)) }
        waitForCount("Home things", 1)
        compose.waitForIdle()
        val folder = middle("Home things")
        compose.onRoot().performMouseInput { moveTo(folder) }
        drop()

        waitFor("2 sessions")
    }
}
