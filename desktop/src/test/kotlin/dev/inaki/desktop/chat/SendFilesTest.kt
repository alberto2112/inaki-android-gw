package dev.inaki.desktop.chat

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import dev.inaki.desktop.AppOnServer
import dev.inaki.desktop.files.pastedPicture
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Job

/** Files that go with a message. */
@OptIn(ExperimentalTestApi::class)
class SendFilesTest : AppOnServer() {
    private fun openChat() {
        openPaired("s1" to server.session("s1", "Trip"), "s2" to server.session("s2", "Work"))
        waitFor("Trip")
        click("Trip")
        waitFor("Write to start")
    }

    private fun file(name: String, text: String = "the $name"): File = folder.root.resolve("mine").apply { mkdirs() }.resolve(name).apply { writeText(text) }

    private fun attach(vararg files: File) {
        system.chosen = files.toList()
        press("Attach files")
    }

    private fun gone(name: String) = compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Remove $name")).fetchSemanticsNodes().isEmpty() }

    private fun isAttached(name: String) = compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Remove $name")).fetchSemanticsNodes().isNotEmpty() }

    private fun kept() = folder.root.resolve("outbox").list().orEmpty().size

    @Test
    fun `chosen files go with the text, in one message`() {
        openChat()
        attach(file("report.pdf"), file("notes.txt"))
        isAttached("report.pdf")
        waitFor("PDF · 14 B")
        writing().performTextInput("Look at these")
        click("Send")
        gone("report.pdf")
        gone("notes.txt")
        compose.waitUntil(10_000) { server.files.size == 2 }
        assertEquals(setOf("the report.pdf", "the notes.txt"), server.files.values.map { it.decodeToString() }.toSet())
        waitFor("Look at these")
        assertEquals(1, server.sent.size)
        compose.waitUntil(10_000) { kept() == 0 }
        assertTrue(folder.root.resolve("mine/report.pdf").exists(), "the person's file is not touched")
    }

    @Test
    fun `a file goes without text, and one taken out does not go`() {
        openChat()
        compose.onNodeWithText("Send").assertIsNotEnabled()
        attach(file("a.txt"), file("b.txt"))
        isAttached("a.txt")
        press("Remove a.txt")
        gone("a.txt")
        writing().performKeyInput { pressKey(Key.Enter) }
        compose.waitUntil(10_000) { server.files.isNotEmpty() }
        assertEquals("the b.txt", server.files.values.single().decodeToString())
    }

    @Test
    fun `each session keeps its files, also while looking at the servers`() {
        openChat()
        attach(file("a.txt"))
        isAttached("a.txt")
        click("Work")
        gone("a.txt")
        click("Trip")
        isAttached("a.txt")
        press("Servers")
        gone("a.txt")
        click("See sessions")
        isAttached("a.txt")
    }

    @Test
    fun `what does not fit in a message is left out, and told`() {
        openChat()
        attach(folder.newFolder("photos"), file("0.txt"))
        waitFor("Folders cannot be attached")
        isAttached("0.txt")
        attach(*(0..11).map { file("$it.txt") }.toTypedArray())
        waitFor("A message takes up to 10 files.")
        isAttached("9.txt")
        gone("10.txt")
    }

    @Test
    fun `files too large together are left out`() {
        openChat()
        val large = file("film.mov").also { RandomAccessFile(it, "rw").use { film -> film.setLength(51L * 1024 * 1024) } }
        attach(large, file("a.txt"))
        waitFor("up to 50.0 MB together")
        isAttached("a.txt")
        gone("film.mov")
    }

    @Test
    fun `a message the server refuses comes back with its files`() {
        server.refusal = 413 to "adjunto_demasiado_grande"
        // Until somebody looks: what it says goes away by itself.
        server.sendingHeld = CountDownLatch(1)
        openChat()
        attach(file("a.txt"))
        isAttached("a.txt")
        writing().performTextInput("Here it is")
        click("Send")
        server.sendingHeld!!.countDown()
        waitFor("The server does not take files this large.")
        isAttached("a.txt")
        waitFor("Here it is")
        server.refusal = null
        click("Send")
        compose.waitUntil(10_000) { server.files.isNotEmpty() }
    }

    @Test
    fun `a message refused before the screen is drawn again comes back too`() {
        server.refusal = 413 to "adjunto_demasiado_grande"
        openChat()
        attach(file("a.txt"))
        isAttached("a.txt")
        writing().performTextInput("Here it is")
        compose.waitForIdle()

        compose.mainClock.autoAdvance = false
        click("Send")
        compose.waitUntil(10_000) { server.answered.any { it.endsWith("/messages") } }
        // For the app to hear of it, with the screen as it was.
        Thread.sleep(300)
        compose.mainClock.autoAdvance = true

        isAttached("a.txt")
        waitFor("Here it is")
    }

