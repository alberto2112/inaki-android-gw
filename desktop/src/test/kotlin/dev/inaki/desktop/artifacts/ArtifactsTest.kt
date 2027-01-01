package dev.inaki.desktop.artifacts

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.dragAndDrop
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.geometry.Offset
import dev.inaki.desktop.AppOnServer
import java.io.ByteArrayOutputStream
import java.net.CookieManager
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Artifacts beside the chat. */
@OptIn(ExperimentalTestApi::class)
class ArtifactsTest : AppOnServer() {
    private fun packed(vararg files: Pair<String, String>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
            }
        }
    }.toByteArray()

    private fun artifact(id: String, name: String = "list.iart", text: String = "Here it is", session: String = "s1") = server.write(
        session, "assistant", text,
        ""","adjuntos":[{"file_id":"$id","nombre":"$name","mime":"application/vnd.inaki.artifact+zip","tamano":2048}]""",
    )

    private fun openChat() {
        openPaired("s1" to server.session("s1", "Trip"), "s2" to server.session("s2", "Work"))
        waitFor("Trip")
        click("Trip")
        waitFor("Here it is")
    }

    /** What a page at [url] is given, following it like a web view. */
    private fun read(url: String) =
        HttpClient.newBuilder().cookieHandler(CookieManager()).followRedirects(HttpClient.Redirect.ALWAYS).build()
            .send(HttpRequest.newBuilder(URI(url)).build(), HttpResponse.BodyHandlers.ofString()).body()

    private fun page(count: Int = 1): String {
        compose.waitUntil(10_000) { pages.shown.size == count }
        return pages.shown.last()
    }

    private fun waitUntil(condition: () -> Boolean) = compose.waitUntil(10_000, condition)

    @Test
    fun `an artifact opens beside the chat, which goes on, and closing it ends its page`() {
        server.files["f1"] = packed("index.html" to "<h1>My list</h1>")
        artifact("f1")
        openChat()
        waitFor("Artifact · 2 KB")
        click("Open")

        val url = page()
        assertEquals("<h1>My list</h1>", read(url))
        assertTrue(system.opened.isEmpty())
        compose.onNodeWithText("Here it is").assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Message")).performTextInput("Thanks")
        compose.onNodeWithText("Send").assertIsEnabled()

        press("Close")
        compose.onNodeWithTag("page").assertDoesNotExist()
        assertFailsWith<java.io.IOException> { read(url) }
    }

    @Test
    fun `reloading starts the page again`() {
        server.files["f1"] = packed("index.html" to "x")
        artifact("f1")
        openChat()
        click("Open")
        val first = page()
        press("Reload")
        assertEquals(first, page(2))
        assertEquals("x", read(first))
    }

    private fun openArtifact() {
        server.files["f1"] = packed("index.html" to "x")
        artifact("f1")
        openChat()
        click("Open")
        page()
        compose.onNodeWithTag("page").assertIsDisplayed()
    }

    @Test
    fun `a page over the window steps aside for a dialog, as it was, and lets it have the keyboard`() {
        pageLayer.isOver = true
        openArtifact()
        val size = compose.onNodeWithTag("page").fetchSemanticsNode().size

        press("Rename")
        waitFor("Cancel")
        compose.onNodeWithTag("page").assertIsNotDisplayed()
        // Neither smaller nor started again: the page does not notice.
        assertEquals(size, compose.onNodeWithTag("page").fetchSemanticsNode().size)
        assertEquals(1, pageLayer.taken)

        click("Cancel")
        compose.onNodeWithTag("page").assertIsDisplayed()
        assertEquals(1, pages.shown.size)
    }

    @Test
    fun `a page under what the app draws stays where it is`() {
        openArtifact()
        press("Rename")
        waitFor("Cancel")
        compose.onNodeWithTag("page").assertIsDisplayed()
        assertEquals(0, pageLayer.taken)
    }

    @Test
    fun `a page goes to the web only in the browser, and only if the person says so`() {
        server.files["f1"] = packed("index.html" to "x")
        artifact("f1")
        openChat()
        click("Open")
        val origin = page().substringBeforeLast('/')

        assertTrue(pages.go("$origin/other.html"))
        assertTrue(pages.go("about:blank"))
        compose.waitForIdle()
        compose.onAllNodesWithText("Not now").fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        // Another port is another place, and what is not the web is not even offered.
        assertFalse(pages.go("http://127.0.0.1:1/x"))
        waitFor("127.0.0.1:1")
        click("Not now")
        assertFalse(pages.go("${origin}0/x"))
        assertFalse(pages.go("file:///etc/passwd"))
        assertFalse(pages.go("ssh://host"))
        compose.waitForIdle()
        compose.onAllNodesWithText("Not now").fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }

        assertFalse(pages.go("https://example.com/a"))
        waitFor("https://example.com/a")
        compose.onNodeWithText("example.com").assertExists()
        assertTrue(browser.opened.isEmpty())
        compose.onAllNodesWithText("Open").fetchSemanticsNodes().size.let { assertEquals(2, it) }
        compose.onAllNodesWithText("Open")[1].performClick()
        assertEquals(listOf("https://example.com/a"), browser.opened.toList())
        compose.onNodeWithText("https://example.com/a").assertDoesNotExist()
    }

    @Test
    fun `a newer version is told, and opens at the same address`() {
        server.files += mapOf("f1" to packed("index.html" to "one"), "f2" to packed("index.html" to "two"))
        artifact("f1")
        openChat()
        click("Open")
        val old = page()
        assertEquals("one", read(old))

        artifact("f2", text = "Now better")
        server.say("turn.finished", """{"session_id":"s1"}""")
        waitFor("Now better")
        waitUntil { compose.onAllNodesWithText("list.iart · v1").fetchSemanticsNodes().size == 2 }
        // The page is left alone until the person wants the new one.
        assertEquals(1, pages.shown.size)
        click("Go to v2")

        val new = page(2)
        assertEquals("two", read(new))
        assertEquals(old.substringBeforeLast('/'), new.substringBeforeLast('/'))
        compose.onNodeWithText("Go to v2").assertDoesNotExist()
    }

    @Test
    fun `another artifact has another address`() {
        server.files += mapOf("f1" to packed("index.html" to "one"), "f2" to packed("index.html" to "two"))
        artifact("f1")
        artifact("f2", name = "game.iart")
        openChat()
        compose.onAllNodesWithText("Open")[0].performClick()
        val first = page()
        compose.onAllNodesWithText("Open")[1].performClick()
        assertNotEquals(first.substringBeforeLast('/'), page(2).substringBeforeLast('/'))
    }

    @Test
    fun `a damaged one says so`() {
        server.files["f1"] = "not a zip".toByteArray()
        artifact("f1")
        openChat()
        click("Open")
        waitFor("This artifact cannot be shown")
        assertTrue(pages.shown.isEmpty())
    }

    @Test
    fun `one that cannot be fetched comes when it can`() {
        artifact("f1")
        openChat()
        click("Open")
        waitFor("Could not load list.iart.")
        server.files["f1"] = packed("index.html" to "x")
        click("Retry")
        page()
    }

    @Test
    fun `it is told when its address is taken, and what it saved with it`() {
        server.files["f1"] = packed("index.html" to "x")
        artifact("f1")
        openChat()
        click("Open")
        val port = URI(page()).port
        press("Close")
        compose.waitForIdle()
        compose.onNodeWithText("Another program has", substring = true).assertDoesNotExist()
        ServerSocket(port, 1, InetAddress.getByName("127.0.0.1")).use {
            click("Open")
            assertNotEquals(port, URI(page(2)).port)
            waitFor("Another program has the address of this page")
        }
    }

    @Test
    fun `without the guard there is no page, and it is told`() {
        compose.setContent { SystemWebPage { error("The web view changed") }.Show("http://127.0.0.1:1", { true }, Modifier) }
        waitFor("This page cannot be shown")
    }

    @Test
    fun `another session closes it`() {
        server.files["f1"] = packed("index.html" to "x")
        artifact("f1")
        openChat()
        click("Open")
        page()
        click("Work")
        waitUntil { compose.onAllNodesWithTag("page").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun `its edge is dragged, and neither side is lost`() {
        server.files["f1"] = packed("index.html" to "x")
        artifact("f1")
        openChat()
        click("Open")
        page()
        fun width() = compose.onNodeWithTag("page").fetchSemanticsNode().size.width
        val before = width()
        fun drag(by: Float) = compose.onNodeWithTag("panel edge").performMouseInput { dragAndDrop(center, center + Offset(by, 0f)) }
        drag(-3_000f)
        val widest = width()
        drag(3_000f)
        val narrowest = width()
        assertTrue(narrowest in 300..before && widest >= before, "$narrowest $before $widest")
        assertEquals(1, pages.shown.size)
    }

    @Test
    fun `the site a page wants to open is told apart from its address`() {
        val long = "https://bank.example.${"a".repeat(200)}@evil.example/%7Cb?c=d|e"
        val web = webAddress(long)!!
        assertEquals("evil.example", web.host)
        // The one shown is the one opened, and Java takes it.
        assertEquals("evil.example", java.net.URI(web.address).host)
        assertEquals("other.example:8443", webAddress("http://other.example:8443/")!!.host)
        assertEquals("https://example.com/a", webAddress("https://example.com/a")!!.address)
        for (not in listOf("file:///etc/passwd", "mailto:a@b.c", "javascript:alert(1)", "https://", "inaki:x")) assertEquals(null, webAddress(not), not)
    }
}
