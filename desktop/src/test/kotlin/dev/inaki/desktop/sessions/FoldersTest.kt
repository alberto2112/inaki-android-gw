package dev.inaki.desktop.sessions

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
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
    fun `the search ignores folders and says which one each result is in`() {
        openThree()
        fileInNew("Garden", "Home things")
        click("Home things")

        compose.onNodeWithText("Search sessions").performTextInput("gar")

        waitFor("In Home things · Atlas")
        assertEquals(0, count("Home things"))
        assertEquals(0, count("Trip"))

        compose.onNodeWithText("Search sessions").performTextReplacement("")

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
        compose.onNodeWithContentDescription("Move to folder").performClick()
        waitFor("Create and move")
        compose.onNodeWithText("Name").performTextInput("Kitchen")
        click("Create and move")

        waitFor("Kitchen")
        waitFor("1 session")
    }
}
