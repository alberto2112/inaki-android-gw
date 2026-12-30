package dev.inaki.desktop.agents

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.inaki.desktop.AppOnServer
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The page of an agent, its photo and the copies made of it. */
@OptIn(ExperimentalTestApi::class)
class AgentsTest : AppOnServer() {
    private fun waitUntil(what: String, condition: () -> Boolean) = runCatching { compose.waitUntil(10_000, condition) }.getOrElse { throw AssertionError(what, it) }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun waitForGone(text: String) = waitUntil("\"$text\" is still there") { !shows(text) }

    private fun openAgent(role: String = "operator") {
        server.role = role
        server.agents = """[{"id":"atlas","nombre":"Atlas","descripcion":"Knows the maps"},{"id":"nova","nombre":"Nova","descripcion":""}]"""
        openPaired("a" to server.session("a", "Garden"), "in" to server.session("in", null, kind = "bandeja"))
        waitFor("Garden")
        click("Garden")
        compose.onNodeWithContentDescription("Open Atlas").performClick()
        waitFor("Knows the maps")
    }

    private fun picture(name: String): File = folder.root.resolve(name).also { ImageIO.write(BufferedImage(40, 40, BufferedImage.TYPE_INT_RGB), "png", it) }

    private val uploads get() = server.requests.filter { it.method == "PUT" && it.url.encodedPath == "/v1/agents/atlas/avatar" }

    @Test
    fun `an operator gives an agent a photo and takes it away`() {
        openAgent()
        waitFor("On Home")
        waitFor("Color")
        system.picture = picture("face.png")
        waitFor("Choose a photo")
        click("Choose a photo")
        waitFor("Remove photo")
        assertEquals("image/jpeg", uploads.single().headers["Content-Type"])
        // The color is of the initial, which is not seen any more.
        waitForGone("Color")
        assertEquals(1, folder.root.resolve("agent-avatars").walk().count { it.extension == "webp" })

        click("Remove photo")
        waitFor("Color")
        waitForGone("Remove photo")
        assertTrue(server.avatars.isEmpty())
    }

    @Test
    fun `what cannot be a photo is said, and so is what the server refuses`() {
        openAgent()
        system.picture = folder.root.resolve("notes.png").apply { writeText("not a picture") }
        waitFor("Choose a photo")
        click("Choose a photo")
        waitFor("read that image.")
        assertEquals(0, uploads.size)

        system.picture = picture("face.png")
        server.avatarRefusal = 413 to "avatar_demasiado_grande"
        click("Choose a photo")
        waitFor("That image is too large.")
        // Nothing chosen, nothing changed.
        system.picture = null
        click("Choose a photo")
        compose.waitForIdle()
        assertEquals(1, uploads.size)
    }

    @Test
    fun `a dialog that breaks is said, and it can be tried again`() {
        openAgent()
        system.broken = true
        waitFor("Choose a photo")
        click("Choose a photo")
        waitFor("read that image.")

        system.broken = false
        system.picture = picture("face.png")
        click("Choose a photo")
        waitFor("Remove photo")
        assertEquals(1, uploads.size)
    }

    @Test
    fun `the others only choose its color, which is kept`() {
        openAgent(role = "usuario")
        waitFor("Color")
        assertTrue(!shows("Choose a photo") && !shows("Export"))
        compose.onNodeWithContentDescription("Color 7").performClick()
        waitUntil("not chosen") { compose.onAllNodes(isSelected() and hasContentDescription("Color 7")).fetchSemanticsNodes().size == 1 }
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Garden")

        restart()
        press("Servers")
        waitFor("Nova")
        click("Atlas")
        waitUntil("the color was not kept") { compose.onAllNodes(isSelected() and hasContentDescription("Color 7")).fetchSemanticsNodes().size == 1 }
        // Back is where it was opened from.
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Add server")
    }

    @Test
    fun `an operator exports agents, and the inbox where the copy arrives opens`() {
        openAgent()
        waitFor("Export…")
        click("Export…")
        waitFor("sends it to the Inbox of Atlas")
        click("Nova")
        compose.onNodeWithText("Workspace").performScrollTo().performClick()
        compose.onNode(hasText("Export") and hasClickAction()).performScrollTo().performClick()
        waitUntil("nothing was sent") { server.sent.size == 1 }
        val sent = server.sent.single()
        assertEquals("/v1/sessions/in/messages", sent.url.encodedPath)
        assertTrue("/backup export agentes=atlas,nova subagentes extensiones datos workspace" in sent.body!!.utf8(), sent.body!!.utf8())
        waitUntil("the inbox is not open") { compose.onAllNodes(isSelected() and hasText("Inbox", substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `a server that does not know how to export is said`() {
        server.knowsBackup = false
        openAgent()
        waitFor("Export…")
        click("Export…")
        waitFor("sends it to the Inbox of Atlas")
        compose.onNode(hasText("Export") and hasClickAction()).performScrollTo().performClick()
        waitFor("does not know /backup yet")
    }
}
