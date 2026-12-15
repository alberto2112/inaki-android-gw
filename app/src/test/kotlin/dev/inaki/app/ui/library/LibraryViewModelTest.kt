package dev.inaki.app.ui.library

import dev.inaki.app.data.media.MediaCache
import dev.inaki.app.data.media.MediaDurations
import dev.inaki.app.data.media.MediaKey
import dev.inaki.app.data.media.MediaPin
import dev.inaki.app.playback.AudioPlayback
import dev.inaki.app.playback.AudioPlayer
import dev.inaki.app.playback.AudioProgress
import dev.inaki.app.playback.AudioTrack
import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.Agent
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.DownloadedFileInfo
import dev.inaki.core.api.FileKind
import dev.inaki.core.api.FileOrigin
import dev.inaki.core.api.FilesPage
import dev.inaki.core.api.FilesQuery
import dev.inaki.core.api.LibraryFile
import dev.inaki.core.api.Session
import dev.inaki.core.api.User
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** media-library S5-S7: the library's filters, paging, server switch, thumbnails and audio. */
class LibraryViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

    private fun file(id: String, mime: String = "image/jpeg", session: String = "s1", created: String = "2026-12-15T10:00:00+00:00") =
        LibraryFile(id, "$id.bin", mime, 10, sessionId = session, messageId = 1, created = created, origin = "agente")

    private class FakeSource : LibrarySource {
        val queries = mutableListOf<Pair<String, FilesQuery>>()
        val answers = ArrayDeque<ApiResult<FilesPage>>()
        var gate: CompletableDeferred<Unit>? = null
        val downloads = mutableListOf<String>()
        val thumbs = mutableListOf<String>()
        var thumbAnswer: ApiResult<DownloadedFileInfo?> = ApiResult.Ok(DownloadedFileInfo("image/jpeg", null, 3))

        override suspend fun files(serverId: String, query: FilesQuery): ApiResult<FilesPage> {
            queries += serverId to query
            val answer = answers.removeFirstOrNull() ?: ApiResult.Ok(FilesPage(emptyList(), null))
            gate?.await()
            return answer
        }

        override suspend fun download(serverId: String, fileId: String, target: File): ApiResult<DownloadedFileInfo> {
            downloads += "$serverId/$fileId"
            target.writeText("DATA")
            return ApiResult.Ok(DownloadedFileInfo(null, null, 4))
        }

        override suspend fun thumbnail(serverId: String, fileId: String, target: File): ApiResult<DownloadedFileInfo?> {
            thumbs += "$serverId/$fileId"
            if (thumbAnswer is ApiResult.Ok && (thumbAnswer as ApiResult.Ok).value != null) target.writeText("THUMB")
            return thumbAnswer
        }
    }

    private class FakePlayer : AudioPlayer {
        val tracks = mutableListOf<AudioTrack>()
        var pauses = 0
        var resumes = 0
        private val state = MutableStateFlow<AudioPlayback?>(null)
        override val current: StateFlow<AudioPlayback?> = state

        override suspend fun play(track: AudioTrack): Boolean {
            tracks += track
            state.value = AudioPlayback(track.id, playing = true)
            return true
        }

        override fun resume() {
            resumes++
            state.value = state.value?.copy(playing = true)
        }

        override fun pause() {
            pauses++
            state.value = state.value?.copy(playing = false)
        }

        override fun seekTo(positionMs: Long) = Unit

        override fun progress(): AudioProgress? = null

        override fun stop() {
            state.value = null
        }
    }

    private val source = FakeSource()
    private val player = FakePlayer()
    private val casa = ServerView(
        Server("srv-1", "Casa", "https://a", null, ServerPairing("d", User("m", "M", "usuario"))),
        listOf(Agent("inaki", "Iñaki", null)),
        ServerStatus.ONLINE,
    )
    private val oficina = ServerView(
        Server("srv-2", "Oficina", "https://b", null, ServerPairing("d", User("m", "M", "usuario"))),
        listOf(Agent("coder", "Coder", null)),
        ServerStatus.ONLINE,
    )
    private val sinPar = ServerView(Server("srv-3", "Nuevo", "https://c", null, null), emptyList(), ServerStatus.UNPAIRED)
    private val servers = MutableStateFlow<List<ServerView>?>(listOf(casa, oficina, sinPar))
    private val sessions = MutableStateFlow(
        listOf(
            CachedSession("srv-1", Session("s1", "inaki", Session.KIND_PERSISTENT, "Lisboa", "a", "2026-12-02T00:00:00+00:00")),
            CachedSession("srv-1", Session("s2", "inaki", Session.KIND_INBOX, null, "a", "2026-12-03T00:00:00+00:00")),
            CachedSession("srv-2", Session("s9", "coder", Session.KIND_PERSISTENT, "Pagos", "a", "2026-12-01T00:00:00+00:00")),
        ),
    )
    private val remembered = mutableListOf<String>()

    private val media by lazy {
        MediaCache(
            root = File(folder.root, "media"),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            limitBytes = MutableStateFlow(null),
            io = Dispatchers.Unconfined,
        )
    }

    private val probed = mutableListOf<String>()
    private val durations by lazy { MediaDurations(media) { file -> probed += file.name; 90_000L } }

    private fun vm(locked: String? = null, serverId: String = "srv-1", debounce: Long = 0) = LibraryViewModel(
        serverId = serverId,
        lockedSession = locked,
        source = source,
        servers = servers,
        sessions = sessions,
        media = media,
        player = player,
        rememberServer = { remembered += it },
        searchDebounceMs = debounce,
        durations = durations,
    )

    private fun page(vararg files: LibraryFile, next: String? = null) = ApiResult.Ok(FilesPage(files.toList(), next))

    @Test
    fun `opening asks the server for the newest page with no filters and remembers the server`() {
        source.answers += page(file("a"), file("b"), next = "c1")

        val vm = vm()

        assertEquals(listOf("srv-1" to FilesQuery()), source.queries)
        assertEquals(listOf("a", "b"), vm.state.value.list.files.map { it.fileId })
        assertEquals(listOf("srv-1"), remembered)
        assertTrue(vm.state.value.loaded)
        assertFalse(vm.state.value.loading)
    }

    @Test
    fun `the type chip, mine and from the agent build the query`() {
        val vm = vm()

        vm.setType(FileKind.VIDEO)
        vm.toggleOrigin(FileOrigin.USER)

        assertEquals(FilesQuery(kind = FileKind.VIDEO, origin = FileOrigin.USER), source.queries.last().second)

        // Mine again clears it; Todo clears the type.
        vm.toggleOrigin(FileOrigin.USER)
        vm.setType(null)
        assertEquals(FilesQuery(), source.queries.last().second)

        vm.toggleOrigin(FileOrigin.USER)
        vm.toggleOrigin(FileOrigin.AGENT)
        assertEquals(FileOrigin.AGENT, vm.state.value.origin)
    }

    @Test
    fun `the chat chip filters by session`() {
        val vm = vm()

        vm.setChat("s2")

        assertEquals(FilesQuery(sessionId = "s2"), source.queries.last().second)
        vm.setChat(null)
        assertEquals(FilesQuery(), source.queries.last().second)
    }

    /** S7: the chat library is locked to its chat: nothing the person does removes it. */
    @Test
    fun `a locked chat library always asks for that chat and cannot be cleared or switched`() {
        val vm = vm(locked = "s1")
        assertEquals(FilesQuery(sessionId = "s1"), source.queries.last().second)

        vm.setChat("s2")
        vm.setType(FileKind.AUDIO)
        vm.clearFilters()
        vm.selectServer("srv-2")

        assertEquals(FilesQuery(sessionId = "s1"), source.queries.last().second)
        assertEquals("srv-1", vm.state.value.serverId)
        assertEquals("s1", vm.state.value.lockedSession)
        assertNull(vm.state.value.chat)
    }

    @Test
    fun `switching server reloads there, forgets the chat chip and remembers the server`() {
        val vm = vm()
        vm.setType(FileKind.IMAGE)
        vm.setChat("s2")

        vm.selectServer("srv-2")

        assertEquals("srv-2" to FilesQuery(kind = FileKind.IMAGE), source.queries.last())
        assertNull(vm.state.value.chat)
        assertEquals(listOf("srv-1", "srv-2"), remembered)
        assertEquals(listOf("s9"), vm.state.value.chats.map { it.sessionId })
    }

    @Test
    fun `only paired servers can be switched to`() {
        val vm = vm()

        vm.selectServer("srv-3")

        assertEquals("srv-1", vm.state.value.serverId)
        assertEquals(listOf("srv-1", "srv-2"), vm.state.value.servers.map { it.id })
    }

    @Test
    fun `the chats to pick are the server's, newest first`() {
        val vm = vm()

        assertEquals(listOf("s2", "s1"), vm.state.value.chats.map { it.sessionId })
        assertTrue(vm.state.value.chats.first().inbox)
        assertEquals("Iñaki", vm.state.value.chats.first().agentName)
    }

    @Test
    fun `searching by name asks with q after the pause and a blank search is no search`() {
        val vm = vm()

        vm.setSearch("alfama")
        assertEquals("alfama", source.queries.last().second.q)

        vm.setSearch("   ")
        assertNull(source.queries.last().second.q)
    }

    @Test
    fun `closing the search forgets what it asked`() {
        val vm = vm()
        vm.openSearch()
        vm.setSearch("alfama")

        vm.closeSearch()

        assertFalse(vm.state.value.searching)
        assertEquals("", vm.state.value.search)
        assertNull(source.queries.last().second.q)
    }

    @Test
    fun `endless scroll asks for the next page with the cursor and stops at the end`() {
        source.answers += page(file("a"), next = "c1")
        source.answers += page(file("b"), next = null)
        val vm = vm()

        vm.loadMore()
        assertEquals("c1", source.queries.last().second.before)
        assertEquals(listOf("a", "b"), vm.state.value.list.files.map { it.fileId })

        val asked = source.queries.size
        vm.loadMore()
        assertEquals(asked, source.queries.size)
    }

    @Test
    fun `a page already on its way is not asked twice`() {
        source.answers += page(file("a"), next = "c1")
        val vm = vm()
        source.gate = CompletableDeferred()

        vm.loadMore()
        vm.loadMore()

        assertEquals(2, source.queries.size)
        source.gate!!.complete(Unit)
    }

    @Test
    fun `an answer for filters that were changed meanwhile is dropped`() {
        val vm = vm()
        val slow = CompletableDeferred<Unit>()
        source.gate = slow
        source.answers += page(file("old"))
        vm.setType(FileKind.IMAGE)
        source.answers += page(file("new"))

        source.gate = null
        vm.setType(FileKind.AUDIO)
        slow.complete(Unit)

        assertEquals(listOf("new"), vm.state.value.list.files.map { it.fileId })
    }

    @Test
    fun `no files with these filters shows the empty state and clearing them reloads`() {
        val vm = vm()
        vm.setType(FileKind.AUDIO)
        vm.setChat("s1")
        vm.toggleOrigin(FileOrigin.USER)
        vm.setSearch("x")

        assertTrue(vm.state.value.loaded && vm.state.value.list.files.isEmpty())
        assertTrue(vm.state.value.hasFilters)

        vm.clearFilters()

        assertFalse(vm.state.value.hasFilters)
        assertEquals(FilesQuery(), source.queries.last().second)
    }

    @Test
    fun `a failed first page says so and retry asks again`() {
        source.answers += ApiResult.NetworkError(IOException("offline"))
        val vm = vm()

        assertEquals(LibraryProblem.LoadFailed, vm.state.value.problem)
        assertFalse(vm.state.value.loaded)

        source.answers += page(file("a"))
        vm.retry()

        assertNull(vm.state.value.problem)
        assertEquals(listOf("a"), vm.state.value.list.files.map { it.fileId })
    }

    @Test
    fun `a failed later page keeps what is loaded and retry asks for that page again`() {
        source.answers += page(file("a"), next = "c1")
        val vm = vm()
        source.answers += ApiResult.NetworkError(IOException("offline"))

        vm.loadMore()
        assertEquals(LibraryProblem.LoadFailed, vm.state.value.problem)
        assertEquals(listOf("a"), vm.state.value.list.files.map { it.fileId })

        source.answers += page(file("b"))
        vm.retry()

        assertEquals("c1", source.queries.last().second.before)
        assertEquals(listOf("a", "b"), vm.state.value.list.files.map { it.fileId })
    }

    /** S6: the thumbnail comes from the server once and then from the media cache. */
    @Test
    fun `a thumbnail is fetched once and then read from the cache`() {
        val vm = vm()
        val image = vm.thumbnail(file("p1"))

        val first = kotlinx.coroutines.runBlocking { image.load() }
        val second = kotlinx.coroutines.runBlocking { image.load() }

        assertEquals("THUMB", first?.readText())
        assertEquals(first, second)
        assertEquals(listOf("srv-1/p1"), source.thumbs)
    }

    @Test
    fun `a photo the server has no thumbnail for is not asked for again`() {
        source.thumbAnswer = ApiResult.Ok(null)
        val vm = vm()

        val image = vm.thumbnail(file("p1"))

        assertNull(kotlinx.coroutines.runBlocking { image.load() })
        assertNull(kotlinx.coroutines.runBlocking { image.load() })
        assertEquals(1, source.thumbs.size)
    }

    @Test
    fun `thumbnails live in the media cache under their own key, apart from the original`() {
        val vm = vm()
        kotlinx.coroutines.runBlocking { vm.thumbnail(file("p1")).load() }
        kotlinx.coroutines.runBlocking { vm.fileOf(file("p1").toAttachment()) }

        assertEquals(listOf("srv-1/p1"), source.downloads)
        assertEquals(listOf("srv-1/p1"), source.thumbs)
        assertEquals(9L, media.usage.value)
    }

    private val song = file("m1", mime = "audio/mpeg", session = "s1")

    /** The audio goes through the one player, as the chats' do: its notification opens the file's chat. */
    @Test
    fun `playing an audio fetches it once and plays it as the chat of that file`() {
        val vm = vm()

        vm.toggleAudio(song)

        val track = player.tracks.single()
        assertEquals("srv-1/s1/file:m1", track.id)
        assertEquals("srv-1", track.chat.serverId)
        assertEquals("s1", track.chat.sessionId)
        assertEquals("Lisboa", track.chat.title)
        assertEquals("m1.bin", track.title)
        assertEquals("file:m1", vm.state.value.playing?.key)
        assertFalse(vm.state.value.playing!!.paused)
        assertEquals(listOf("srv-1/m1"), source.downloads)
    }

    @Test
    fun `tapping the playing audio pauses it and again resumes it`() {
        val vm = vm()
        vm.toggleAudio(song)

        vm.toggleAudio(song)
        assertEquals(1, player.pauses)
        assertTrue(vm.state.value.playing!!.paused)

        vm.toggleAudio(song)
        assertEquals(1, player.resumes)
        assertFalse(vm.state.value.playing!!.paused)
    }

    @Test
    fun `a track that ended leaves nothing playing`() {
        val vm = vm()
        vm.toggleAudio(song)

        player.stop()

        assertNull(vm.state.value.playing)
    }

    @Test
    fun `handing a document out fetches it and asks the screen to open it`() {
        val vm = vm()

        vm.openAttachment(file("d1", mime = "application/pdf").toAttachment())

        val request = assertNotNull(vm.state.value.openRequest)
        assertEquals("application/pdf", request.mime)
        assertFalse(request.share)
        assertNull(vm.state.value.opening)
        vm.openHandled(noApp = true)
        assertNull(vm.state.value.openRequest)
        assertEquals(LibraryProblem.NoAppToOpen("d1.bin"), vm.state.value.problem)
    }

    // --- media-library S10: durations without the server ----------------------------------------

    @Test
    fun `the duration of an audio already in the cache is probed once and shown`() {
        runBlocking { media.obtain(MediaKey("srv-1", "m1"), "m1.bin") { it.writeText("x"); true } }
        source.answers += page(song, file("p1"))
        val vm = vm()

        assertEquals(90_000L, vm.state.value.durationOf(song))
        assertNull(vm.state.value.durationOf(file("p1")))
        vm.selectServer("srv-2")
        vm.selectServer("srv-1")
        assertEquals(listOf("m1.bin"), probed)
    }

    @Test
    fun `an audio that is not cached has no duration, and has one once it is played`() {
        source.answers += page(song)
        val vm = vm()
        assertNull(vm.state.value.durationOf(song))
        assertEquals(emptyList(), probed)

        vm.toggleAudio(song)

        assertEquals(90_000L, vm.state.value.durationOf(song))
    }

    @Test
    fun `the duration the server sends wins over a probed one`() {
        runBlocking { media.obtain(MediaKey("srv-1", "m1"), "m1.bin") { it.writeText("x"); true } }
        val sent = song.copy(durationMs = 5_000)
        source.answers += page(sent)

        assertEquals(5_000L, vm().state.value.durationOf(sent))
    }
}
