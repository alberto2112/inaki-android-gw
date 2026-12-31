package dev.inaki.app.ui.library

import dev.inaki.app.data.media.MediaCache
import dev.inaki.app.data.media.MediaDurations
import dev.inaki.app.data.media.MediaKey
import dev.inaki.app.data.media.MediaPin
import dev.inaki.app.playback.AudioPlayback
import dev.inaki.app.playback.AudioPlayer
import dev.inaki.app.playback.AudioProgress
import dev.inaki.app.playback.AudioTrack
import dev.inaki.app.playback.CascadeFrom
import dev.inaki.app.playback.TrackLabel
import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.Agent
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.DownloadedFileInfo
import dev.inaki.core.api.FileKind
import dev.inaki.core.api.FileOrigin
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import dev.inaki.core.api.Attachment
import dev.inaki.core.api.Message
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.servers.LiveUpdate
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
        override val events = MutableSharedFlow<LiveUpdate>(extraBufferCapacity = 16)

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

        val afters = mutableListOf<CascadeFrom?>()

        override suspend fun play(track: AudioTrack, after: CascadeFrom?): Boolean {
            afters += after
            return play(track)
        }

        fun moveTo(id: String) {
            state.value = AudioPlayback(id, playing = true)
        }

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
        thumbnailTurn = { thumbnailTurn(it) },
    )

    private var thumbnailTurn: suspend (String) -> Unit = {}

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
    fun `the date sort asks oldest first, back to newest, and keeps the filters`() {
        val vm = vm()
        vm.setType(FileKind.AUDIO)

        vm.toggleOrder()
        assertEquals(FilesOrder.OLDEST, vm.state.value.order)
        assertEquals(FilesQuery(kind = FileKind.AUDIO, order = FilesOrder.OLDEST), source.queries.last().second)

        vm.toggleOrder()
        assertEquals(FilesOrder.NEWEST, vm.state.value.order)
        assertEquals(FilesQuery(kind = FileKind.AUDIO), source.queries.last().second)
    }

    @Test
    fun `the date sort is not kept and a library opened again is newest first`() {
        vm().toggleOrder()

        val again = vm()

        assertEquals(FilesOrder.NEWEST, again.state.value.order)
        assertEquals(FilesQuery(), source.queries.last().second)
    }

    @Test
    fun `paging oldest first keeps the order`() {
        source.answers += page(file("a"), next = null)
        source.answers += page(file("b"), next = "c1")
        source.answers += page(file("c"), next = null)
        val vm = vm()

        vm.toggleOrder()
        vm.loadMore()

        assertEquals(FilesQuery(order = FilesOrder.OLDEST, before = "c1"), source.queries.last().second)
        assertEquals(listOf("b", "c"), vm.state.value.list.files.map { it.fileId })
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

    /** Correction N1: the library plays every audio as music, as before; only its icon tells a voice note. */
    @Test
    fun `a voice note played from the library is played as music, as before`() {
        val vm = vm()

        vm.toggleAudio(song.copy(voice = true))

        assertFalse(player.tracks.single().speech)
    }

    /** audio-cascade S3: the next audio is the next newer one with the filters of the list, whatever its sort. */
    @Test
    fun `playing an audio asks to cascade from oldest to newest whatever the sort of the list`() {
        val vm = vm()
        vm.toggleOrigin(FileOrigin.AGENT)
        val expected = CascadeFrom(
            "srv-1",
            FilesQuery(origin = FileOrigin.AGENT, order = FilesOrder.OLDEST),
            mapOf("s1" to TrackLabel("Lisboa", "Lisboa"), "s2" to TrackLabel(null, "Iñaki")),
        )

        assertEquals(FilesOrder.NEWEST, vm.state.value.order)
        vm.toggleAudio(song)
        assertEquals(expected, player.afters.last())

        player.stop()
        vm.toggleOrder()
        assertEquals(FilesOrder.OLDEST, vm.state.value.order)
        vm.toggleAudio(song)
        assertEquals(listOf<CascadeFrom?>(expected, expected), player.afters)
    }

    /** audio-cascade S8: a cascade moving on to the next audio marks its row. */
    @Test
    fun `the audio the cascade moved on to shows as playing`() {
        val vm = vm()
        vm.toggleAudio(song)

        player.moveTo("srv-1/s2/file:m2")

        assertEquals("file:m2", vm.state.value.playing?.key)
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

    // --- live updates (media-library S11) ---------------------------------------------------

    private fun emit(event: ServerEvent, serverId: String = "srv-1") =
        check(source.events.tryEmit(LiveUpdate(serverId, StreamUpdate.Event(event))))

    private fun created(
        session: String,
        vararg attachments: Attachment,
        id: Long? = 40,
        role: String = "assistant",
        at: String? = "2026-12-15T18:00:00+00:00",
    ) = ServerEvent.MessageCreated(session, Message(id, role, "ahí va", at, attachments.toList()), 77)

    private val photo = Attachment("n1", "nueva.jpg", "image/jpeg", 123, 800, 600)
    private fun ids(vm: LibraryViewModel) = vm.state.value.list.files.map { it.fileId }

    @Test
    fun `a voice note that arrives live is a voice note and an audio file is not`() {
        source.answers += page(file("a"))
        val vm = vm()

        val note = Attachment("v1", "voice.m4a", "audio/mp4", 10)
        emit(ServerEvent.MessageCreated("s1", Message(41, "user", "@audio voice.m4a (audio/mp4) at file:v1", null, listOf(note)), 78))
        val song = Attachment("a1", "tema.mp3", "audio/mpeg", 10)
        emit(ServerEvent.MessageCreated("s1", Message(42, "assistant", "@audio tema.mp3 (audio/mpeg) at file:a1", null, listOf(song)), 79))

        val voice = vm.state.value.list.files.associate { it.fileId to it.voice }
        assertEquals(mapOf("a1" to false, "v1" to true, "a" to false), voice)
    }

    @Test
    fun `a message with attachments adds them at the top of the open library`() {
        source.answers += page(file("a"), file("b"))
        val vm = vm()

        emit(created("s1", photo))

        assertEquals(listOf("n1", "a", "b"), ids(vm))
        val added = vm.state.value.list.files.first()
        assertEquals("s1", added.sessionId)
        assertEquals(40L, added.messageId)
        assertEquals("2026-12-15T18:00:00+00:00", added.created)
        assertEquals("nueva.jpg", added.name)
        assertEquals(FileOrigin.AGENT, added.fileOrigin)
        assertEquals(1, source.queries.size)
    }

    @Test
    fun `the origin comes from the attachment, else from who wrote the message`() {
        source.answers += page(file("a"))
        val vm = vm()

        emit(created("s1", photo.copy(fileId = "u1", origin = "usuario"), role = "assistant"))
        emit(created("s1", photo.copy(fileId = "u2"), role = "user", id = 41))
        emit(created("s1", photo.copy(fileId = "u3"), role = "tool", id = 42))

        val byId = vm.state.value.list.files.associateBy { it.fileId }
        assertEquals(FileOrigin.USER, byId.getValue("u1").fileOrigin)
        assertEquals(FileOrigin.USER, byId.getValue("u2").fileOrigin)
        assertNull(byId.getValue("u3").fileOrigin)
    }

    @Test
    fun `without a message time the file takes the current one`() {
        source.answers += page(file("a", created = "2020-01-01T00:00:00+00:00"))
        val vm = vm()

        emit(created("s1", photo, at = null))

        assertEquals("n1", ids(vm).first())
        assertTrue(vm.state.value.list.files.first().createdAt.isAfter(java.time.Instant.parse("2026-01-01T00:00:00Z")))
    }

    @Test
    fun `a created file only enters when it matches the filters`() {
        source.answers += page(file("a"))
        val vm = vm()
        source.answers += page(file("song", mime = "audio/mpeg"))
        vm.setType(FileKind.AUDIO)

        emit(created("s1", photo))
        emit(created("s1", Attachment("t1", "tema.mp3", "audio/mpeg", 5), id = 41))

        assertEquals(listOf("t1", "song"), ids(vm))
    }

    @Test
    fun `a chat library only reacts to its own session`() {
        source.answers += page(file("a"))
        val vm = vm(locked = "s1")

        emit(created("s2", photo))
        assertEquals(listOf("a"), ids(vm))

        emit(created("s1", photo.copy(fileId = "mine")))
        assertEquals(listOf("mine", "a"), ids(vm))
    }

    @Test
    fun `events of another server do not touch the open library`() {
        source.answers += page(file("a"))
        val vm = vm()

        emit(created("s1", photo), serverId = "srv-2")
        emit(ServerEvent.SessionDeleted("s1", 5), serverId = "srv-2")

        assertEquals(listOf("a"), ids(vm))
    }

    @Test
    fun `a message without files, or with one already listed, changes nothing`() {
        source.answers += page(file("a"))
        val vm = vm()

        emit(created("s1"))
        emit(created("s1", photo.copy(fileId = "a")))

        assertEquals(listOf("a"), ids(vm))
    }

    @Test
    fun `a deleted session takes its files out`() {
        source.answers += page(file("a", session = "s1"), file("b", session = "s2"), file("c", session = "s1"))
        val vm = vm()

        emit(ServerEvent.SessionDeleted("s1", 9))

        assertEquals(listOf("b"), ids(vm))
        assertEquals(1, source.queries.size)
    }

    @Test
    fun `a rewind asks the library again from the first page`() {
        source.answers += page(file("a", session = "s1"), file("b", session = "s2"), next = "c1")
        val vm = vm()
        vm.loadMore()
        assertEquals(2, source.queries.size)
        source.answers += page(file("b", session = "s2"), next = null)

        emit(ServerEvent.MessagesTruncated("s1", 12, 9))

        assertEquals(FilesQuery(), source.queries.last().second)
        assertEquals(listOf("b"), ids(vm))
        assertTrue(vm.state.value.endReached())
    }

    @Test
    fun `the rewind refetch keeps what is shown while it loads and when it fails`() {
        source.answers += page(file("a", session = "s1"))
        val vm = vm()
        source.answers += ApiResult.NetworkError(IOException("offline"))

        emit(ServerEvent.MessagesTruncated("s1", 12, 9))

        assertEquals(listOf("a"), ids(vm))
        assertFalse(vm.state.value.loadingMore)
    }

    @Test
    fun `a rewind in another chat is ignored by a chat filter`() {
        source.answers += page(file("a"))
        val vm = vm()
        source.answers += page(file("a"))
        vm.setChat("s1")
        val before = source.queries.size

        emit(ServerEvent.MessagesTruncated("s2", 3, 8))

        assertEquals(before, source.queries.size)
    }

    @Test
    fun `a chat library refetches only for a rewind in its own chat`() {
        source.answers += page(file("a"))
        val vm = vm(locked = "s1")

        emit(ServerEvent.MessagesTruncated("s2", 3, 9))
        assertEquals(1, source.queries.size)
        assertEquals(listOf("a"), ids(vm))

        emit(ServerEvent.MessagesTruncated("s1", 3, 10))
        assertEquals(2, source.queries.size)
        assertEquals(FilesQuery(sessionId = "s1"), source.queries.last().second)
    }

    private fun LibraryState.endReached() = list.endReached

    @Test
    fun `asking again brings what came meanwhile and keeps what is shown until then`() {
        source.answers += page(file("a"))
        val vm = vm()
        source.answers += page(file("b"), file("a"))
        source.gate = CompletableDeferred()

        vm.refresh()

        assertEquals(listOf("a"), vm.state.value.files.map { it.fileId })
        source.gate!!.complete(Unit)
        assertEquals(listOf("b", "a"), vm.state.value.files.map { it.fileId })
    }

    @Test
    fun `asking again while the first page is on its way does not leave it loading for ever`() {
        source.gate = CompletableDeferred()
        val vm = vm()
        source.answers += ApiResult.NetworkError(java.io.IOException("cut"))

        vm.refresh()
        source.gate!!.complete(Unit)

        assertFalse(vm.state.value.loading)
        assertEquals(LibraryProblem.LoadFailed, vm.state.value.problem)
    }

    @Test
    fun `a thumbnail waits for its turn, and one already here does not`() = runBlocking {
        val asked = mutableListOf<String>()
        thumbnailTurn = { asked += it }
        val vm = vm()

        assertNotNull(vm.thumbnail(file("a")).load())
        assertNotNull(vm.thumbnail(file("a")).load())

        assertEquals(listOf("srv-1"), asked)
        assertEquals(listOf("srv-1/a"), source.thumbs)
    }

    @Test
    fun `a page on its way when it is asked again comes after all`() {
        for (again in listOf(ApiResult.Ok(FilesPage(listOf(file("a")), "c1")), ApiResult.NetworkError(IOException("cut")))) {
            source.queries.clear()
            source.answers += ApiResult.Ok(FilesPage(listOf(file("a")), "c1"))
            val vm = vm()
            source.gate = CompletableDeferred()
            source.answers += ApiResult.Ok(FilesPage(listOf(file("lost")), null))
            vm.loadMore()

            // Heard twice in a row, as when the connection comes and goes.
            source.answers += again
            vm.refresh()
            source.answers += again
            vm.refresh()
            source.answers += ApiResult.Ok(FilesPage(listOf(file("b")), null))
            source.gate!!.complete(Unit)

            assertEquals(listOf("a", "b"), vm.state.value.files.map { it.fileId })
            assertEquals(listOf(null, "c1", null, null, "c1"), source.queries.map { it.second.before })
            assertFalse(vm.state.value.loadingMore)
            source.gate = null
        }
    }

    @Test
    fun `a page asked for while it is asked again waits for the new first page`() {
        source.answers += page(file("b"), next = "old")
        val vm = vm()
        source.gate = CompletableDeferred()
        source.answers += page(file("a"), next = "new")
        vm.refresh()
        vm.loadMore()

        source.answers += page(file("b"), next = null)
        source.gate!!.complete(Unit)

        assertEquals(listOf("a", "b"), ids(vm))
        assertEquals(listOf(null, null, "new"), source.queries.map { it.second.before })
    }
}
