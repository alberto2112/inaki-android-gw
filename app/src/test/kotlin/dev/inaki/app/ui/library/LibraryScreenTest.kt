package dev.inaki.app.ui.library

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.R
import dev.inaki.app.data.media.MediaCache
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.Agent
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.DownloadedFileInfo
import dev.inaki.core.api.FileKind
import dev.inaki.core.api.FilesOrder
import dev.inaki.core.api.FilesPage
import dev.inaki.core.api.FilesQuery
import dev.inaki.core.api.LibraryFile
import dev.inaki.core.api.Session
import dev.inaki.core.api.User
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** media-library S5-S7: the library screen's chips, timeline, empty state, chat lock and server switch. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibraryScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeSource : LibrarySource {
        val queries = mutableListOf<Pair<String, FilesQuery>>()
        var answer: ApiResult<FilesPage> = ApiResult.Ok(FilesPage(emptyList(), null))

        override suspend fun files(serverId: String, query: FilesQuery): ApiResult<FilesPage> {
            queries += serverId to query
            return answer
        }

        override suspend fun download(serverId: String, fileId: String, target: File) = ApiResult.Ok(DownloadedFileInfo(null, null, 0))

        override suspend fun thumbnail(serverId: String, fileId: String, target: File): ApiResult<DownloadedFileInfo?> = ApiResult.Ok(null)
    }

    private val source = FakeSource()
    private fun pairing() = ServerPairing("d", User("m", "M", "usuario"))
    private val servers = MutableStateFlow<List<ServerView>?>(
        listOf(
            ServerView(Server("srv-1", "Casa", "https://a", null, pairing()), listOf(Agent("inaki", "Iñaki", null)), ServerStatus.ONLINE),
            ServerView(Server("srv-2", "Oficina", "https://b", null, pairing()), listOf(Agent("coder", "Coder", null)), ServerStatus.ONLINE),
        ),
    )
    private val sessions = MutableStateFlow(
        listOf(CachedSession("srv-1", Session("s1", "inaki", Session.KIND_PERSISTENT, "Lisboa", "a", "b"))),
    )

    private fun vm(locked: String? = null) = LibraryViewModel(
        serverId = "srv-1",
        lockedSession = locked,
        source = source,
        servers = servers,
        sessions = sessions,
        media = MediaCache(
            File(folder.root, "media"),
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            MutableStateFlow(null),
            io = Dispatchers.Unconfined,
        ),
        searchDebounceMs = 0,
    )

    private fun file(id: String, mime: String, name: String = "$id.bin", created: Instant = Instant.now()) =
        LibraryFile(id, name, mime, 2048, sessionId = "s1", messageId = 1, created = created.toString(), origin = "agente")

    private fun page(vararg files: LibraryFile) = ApiResult.Ok(FilesPage(files.toList(), null))

    private fun str(id: Int) = context.getString(id)

    @Test
    fun `the chips are the types, mine, from the agent and the chat picker`() {
        compose.setContent { LibraryScreen(vm(), onBack = {}) }
        compose.waitForIdle()

        listOf(
            R.string.library_chip_all, R.string.library_chip_photos, R.string.library_chip_videos, R.string.library_chip_audio,
            R.string.library_chip_documents, R.string.library_chip_mine, R.string.library_chip_agent,
        ).forEach { compose.onNodeWithText(str(it)).assertExists() }
        compose.onNodeWithTag("chip:chat").assertExists()
        compose.onNodeWithTag("chip:locked").assertDoesNotExist()
    }

    @Test
    fun `a type chip filters the library`() {
        compose.setContent { LibraryScreen(vm(), onBack = {}) }
        compose.waitForIdle()

        compose.onNodeWithText(str(R.string.library_chip_audio)).performClick()
        compose.waitForIdle()

        assertEquals(FilesQuery(kind = FileKind.AUDIO), source.queries.last().second)
    }

    @Test
    fun `a chat library has its chat locked in and neither a chat chip nor a server switch`() {
        compose.setContent { LibraryScreen(vm(locked = "s1"), onBack = {}) }
        compose.waitForIdle()

        compose.onNodeWithText(str(R.string.library_chat_title)).assertExists()
        compose.onNodeWithTag("chip:locked").assertExists()
        compose.onNodeWithContentDescription(str(R.string.library_chip_locked)).assertExists()
        compose.onNodeWithTag("chip:chat").assertDoesNotExist()
        compose.onNodeWithContentDescription(str(R.string.library_switch_server)).assertDoesNotExist()
        assertEquals(FilesQuery(sessionId = "s1"), source.queries.last().second)
        // Tapping the locked chip does nothing.
        compose.onNodeWithTag("chip:locked").performClick()
        compose.waitForIdle()
        assertEquals(1, source.queries.size)
    }

    @Test
    fun `the timeline groups by day, photos in a grid and audio in rows`() {
        source.answer = page(file("p1", "image/jpeg"), file("p2", "video/mp4"), file("a1", "audio/mpeg", "nota.mp3"), file("d1", "application/pdf", "plan.pdf"))
        compose.setContent { LibraryScreen(vm(), onBack = {}) }
        compose.waitForIdle()

        compose.onNodeWithText(str(R.string.library_today)).assertExists()
        compose.onNodeWithTag("tile:p1").assertExists()
        compose.onNodeWithTag("tile:p2").assertExists()
        compose.onNodeWithText("nota.mp3").assertExists()
        compose.onNodeWithText("plan.pdf").assertExists()
        compose.onNodeWithTag("play:a1").assertExists()
        compose.onNodeWithTag("play:d1").assertDoesNotExist()
    }

    @Test
    fun `a voice note shows a microphone and another audio the audio icon`() {
        source.answer = page(file("v1", "audio/mp4", "voice.m4a").copy(voice = true), file("a1", "audio/mpeg", "nota.mp3"))
        compose.setContent { LibraryScreen(vm(), onBack = {}) }
        compose.waitForIdle()

        compose.onNodeWithTag("icon:voice:v1", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("icon:audio:v1", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("icon:audio:a1", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("icon:voice:a1", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `the sort button switches between newest and oldest first`() {
        source.answer = page(file("a1", "audio/mpeg", "nota.mp3"))
        compose.setContent { LibraryScreen(vm(), onBack = {}) }
        compose.waitForIdle()

        compose.onNodeWithContentDescription(str(R.string.library_sort_newest)).performClick()
        compose.waitForIdle()
        assertEquals(FilesOrder.OLDEST, source.queries.last().second.order)

        compose.onNodeWithContentDescription(str(R.string.library_sort_oldest)).performClick()
        compose.waitForIdle()
        assertEquals(FilesOrder.NEWEST, source.queries.last().second.order)
    }

    @Test
    fun `a video tile shows its length when it is known`() {
        source.answer = page(file("v1", "video/mp4").copy(durationMs = 72_000))
        compose.setContent { LibraryScreen(vm(), onBack = {}) }
        compose.waitForIdle()

        compose.onNodeWithText("1:12").assertExists()
    }

    @Test
    fun `no files with filters says so and remove filters brings the filters back to none`() {
        val vm = vm()
        compose.setContent { LibraryScreen(vm, onBack = {}) }
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.library_clear_filters)).assertDoesNotExist()

        compose.onNodeWithText(str(R.string.library_chip_mine)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.library_empty)).assertExists()
        compose.onNodeWithText(str(R.string.library_clear_filters)).performClick()
        compose.waitForIdle()

        assertEquals(FilesQuery(), source.queries.last().second)
        assertTrue(!vm.state.value.hasFilters)
    }

    @Test
    fun `a failed load says so and retry asks again`() {
        source.answer = ApiResult.NetworkError(IOException("offline"))
        compose.setContent { LibraryScreen(vm(), onBack = {}) }
        compose.waitForIdle()

        compose.onNodeWithText(str(R.string.library_load_failed)).assertExists()
        source.answer = page(file("a1", "audio/mpeg", "nota.mp3"))
        compose.onNodeWithText(str(R.string.chat_retry)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText("nota.mp3").assertExists()
    }

    @Test
    fun `the server switch opens the other server's library`() {
        compose.setContent { LibraryScreen(vm(), onBack = {}) }
        compose.waitForIdle()

        compose.onNodeWithContentDescription(str(R.string.library_switch_server)).performClick()
        compose.onNodeWithText("Oficina").performClick()
        compose.waitForIdle()

        assertEquals("srv-2", source.queries.last().first)
    }

    @Test
    fun `the chat chip picks one of the server's chats`() {
        compose.setContent { LibraryScreen(vm(), onBack = {}) }
        compose.waitForIdle()

        compose.onNodeWithTag("chip:chat").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.library_pick_chat)).assertExists()
        compose.onNodeWithText(str(R.string.library_all_chats)).assertExists()
        compose.onNodeWithText("Lisboa").performClick()
        compose.waitForIdle()

        assertEquals(FilesQuery(sessionId = "s1"), source.queries.last().second)
        compose.onAllNodesWithText("Lisboa").assertCountEquals(1)
    }

    @Test
    fun `the search icon opens a field that searches by name and closing it forgets the search`() {
        compose.setContent { LibraryScreen(vm(), onBack = {}) }
        compose.waitForIdle()

        compose.onNodeWithContentDescription(str(R.string.library_search)).performClick()
        compose.onNodeWithText(str(R.string.library_search_hint)).performTextInput("alfama")
        compose.waitForIdle()
        assertEquals("alfama", source.queries.last().second.q)

        compose.onNodeWithContentDescription(str(R.string.search_close)).performClick()
        compose.waitForIdle()
        assertEquals(null, source.queries.last().second.q)
    }

    // --- media-library S8, S10: the viewer, the sheet and durations ---

    private fun screen(vararg files: LibraryFile, onGo: (String, String, Long?, String?) -> Unit = { _, _, _, _ -> }) {
        source.answer = page(*files)
        compose.setContent { LibraryScreen(vm(), onBack = {}, onGoToMessage = onGo) }
        compose.waitForIdle()
    }

    @Test
    fun `a photo opens the viewer over the library's photos and videos with who sent it`() {
        screen(file("p1", "image/jpeg", "alfama.jpg"), file("a1", "audio/mpeg", "nota.mp3"), file("p2", "image/jpeg", "mirador.jpg"))

        compose.onNodeWithTag("tile:p1").performClick()
        compose.waitForIdle()

        // The list is newest first (p1, then p2); the viewer is oldest first like the chat's: p2, p1.
        // Audio is not in it. Opened at the one tapped.
        compose.onNodeWithText("alfama.jpg").assertExists()
        compose.onNodeWithText("2 / 2").assertExists()
        compose.onNodeWithText(context.getString(R.string.library_sent_by, "Iñaki")).assertExists()
        // The chat and the date: the audio row's line, and the viewer's panel.
        assertEquals(2, compose.onAllNodesWithText("Lisboa", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun `ir al mensaje from the viewer closes it and reports server, chat, message and the chat's title`() {
        val went = mutableListOf<List<Any?>>()
        screen(file("p1", "image/jpeg", "alfama.jpg"), onGo = { s, c, m, t -> went += listOf(s, c, m, t) })
        compose.onNodeWithTag("tile:p1").performClick()
        compose.waitForIdle()

        compose.onNodeWithText(context.getString(R.string.library_go_to_message)).performClick()
        compose.waitForIdle()

        assertEquals(listOf(listOf<Any?>("srv-1", "s1", 1L, "Lisboa")), went)
        compose.onNodeWithText(context.getString(R.string.library_go_to_message)).assertDoesNotExist()
    }

    @Test
    fun `a file with no message cannot go to it`() {
        screen(file("p1", "image/jpeg", "alfama.jpg").copy(messageId = null))
        compose.onNodeWithTag("tile:p1").performClick()
        compose.waitForIdle()

        compose.onNodeWithText(context.getString(R.string.library_go_to_message)).assertIsNotEnabled()
    }

    @Test
    fun `an audio row opens a sheet with its player, its sender and ir al mensaje`() {
        val went = mutableListOf<Long?>()
        screen(file("a1", "audio/mpeg", "nota.mp3"), onGo = { _, _, m, _ -> went += m })

        compose.onNodeWithText("nota.mp3").performClick()
        compose.waitForIdle()

        compose.onNodeWithText(context.getString(R.string.library_sent_by, "Iñaki")).assertExists()
        compose.onNodeWithText(context.getString(R.string.library_save)).assertExists()
        compose.onNodeWithText(context.getString(R.string.library_go_to_message)).performClick()
        assertEquals(listOf<Long?>(1L), went)
    }

    @Test
    fun `a document opens a sheet with abrir con`() {
        screen(file("d1", "application/pdf", "plan.pdf"))

        compose.onNodeWithText("plan.pdf").performClick()
        compose.waitForIdle()

        compose.onNodeWithText(context.getString(R.string.library_open_with)).assertExists()
        compose.onNodeWithText(context.getString(R.string.library_save)).assertDoesNotExist()
    }

    @Test
    fun `a known duration is shown instead of the size`() {
        screen(file("a1", "audio/mpeg", "nota.mp3").copy(durationMs = 125_000), file("a2", "audio/mpeg", "otra.mp3"))

        compose.onNode(androidx.compose.ui.test.hasText("2:05", substring = true)).assertExists()
        compose.onNode(androidx.compose.ui.test.hasText("2:05", substring = true).and(androidx.compose.ui.test.hasText("kB", substring = true))).assertDoesNotExist()
        compose.onAllNodesWithText("kB", substring = true).assertCountEquals(1)
    }
}
