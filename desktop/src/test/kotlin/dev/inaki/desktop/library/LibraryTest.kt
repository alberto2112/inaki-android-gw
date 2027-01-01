package dev.inaki.desktop.library

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.rightClick
import dev.inaki.desktop.AppOnServer
import dev.inaki.desktop.menu.Line
import dev.inaki.desktop.menu.appMenu
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** The files of a server and of a session. */
@OptIn(ExperimentalTestApi::class)
class LibraryTest : AppOnServer() {
    private val png = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(80, 40, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()
    private val menu by lazy { runBlocking { appMenu(mainWindow) } }

    private fun line(name: String) = (listOf(menu.file) + menu.rest).flatMap { it.lines }.filterIsInstance<Line.Does>().single { it.name() == name }
    private fun can(name: String) = compose.runOnIdle { line(name).can() }
    private fun choose(name: String) = compose.runOnIdle { line(name).go() }

    private fun waitUntil(what: String, condition: () -> Boolean) = runCatching { compose.waitUntil(10_000, condition) }
        .getOrElse { throw AssertionError(what, it) }

    private fun isThere(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun waitGone(text: String) = waitUntil("\"$text\" is still there") { !isThere(text) }
    private fun described(name: String) = compose.onNodeWithContentDescription(name)
    private fun waitDescribed(name: String) = waitUntil("no \"$name\"") { compose.onAllNodes(hasContentDescription(name)).fetchSemanticsNodes().isNotEmpty() }

    private fun file(session: String, id: String, name: String, mime: String, role: String = "assistant", at: String = "2026-01-02T10:00:00Z", text: String = "Here is $name") {
        if (mime.startsWith("image/")) server.files[id] = png
        server.write(session, role, text, ""","adjuntos":[{"file_id":"$id","nombre":"$name","mime":"$mime","tamano":2048}]""", at)
    }

    /** Two sessions with files of every kind, and the library of their server open. */
    private fun openLibrary() {
        file("s1", "f1", "sea.png", "image/png")
        file("s1", "f2", "plan.pdf", "application/pdf", role = "user")
        file("s2", "f3", "song.mp3", "audio/mpeg")
        file("s2", "f4", "walk.mp4", "video/mp4")
        openPaired("s1" to server.session("s1", "Trip"), "s2" to server.session("s2", "Garden"))
        waitFor("Trip")
        described("Library").performClick()
        waitFor("plan.pdf")
    }

    private fun lastAsked() = server.requests.last { it.url.encodedPath == "/v1/files" }.url

    @Test
    fun `the files of a server are there by day with where they come from`() {
        openLibrary()
        waitFor("January")
        waitFor("4 files")
        waitDescribed("Photo: sea.png")
        waitDescribed("Video: walk.mp4")
        waitFor("Trip · You · 2 KB")
        waitFor("Garden · Atlas · 2 KB")
        compose.onNodeWithText("Home").assertExists()
        described("Back").performClick()
        waitForButton("New session")
    }

    @Test
    fun `they are filtered by kind, by who sent them, by session and by name, and turned over`() {
        openLibrary()
        click("Documents")
        waitGone("song.mp3")
        waitFor("plan.pdf")
        assertEquals("document", lastAsked().queryParameter("kind"))

        click("From the agent")
        waitFor("No files match these filters")
        click("Remove filters")
        waitFor("song.mp3")

        click("Chat")
        compose.waitUntil { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty() }
        // Behind a question nothing is to change.
        assertFalse(can("Library"))
        click("Garden")
        waitGone("plan.pdf")
        assertEquals("s2", lastAsked().queryParameter("session_id"))
        compose.onNode(isSelected() and hasText("Garden")).performClick()
        click("All chats")
        waitFor("plan.pdf")

        compose.onNode(hasSetTextAction()).performTextInput("PLAN")
        waitGone("song.mp3")
        waitFor("plan.pdf")

        click("Newest first")
        waitFor("Oldest first")
        waitUntil("not turned over") { lastAsked().queryParameter("order") == "oldest" }
    }

    @Test
    fun `a picture is seen large with the others of the library, and leads to its message`() {
        file("s2", "f5", "hill.png", "image/png", role = "user", at = "2026-01-03T10:00:00Z")
        openLibrary()
        waitDescribed("Photo: hill.png")
        described("Photo: hill.png").performClick()
        waitFor("1 / 2")
        waitFor("Sent by you · Garden")
        assertFalse(can("New session"))
        described("Next picture").performClick()
        waitFor("sea.png  ·  2 / 2")
        waitFor("Sent by Atlas · Trip")

        compose.onNode(hasText("Go to the message") and hasAnyAncestor(isDialog())).performClick()
        waitFor("Here is sea.png")
        assertTrue(can("Delete session…"))

        // Back as it was left.
        choose("Library")
        waitFor("plan.pdf")
        assertTrue(compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `it is as it was left when the person comes back from a message`() {
        openLibrary()
        click("Documents")
        waitGone("song.mp3")
        click("Go to the message")
        waitFor("Here is plan.pdf")
        described("Library").performClick()
        waitFor("plan.pdf")
        assertFalse(isThere("song.mp3"))
        compose.onNode(isSelected()).assertExists()
    }

    @Test
    fun `an audio plays here, a file opens or is saved, and a video opens in its app`() {
        server.files["f2"] = "%PDF".toByteArray()
        server.files["f3"] = "sound".toByteArray()
        server.files["f4"] = "video".toByteArray()
        openLibrary()
        described("Play").performClick()
        waitUntil("not playing") { sounds.opened.isNotEmpty() }
        assertEquals("sound", sounds.last.file.readText())
        // The one of its line and the one of the strip over everything.
        waitUntil("does not say it plays") { compose.onAllNodes(hasContentDescription("Pause")).fetchSemanticsNodes().size == 2 }

        described("Video: walk.mp4").performClick()
        waitUntil("not opened") { system.opened.map { it.name } == listOf("walk.mp4") }

        val place = folder.root.resolve("kept.pdf")
        system.place = place
        compose.onNodeWithText("plan.pdf").performMouseInput { rightClick() }
        waitUntil("no menu") { compose.onAllNodes(hasText("Save as…")).fetchSemanticsNodes().size == 3 }
        compose.onAllNodes(hasText("Save as…"))[2].performClick()
        waitFor("Saved plan.pdf.")
        assertEquals("%PDF", place.readText())

        system.broken = true
        compose.onNodeWithText("plan.pdf").performMouseInput { rightClick() }
        waitUntil("no menu") { compose.onAllNodes(hasText("Save as…")).fetchSemanticsNodes().size == 3 }
        compose.onAllNodes(hasText("Save as…"))[2].performClick()
        waitFor("plan.pdf could not be saved.")
    }

    @Test
    fun `the files of a session are only its own, with no session to choose`() {
        file("s1", "f1", "sea.png", "image/png")
        file("s2", "f3", "song.mp3", "audio/mpeg")
        openPaired("s1" to server.session("s1", "Trip"), "s2" to server.session("s2", "Garden"))
        waitFor("Garden")
        click("Garden")
        waitDescribed("Chat files")
        described("Chat files").performClick()
        waitFor("song.mp3")
        assertEquals("s2", lastAsked().queryParameter("session_id"))
        compose.onNodeWithText("Garden").assertExists()
        assertTrue(compose.onAllNodes(hasText("Chat")).fetchSemanticsNodes().isEmpty())

        // From there to the one of the server.
        choose("Library")
        waitDescribed("Photo: sea.png")
        assertFalse(can("Library"))
        choose("Sessions")
        waitFor("Here is song.mp3")
        assertTrue(can("Chat files"))
    }

    @Test
    fun `looking for something looks for files while they are on screen`() {
        openLibrary()
        assertTrue(can("Search by name"))
        choose("Search by name")
        compose.onNode(hasSetTextAction()).assertIsFocused()
        choose("Sessions")
        waitForButton("New session")
        assertTrue(can("Search sessions"))
    }

    @Test
    fun `the older ones come as the end gets near`() {
        server.filesPageSize = 20
        // Heard once the library is open, as it happens by itself on a fast computer: the first page is asked for again.
        server.listeningHeld = CountDownLatch(1)
        (10..69).forEach { file("s1", "p$it", "note $it.txt", "text/plain", at = "2026-01-02T10:00:${it - 10}Z".replace(Regex(":(\\d)Z"), ":0$1Z")) }
        openPaired("s1" to server.session("s1", "Trip"))
        waitFor("Trip")
        described("Library").performClick()
        waitFor("note 69.txt")
        fun asked() = server.requests.filter { it.url.encodedPath == "/v1/files" }.map { it.url.queryParameter("before") }
        fun older() = asked().filterNotNull().distinct()
        compose.waitForIdle()
        assertTrue(older().size < 2, "Without moving: ${asked()}")

        server.listeningHeld!!.countDown()
        waitUntil("the first page was not asked for again") { asked().count { it == null } == 2 }
        compose.waitForIdle()
        assertTrue(older().size < 2, "Without moving, once heard: ${asked()}")
        fun scrollTo(row: Int) = runCatching { compose.onNodeWithTag("library").performScrollToIndex(row) }.isSuccess
        // The first page may come again once further down, and leave only its rows: then the end is scrolled to again.
        listOf(20, 40, 60).forEach { row -> waitUntil("row $row did not come") { scrollTo(row).also { if (!it) scrollTo(row - 20) } } }
        waitFor("note 10.txt")
        assertEquals(listOf("p50", "p30"), older())
    }

    @Test
    fun `what cannot be loaded says so and is tried again`() {
        server.filesRefusal = 500 to "error"
        file("s1", "f2", "plan.pdf", "application/pdf")
        openPaired("s1" to server.session("s1", "Trip"))
        waitFor("Trip")
        described("Library").performClick()
        waitFor("The library could not be loaded.")
        server.filesRefusal = null
        click("Retry")
        waitFor("plan.pdf")
    }

    @Test
    fun `it follows what arrives, and what came during a cut`() {
        openLibrary()
        val now = OffsetDateTime.now().toString()
        server.arrive("s1", "assistant", "One more", ""","adjuntos":[{"file_id":"f8","nombre":"new.txt","mime":"text/plain","tamano":10}]""")
        waitFor("new.txt")

        server.silence()
        file("s1", "f9", "missed.txt", "text/plain", at = now)
        compose.waitForIdle()
        assertFalse(isThere("missed.txt"))
        interrupted.tryEmit(Unit)
        waitFor("missed.txt")
        waitFor("Today")
        assertTrue(isThere("plan.pdf"))
    }

    @Test
    fun `an artifact opens beside the files`() {
        file("s1", "f7", "list.iart", "application/vnd.inaki.artifact+zip")
        openLibrary()
        waitFor("list.iart")
        // The one said first is the last of the list.
        compose.onAllNodes(hasClickAction() and hasText("Open")).onLast().performClick()
        waitDescribed("Close")
        assertTrue(system.opened.isEmpty())
        assertTrue(isThere("plan.pdf"))
    }
}