    @Test
    fun `what was refused comes back with what was being written, and has to fit`() {
        server.refusal = 413 to "adjunto_demasiado_grande"
        server.sendingHeld = CountDownLatch(1)
        openChat()
        attach(*(0..5).map { file("$it.txt") }.toTypedArray())
        isAttached("5.txt")
        writing().performTextInput("The first ones")
        click("Send")
        compose.waitUntil(10_000) { server.sent.size == 1 }
        attach(*(6..11).map { file("$it.txt") }.toTypedArray())
        isAttached("11.txt")
        writing().performTextInput("And the others")
        server.sendingHeld!!.countDown()
        isAttached("0.txt")
        waitFor("The first ones\n\nAnd the others")
        waitFor("The server does not take files this large.")

        server.refusal = null
        click("Send")
        waitFor("A message takes up to 10 files.")
        assertEquals(1, server.sent.size)
        press("Remove 0.txt")
        press("Remove 1.txt")
        click("Send")
        compose.waitUntil(10_000) { server.files.size == 10 }
    }

    @Test
    fun `what is chosen after going to another session waits in its own`() {
        openChat()
        val dialog = Job()
        system.choosing = dialog
        attach(file("a.txt"), folder.newFolder("photos"))
        click("Work")
        waitFor("Write to start the conversation.")
        dialog.complete()
        compose.waitForIdle()
        gone("a.txt")
        click("Trip")
        isAttached("a.txt")
        waitFor("Folders cannot be attached")
    }

    @Test
    fun `a file that is gone when it is sent is told, and nothing goes`() {
        openChat()
        val file = file("a.txt")
        attach(file)
        isAttached("a.txt")
        file.delete()
        click("Send")
        waitFor("one of its files could not be read")
        isAttached("a.txt")
        assertEquals(0, server.sent.size)
        assertEquals(0, kept())
    }

    @Test
    fun `without the server it waits with a copy of its files, also after quitting`() {
        openChat()
        server.down = true
        val file = file("a.txt")
        attach(file)
        isAttached("a.txt")
        writing().performTextInput("Later")
        click("Send")
        waitFor("Pending")
        waitFor("a.txt")
        file.delete()
        restart()
        assertEquals(1, kept())
        server.down = false
        compose.waitUntil(20_000) { server.files.isNotEmpty() }
        assertEquals("the a.txt", server.files.values.single().decodeToString())
        compose.waitUntil(10_000) { kept() == 0 }
    }

    @Test
    fun `what waits is in sight after a long message that was sent`() {
        server.write("s1", "assistant", "Write to start")
        openChat()
        writing().performTextInput((1..60).joinToString("\n") { "line $it" })
        click("Send")
        compose.waitUntil(10_000) { server.sent.size == 1 }
        server.down = true
        waitFor("No connection to Home. What you write")
        attach(file("a.txt"))
        isAttached("a.txt")
        click("Send")
        waitFor("Pending")
        compose.waitForIdle()
        compose.onNodeWithText("Pending", substring = true).assertIsDisplayed()
    }

    @Test
    fun `what another run left behind is deleted at the start`() {
        val left = folder.root.resolve("outbox").apply { mkdirs() }.resolve("left").apply { writeText("x"); setLastModified(1_000) }
        openChat()
        compose.waitUntil(10_000) { !left.exists() }
    }

    @Test
    fun `copied files and pictures are pasted, and text stays text`() {
        openChat()
        val picture = pastedPicture(BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB))
        system.copied = { listOf(file("a.txt"), picture) }
        paste()
        isAttached("a.txt")
        isAttached(picture.name)
        click("Send")
        compose.waitUntil(10_000) { server.files.size == 2 }
        compose.waitUntil(10_000) { !picture.exists() }
        assertTrue(folder.root.resolve("mine/a.txt").exists())

        system.copied = { throw IOException("gone") }
        paste()
        waitFor("That could not be read.")
    }

    @Test
    fun `a pasted picture that is taken out is deleted`() {
        openChat()
        val picture = pastedPicture(BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB))
        system.copied = { listOf(picture) }
        paste()
        isAttached(picture.name)
        press("Remove ${picture.name}")
        gone(picture.name)
        assertFalse(picture.parentFile.exists())
    }

    private fun writing() = compose.onAllNodes(hasSetTextAction())[1]

    private fun paste() = writing().performKeyInput {
        withKeyDown(if (System.getProperty("os.name").startsWith("Mac")) Key.MetaLeft else Key.CtrlLeft) { pressKey(Key.V) }
    }
}
