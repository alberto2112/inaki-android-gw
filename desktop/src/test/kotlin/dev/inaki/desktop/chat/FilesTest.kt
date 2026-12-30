package dev.inaki.desktop.chat

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.input.key.Key
import dev.inaki.desktop.AppOnServer
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What came with the messages: pictures and other files. */
@OptIn(ExperimentalTestApi::class)
class FilesTest : AppOnServer() {
    private val png = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(80, 40, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()

    private fun attached(vararg files: Triple<String, String, String>) = files.joinToString(prefix = ""","adjuntos":[""", postfix = "]") { (id, name, mime) ->
        """{"file_id":"$id","nombre":"$name","mime":"$mime","tamano":2500000}"""
    }

    private fun openChat() {
        openPaired("s1" to server.session("s1", "Trip"))
        waitFor("Trip")
        click("Trip")
        waitFor("Look at this")
    }

    private fun asked(id: String) = server.requests.count { it.url.encodedPath == "/v1/files/$id" }

    private fun waitUntil(what: String, condition: () -> Boolean) = runCatching { compose.waitUntil(10_000, condition) }
        .getOrElse { throw AssertionError(what, it) }

    private fun picture(name: String) = compose.onNodeWithContentDescription(name)

    private fun loaded() = waitUntil("still loading") {
        compose.onAllNodes(SemanticsMatcher("loading") { it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null }).fetchSemanticsNodes().isEmpty()
    }

    @Test
    fun `the pictures of a message are looked at large, one after another`() {
        server.files += mapOf("f1" to png, "f2" to png)
        server.write("s1", "assistant", "Look at this", attached(Triple("f1", "sea.png", "image/png"), Triple("f2", "hill.png", "image/png")))
        openChat()
        loaded()
        picture("sea.png").performClick()
        compose.waitUntil { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty() }
        waitFor("1 / 2")
        compose.onNode(isDialog()).performKeyInput { pressKey(Key.DirectionRight) }
        waitFor("2 / 2")
        compose.onNode(isDialog()).performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithContentDescription("Previous picture").performClick()
        waitFor("1 / 2")
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitUntil { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        picture("hill.png").performClick()
        waitFor("2 / 2")
        compose.onNode(isDialog()).performKeyInput { pressKey(Key.Escape) }
        compose.waitUntil { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        assertEquals(1, asked("f1"), "the copy on this computer is used after the first time")
    }

    @Test
    fun `a picture that could not be fetched is tried again`() {
        server.write("s1", "user", "Look at this", attached(Triple("f1", "sea.png", "image/png")))
        openChat()
        waitFor("Could not load sea.png.")
        server.files["f1"] = png
        click("Retry")
        loaded()
        waitUntil("no picture") { compose.onAllNodes(hasContentDescription("sea.png")).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText("Could not load", substring = true)).fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
    }

    @Test
    fun `what says to be a picture and cannot be drawn is a file like any other`() {
        server.files["f1"] = "not a picture".toByteArray()
        server.write("s1", "assistant", "Look at this", attached(Triple("f1", "sea.png", "image/png")))
        openChat()
        waitFor("PNG · 2.4 MB")
        compose.onNode(hasText("Open")).assertExists()
    }

    @Test
    fun `a picture that is here stays as it is when the connection comes and goes`() {
        server.files["f1"] = png
        server.write("s1", "user", "Look at this", attached(Triple("f1", "sea.png", "image/png")))
        openChat()
        loaded()
        server.down = true
        waitFor("No connection to Home. What you write")
        loaded()
        server.down = false
        compose.waitUntil(20_000) { compose.onAllNodes(hasText("No connection", substring = true)).fetchSemanticsNodes().isEmpty() }
        loaded()
        assertEquals(1, asked("f1"))
    }

    @Test
    fun `a picture that could not be fetched comes when the connection is back`() {
        server.write("s1", "user", "Look at this", attached(Triple("f1", "sea.png", "image/png")))
        openChat()
        waitFor("Could not load sea.png.")
        server.down = true
        waitFor("No connection to Home. What you write")
        server.files["f1"] = png
        server.down = false
        compose.waitUntil(20_000) { compose.onAllNodes(hasText("Could not load", substring = true)).fetchSemanticsNodes().isEmpty() }
        loaded()
        waitUntil("no picture") { compose.onAllNodes(hasContentDescription("sea.png")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `a picture too large to be drawn is a file like any other`() {
        val huge = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(12_000, 12_000, BufferedImage.TYPE_BYTE_BINARY), "png", it) }
        server.files["f1"] = huge.toByteArray()
        server.write("s1", "assistant", "Look at this", attached(Triple("f1", "map.png", "image/png")))
        openChat()
        waitFor("PNG · 2.4 MB")
    }

    @Test
    fun `the same picture in two messages is one in the viewer`() {
        server.files += mapOf("f1" to png, "f2" to png)
        server.write("s1", "assistant", "This one", attached(Triple("f1", "sea.png", "image/png")))
        server.write("s1", "assistant", "And this", attached(Triple("f2", "hill.png", "image/png")))
        server.write("s1", "assistant", "Look at this", attached(Triple("f1", "sea.png", "image/png")))
        openChat()
        loaded()
        picture("hill.png").performClick()
        waitFor("2 / 2")
        compose.onNodeWithContentDescription("Previous picture").performClick()
        waitFor("1 / 2")
        compose.onNodeWithContentDescription("Next picture").performClick()
        waitFor("2 / 2")
    }

    @Test
    fun `a file opens with the app of the system`() {
        server.files["f1"] = "the report".toByteArray()
        server.write("s1", "assistant", "Look at this", attached(Triple("f1", "report.pdf", "application/pdf")))
        openChat()
        waitFor("PDF · 2.4 MB")
        assertEquals(0, asked("f1"), "nothing is downloaded until it is asked for")
        click("Open")
        waitUntil("not opened") { system.opened.isNotEmpty() }
        assertEquals("report.pdf", system.opened.single().name)
        assertEquals("the report", system.opened.single().readText())

        system.hasApp = false
        click("Open")
        waitFor("No app can open report.pdf.")
        assertEquals(1, asked("f1"))
    }

    @Test
    fun `a file is saved where the person says`() {
        server.files["f1"] = "the report".toByteArray()
        server.write("s1", "assistant", "Look at this", attached(Triple("f1", "report.pdf", "application/pdf")))
        openChat()
        click("Save as…")
        waitUntil("not asked") { system.asked.isNotEmpty() }
        assertEquals(0, asked("f1"), "the dialog was cancelled")

        val place = folder.root.resolve("mine.pdf")
        system.place = place
        click("Save as…")
        waitFor("Saved report.pdf.")
        assertEquals("the report", place.readText())
        assertEquals(listOf("report.pdf", "report.pdf"), system.asked)
    }

    @Test
    fun `a dialog that breaks is told, to save and to attach`() {
        server.write("s1", "assistant", "Look at this", attached(Triple("f1", "report.pdf", "application/pdf")))
        openChat()
        system.broken = true
        click("Save as…")
        waitFor("report.pdf could not be saved.")

        press("Attach files")
        waitFor("That could not be read.")
    }

    @Test
    fun `a file that is gone from the server is told`() {
        server.write("s1", "assistant", "Look at this", attached(Triple("f1", "report.pdf", "application/pdf")))
        openChat()
        click("Open")
        waitFor("Could not load report.pdf.")
        assertTrue(system.opened.isEmpty())
    }
}
