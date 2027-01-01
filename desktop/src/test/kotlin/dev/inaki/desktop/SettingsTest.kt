package dev.inaki.desktop

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.rightClick
import dev.inaki.desktop.tools.platformOf
import dev.inaki.desktop.menu.appMenu
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/** What is chosen of the app, and what it changes. */
@OptIn(ExperimentalTestApi::class)
class SettingsTest : AppOnServer() {
    private val settings by lazy { runBlocking { appMenu(mainWindow) }.settings }

    private fun waitUntil(what: String, condition: () -> Boolean) = runCatching { compose.waitUntil(10_000, condition) }.getOrElse { throw AssertionError(what, it) }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun waitForGone(text: String) = waitUntil("\"$text\" is still there") { !shows(text) }

    private fun waitChosen(text: String) = waitUntil("\"$text\" is not chosen") {
        compose.onAllNodes(isSelected() and hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun back() = press("Back")

    private fun openSettings() {
        press("Settings")
        waitFor("By agent")
    }

    private fun openTwoAgents() {
        server.agents = """[{"id":"atlas","nombre":"Atlas","descripcion":""},{"id":"nova","nombre":"Nova","descripcion":""}]"""
        openPaired(
            "a" to server.session("a", "Garden", updated = "2026-01-03T10:00:00Z"),
            "b" to server.session("b", "Trip", unread = 2).replace("\"agent_id\":\"atlas\"", "\"agent_id\":\"nova\""),
        )
        waitFor("Garden")
    }

    private fun left(tab: String) = compose.onNode(hasText(tab) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)).fetchSemanticsNode().boundsInRoot.left

    private fun waitSaid(name: String) = waitUntil("the server was not told \"$name\"") { server.announced?.get("name")?.jsonPrimitive?.content == name }

    @Test
    fun `this computer is given a name, the servers know it, and without one it has its own`() {
        openPaired()
        waitSaid("Mac")
        // No commands here: it says what it is all the same.
        assertEquals(platformOf(System.getProperty("os.name")), server.announced!!.getValue("platform").jsonPrimitive.content)
        assertEquals(0, server.announced!!.getValue("tools").jsonArray.size)
        openSettings()

        click("Change name")
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("Studio")
        click("Save")
        waitSaid("Studio")
        waitFor("Studio")

        restart()
        waitSaid("Studio")
        openSettings()
        waitFor("Studio")
        click("Change name")
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("")
        waitFor("It will be called “Mac”.")
        click("Save")
        waitSaid("Mac")
    }

    @Test
    fun `grouped by agent there is a tab for each, in the order the person gives them`() {
        openTwoAgents()
        openSettings()
        waitChosen("Ungrouped")
        click("By agent")
        waitChosen("By agent")
        back()
        waitFor("Garden")
        waitForGone("Trip")
        waitForGone("Persistent")
        click("Nova")
        waitFor("Trip")
        waitForGone("Garden")
        // One in the other tab, as a notification brings it.
        mainWindow.show(serverId to "a")
        waitChosen("Garden")

        assertTrue(left("Atlas") < left("Nova"))
        compose.onNodeWithText("Nova").performMouseInput { rightClick() }
        waitFor("Move left")
        assertFalse(shows("Move right"))
        click("Move left")
        waitUntil("it did not move") { left("Nova") < left("Atlas") }

        waitForKeptOrder("nova", "atlas")
        restart()
        waitFor("Trip")
        assertTrue(left("Nova") < left("Atlas"))
        waitForGone("Garden")
    }

    @Test
    fun `the tabs are in one line that moves, and the chosen one is in sight`() {
        val agents = List(9) { "agent$it" to "Helper number $it" }
        server.agents = agents.joinToString(",", "[", "]") { (id, name) -> """{"id":"$id","nombre":"$name","descripcion":""}""" }
        openPaired(*Array(9) { "s$it" to server.session("s$it", "Session $it").replace("\"agent_id\":\"atlas\"", "\"agent_id\":\"agent$it\"") })
        openSettings()
        click("By agent")
        waitChosen("By agent")
        back()
        waitFor("Helper number 8")
        fun tab(i: Int) = compose.onNode(hasText("Helper number $i") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
        assertEquals(1, agents.indices.map { tab(it).fetchSemanticsNode().positionInRoot.y }.distinct().size)
        tab(0).assertIsDisplayed()
        tab(8).assertIsNotDisplayed()

        // As a notification brings it.
        mainWindow.show(serverId to "s8")
        waitUntil("the chosen tab is out of sight") { runCatching { tab(8).assertIsDisplayed() }.isSuccess }
        tab(0).assertIsNotDisplayed()

        compose.onNodeWithTag("tabs").performMouseInput {
            moveTo(center)
            scroll(-1_000f, ScrollWheel.Horizontal)
        }
        waitUntil("they do not move") { runCatching { tab(0).assertIsDisplayed() }.isSuccess }
    }

    @Test
    fun `a session asked for before the list has it is in sight when it comes`() {
        server.agents = """[{"id":"atlas","nombre":"Atlas","descripcion":""},{"id":"nova","nombre":"Nova","descripcion":""}]"""
        openPaired("a" to server.session("a", "Garden"))
        openSettings()
        click("By agent")
        waitChosen("By agent")
        back()
        waitFor("Garden")

        mainWindow.show(serverId to "b")
        compose.waitForIdle()
        server.sessions["b"] = server.session("b", "Trip").replace("\"agent_id\":\"atlas\"", "\"agent_id\":\"nova\"")
        server.say("session.created", """{"session":${server.sessions["b"]}}""")

        waitForGone("Garden")
        assertTrue(shows("Trip"))
    }

    @Test
    fun `a session can show the last thing that was said in it`() {
        server.write("a", "user", "Water the plants")
        server.write("a", "assistant", "They are fine")
        openPaired("a" to server.session("a", "Garden"))
        waitFor("Garden")
        click("Garden")
        waitFor("They are fine")
        assertFalse(shows("Atlas: They are fine"))
        openSettings()
        compose.onNode(isToggleable() and hasText("Show the last message", substring = true)).performClick()
        back()
        waitFor("Atlas: They are fine")
    }

    @Test
    fun `the downloaded files are deleted after asking, and their limit is kept`() {
        val picture = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(60, 60, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()
        server.files["f1"] = picture
        server.write("a", "assistant", "Here it is", ""","adjuntos":[{"file_id":"f1","nombre":"sea.png","mime":"image/png","tamano":2048}]""")
        openPaired("a" to server.session("a", "Garden"))
        waitFor("Garden")
        press("Library")
        waitUntil("no picture") { compose.onAllNodes(hasContentDescription("Photo: sea.png")).fetchSemanticsNodes().isNotEmpty() }
        fun kept() = folder.root.resolve("cache/media").walk().count { it.isFile }
        waitUntil("it was not kept") { kept() == 1 }
        back()
        waitFor("Garden")
        openSettings()
        waitFor("of 2 GB in use")
        compose.onNodeWithText("Clear cache").performScrollTo().performClick()
        waitFor("Clear the media cache?")
        click("Cancel")
        assertEquals(1, kept())
        compose.onNodeWithText("Clear cache").performScrollTo().performClick()
        click("Clear")
        waitUntil("it is still there") { kept() == 0 }
        compose.onNodeWithText("5 GB").performScrollTo().performClick()
        waitFor("of 5 GB in use")

        restart()
        waitFor("Garden")
        openSettings()
        waitFor("of 5 GB in use")
    }

    @Test
    fun `the menu opens them before there is a server, and they close where they were opened`() {
        open()
        waitFor("Add server")
        assertTrue(compose.runOnIdle { settings.can() })
        compose.runOnIdle { settings.go() }
        waitFor("By agent")
        assertFalse(compose.runOnIdle { settings.can() })
        back()
        waitFor("Add server")
    }

    @Test
    fun `the menu does not open them over a question`() {
        openPaired("a" to server.session("a", "Garden"))
        waitFor("Garden")
        click("Garden")
        waitForButton("Rename")
        assertTrue(compose.runOnIdle { settings.can() })
        press("Rename")
        waitFor("Rename session")
        assertFalse(compose.runOnIdle { settings.can() })
        click("Cancel")
        waitUntil("they cannot be opened") { compose.runOnIdle { settings.can() } }
    }
}
