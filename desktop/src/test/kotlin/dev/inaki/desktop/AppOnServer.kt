package dev.inaki.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import dev.inaki.core.devicetools.CommandRunner
import dev.inaki.core.servers.ServerError
import dev.inaki.core.servers.ServerResult
import dev.inaki.desktop.artifacts.LocalPageLayer
import dev.inaki.desktop.artifacts.LocalWebPage
import dev.inaki.desktop.artifacts.PageLayer
import dev.inaki.desktop.artifacts.WebPage
import dev.inaki.desktop.audio.FakeSounds
import dev.inaki.desktop.files.LocalSystemFiles
import dev.inaki.desktop.files.SystemFiles
import dev.inaki.desktop.notices.FakeNotices
import dev.inaki.desktop.secrets.MemorySecretStore
import dev.inaki.desktop.voice.FakeMicrophone
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder

/** The screens on the real graph, against a server on this computer. */
@OptIn(ExperimentalTestApi::class)
abstract class AppOnServer {
    private val locale = Locale.getDefault()

    @get:Rule(order = 0)
    val folder = TemporaryFolder()

    @get:Rule(order = 1)
    val main = UiThreadRule()

    @get:Rule(order = 2)
    val compose = createComposeRule()

    protected val secrets = MemorySecretStore()
    protected val server = FakeServer()

    /** The computer slept, or its network changed. */
    protected val interrupted = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    protected val system = Desk()
    internal val pages = Pages()
    internal val pageLayer = Layer()
    protected val sounds = FakeSounds()
    protected val microphone = FakeMicrophone()
    protected val browser = Browser()

    /** Whether somebody looks at the window. */
    protected val inSight = MutableStateFlow(true)
    internal val notices = FakeNotices()
    protected val mainWindow = MainWindow()

    /** What runs the commands of the agents; none, as on a computer that does not offer it. */
    protected var runner: CommandRunner? = null

    /** What it has on the screen. */
    protected val screen = FakeScreen()
    private var graph: DesktopGraph? = null
    private var window by mutableStateOf(true)

    /** The id the app gave to its only server. */
    protected val serverId get() = graph!!.hub.servers.value!!.single().server.id

    /** Answers for the system: what it was asked to open, and where the person saves. */
    protected class Desk : SystemFiles {
        val opened = CopyOnWriteArrayList<File>()
        var hasApp = true

        /** No dialog can be shown. */
        var broken = false

        private fun check() {
            if (broken) throw IOException("no dialog")
        }

        var place: File? = null
        val asked = CopyOnWriteArrayList<String>()

        /** What the person chooses to send, and what they copied in another app. */
        var chosen = emptyList<File>()
        var copied: (() -> List<File>)? = null

        /** The dialog is on screen until this is done. */
        var choosing: Job? = null

        override suspend fun askWhatToSend(): List<File> {
            check()
            choosing?.join()
            return chosen
        }

        override fun copied() = copied

        /** The picture the person chooses. */
        var picture: File? = null

        override suspend fun askForPicture() = picture.also { check() }

        override suspend fun open(file: File) = hasApp.also { opened += file }

        override suspend fun askWhereToSave(name: String): File? = place.also { asked += name }.also { check() }
    }

    /** Stands for the system's web view: what it was given to show. */
    internal class Pages : WebPage {
        val shown = CopyOnWriteArrayList<String>()

        /** Goes to an address, as a link or a script of the page does; whether it may. */
        @Volatile
        var go: (String) -> Boolean = { false }

        @Composable
        override fun Show(url: String, mayGo: (String) -> Boolean, modifier: Modifier) {
            DisposableEffect(Unit) {
                shown += url
                go = mayGo
                onDispose { }
            }
            Box(modifier.testTag("page"))
        }
    }

    /** The page lies as it does everywhere but on Linux with X11, unless a test says so. */
    internal class Layer : PageLayer {
        @Volatile
        override var isOver = false

        /** How many times the app took the keyboard from the page. */
        var taken = 0

        override fun takeKeyboard() {
            taken += 1
        }
    }

    protected class Browser : UriHandler {
        val opened = CopyOnWriteArrayList<String>()

        override fun openUri(uri: String) {
            opened += uri
        }
    }

    @Before
    fun english() = Locale.setDefault(Locale.ENGLISH)

    @After
    fun close() {
        quit()
        server.close()
        Locale.setDefault(locale)
    }

    /** Like the app: the window goes first, then what it was using. */
    private fun quit() {
        window = false
        compose.waitForIdle()
        runBlocking { graph?.close() }
        graph = null
    }

    /**
     * Waits until the tabs of the agents are kept in this order: the screen shows it at once, and
     * nobody quits as fast as a test. The app is asked, and tells what is already on disk: on
     * Windows, looking at the file could get in the way of replacing it.
     */
    protected fun waitForKeptOrder(vararg agents: String) = try {
        compose.waitUntil(10_000) { runBlocking { graph!!.settings.agentOrder.first() }.map { it.agentId } == agents.toList() }
    } catch (late: ComposeTimeoutException) {
        throw AssertionError("The order of the tabs was not kept", late)
    }

    /** Quits and opens the app again. */
    protected fun restart() {
        quit()
        window = true
        waitForButton("New session")
    }

    protected fun open() = compose.setContent {
        if (window) CompositionLocalProvider(LocalSystemFiles provides system, LocalWebPage provides pages, LocalPageLayer provides pageLayer, LocalUriHandler provides browser) { InakiTheme { App(mainWindow) { DesktopGraph.create(folder.root, folder.root.resolve("cache"), secrets, "Mac", interrupted = interrupted, sounds = sounds, microphone = microphone, inSight = inSight, notices = notices, runner = runner, screen = screen).also { graph = it } } } }
    }

    private fun screen() = compose.onAllNodes(isRoot()).printToString(maxDepth = Int.MAX_VALUE)

    protected fun waitFor(text: String) = try {
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    } catch (late: ComposeTimeoutException) {
        throw AssertionError("\"$text\" is not in:\n" + screen(), late)
    }

    protected fun click(text: String) = clickOn(text, hasText(text))

    /** Like a person, who waits for it to be there and not greyed out: what it needs may still be on its way. */
    private fun clickOn(name: String, what: SemanticsMatcher) {
        try {
            compose.waitUntil(10_000) { compose.onAllNodes(what and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        } catch (late: ComposeTimeoutException) {
            throw AssertionError("\"$name\" cannot be clicked in:\n" + screen(), late)
        }
        compose.onNode(what).performClick()
    }

    /** A button that is only a drawing. */
    protected fun waitForButton(name: String) = try {
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription(name)).fetchSemanticsNodes().isNotEmpty() }
    } catch (late: ComposeTimeoutException) {
        throw AssertionError("The button \"$name\" is not in:\n" + screen(), late)
    }

    protected fun press(button: String) = clickOn(button, hasContentDescription(button))

    /** Paired in an earlier run, with these sessions on the server. */
    protected fun openPaired(vararg sessions: Pair<String, String>) {
        server.sessions += sessions
        runBlocking {
            val before = DesktopGraph.create(folder.root, folder.root.resolve("cache"), secrets, "Mac")
            val id = (before.serverActions.add("Home", server.url, server.port) as ServerResult.Ok).value.id
            val ask = (before.serverActions.pair(id, "ABCD-EFGH", null) as ServerResult.Err).error as ServerError.ConfirmFingerprint
            before.serverActions.pair(id, "ABCD-EFGH", ask.fingerprint)
            before.close()
        }
        open()
        waitForButton("New session")
    }
}
