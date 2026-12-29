package dev.inaki.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.desktop.secrets.MemorySecretStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

/** The screens on the real graph, against a server on this computer. */
@OptIn(ExperimentalTestApi::class)
class AppTest {
    private val locale = Locale.getDefault()

    @get:Rule(order = 0)
    val folder = TemporaryFolder()

    @get:Rule(order = 1)
    val main = MainDispatcherRule()

    @get:Rule(order = 2)
    val compose = createComposeRule()

    private val secrets = MemorySecretStore()
    private val server = FakeServer()
    private var graph: DesktopGraph? = null

    @Before
    fun english() = Locale.setDefault(Locale.ENGLISH)

    @After
    fun close() {
        runBlocking { graph?.close() }
        server.close()
        Locale.setDefault(locale)
    }

    private fun open() = compose.setContent {
        InakiTheme { App { DesktopGraph.create(folder.root, secrets, "Mac").also { graph = it } } }
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun click(text: String) = compose.onNodeWithText(text).performClick()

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
}
