package dev.inaki.app.ui.chat

import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.app.ui.share.SharedFile
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Attachment
import dev.inaki.core.api.DownloadedFile
import dev.inaki.core.api.DownloadedFileInfo
import dev.inaki.app.data.media.MediaCache
import dev.inaki.app.data.media.MediaKey
import dev.inaki.app.data.media.MediaPin
import dev.inaki.app.playback.AudioPlayback
import dev.inaki.app.playback.AudioPlayer
import dev.inaki.app.playback.AudioProgress
import dev.inaki.app.playback.AudioTrack
import dev.inaki.app.playback.CascadeFrom
import dev.inaki.app.playback.TrackLabel
import dev.inaki.core.api.FilesOrder
import dev.inaki.core.api.FilesQuery
import java.io.File
import dev.inaki.core.api.Message
import dev.inaki.core.api.MessagePage
import dev.inaki.core.api.SendResult
import dev.inaki.core.api.SendState
import dev.inaki.core.api.Session
import dev.inaki.core.api.Upload
import dev.inaki.core.api.UserDevice
import okhttp3.RequestBody.Companion.toRequestBody
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.outbox.QueuedFile
import dev.inaki.core.outbox.QueueEditor
import dev.inaki.core.outbox.QueuedMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.StateFlow
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import org.junit.Rule
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private class FakeSource : ChatSource {
        override val serverId = "srv"
        override val sessionId = "s1"
        val pages = ArrayDeque<ApiResult<MessagePage>>()
        val pageCursors = mutableListOf<Long?>()
        var sendAnswer: CompletableDeferred<ApiResult<SendResult>>? = null
        val sent = mutableListOf<String>()
        val reads = mutableListOf<Long>()
        val cancels = mutableListOf<Unit>()
        var cancelAnswer: ApiResult<Boolean> = ApiResult.Ok(true)
        /** Set to hold the answer to a stop until it completes. */
        var cancelGate: CompletableDeferred<Unit>? = null
        val deletes = mutableListOf<Boolean?>()
        val deleteAnswers = ArrayDeque<ApiResult<Boolean>>()
        val renames = mutableListOf<String>()
        var renameAnswer: Session? = null
        var unreadMarks = 0
        var markUnreadAnswer = true
        var markUnreadGate: CompletableDeferred<Unit>? = null
        var opened = 0
        override suspend fun markOpened() {
            opened++
        }
        /** Whether the session reads as unread when the chat opens (first-unread S2). */
        var unread = false
        override suspend fun readsUnread() = unread
        override suspend fun markUnread(): Boolean {
            unreadMarks++
            markUnreadGate?.await()
            return markUnreadAnswer
        }
        override suspend fun rename(title: String): Session? {
            renames += title
            return renameAnswer
        }
        var session: Session? = null
        var lastSeq: Long? = null
        override val events = MutableSharedFlow<ServerEvent>(extraBufferCapacity = 16)
        override val reconnected = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        override val queued = MutableStateFlow<List<QueuedMessage>>(emptyList())
        val cancelledQueued = mutableListOf<Long>()

        /** Set to make keeping a message's files fail, as an unreadable share would. */
        var keepFails = false
        override suspend fun queue(text: String, files: List<Upload>, voice: Upload?) {
            if (keepFails && (files.isNotEmpty() || voice != null)) throw IOException("cannot read")
            val kept = files.map { QueuedFile(it.fileName, it.mimeType) } +
                listOfNotNull(voice?.let { QueuedFile(it.fileName, it.mimeType, voice = true) })
            queued.value += QueuedMessage(queued.value.size + 1L, "srv", sessionId, text, 0, files = kept)
        }
        val retriedQueued = mutableListOf<Long>()
        override suspend fun retryQueued(id: Long) {
            retriedQueued += id
            queued.value = queued.value.map { if (it.id == id) it.copy(failure = null) else it }
        }
        override suspend fun cancelQueued(id: Long) {
            cancelledQueued += id
            queued.value = queued.value.filterNot { it.id == id }
        }
        var userDevices: List<UserDevice>? = emptyList()
        var chosenDevices: Set<String> = emptySet()
        var keepsDevices = true
        override suspend fun devices() = userDevices
        override suspend fun chosenDevices() = chosenDevices
        override suspend fun chooseDevices(ids: Set<String>) = ids.takeIf { keepsDevices }?.also { chosenDevices = it }
        var tells: Boolean? = null
        override suspend fun tellsRead() = tells
        val edits = mutableListOf<String>()
        /** What beginning an edit answers; the messages taken back leave the copy and wait in [queued], as in the real one. */
        var editAnswer: QueueEditor.Edit? = null
        var editGate: CompletableDeferred<Unit>? = null
        override suspend fun beginEdit(clientMessageId: String): QueueEditor.Edit {
            edits += "begin $clientMessageId"
            editGate?.await()
            editAnswer?.let { return it }
            val from = queued.value.first { it.clientMessageId == clientMessageId }
            val back = queued.value.filter { it.id >= from.id }.map { it.clientMessageId }
            queued.value = queued.value.map { if (it.id >= from.id) it.copy(onServer = false) else it }
            copy.messages.value = copy.messages.value.let { kept -> kept.copy(messages = kept.messages.filterNot { it.clientMessageId != null && it.clientMessageId in back }) }
            return QueueEditor.Edit.Open(from.text)
        }
        var saveAnswer = true
        override suspend fun saveEdit(clientMessageId: String, text: String): Boolean {
            edits += "save $clientMessageId $text"
            return saveAnswer
        }
        override fun cancelEdit() {
            edits += "cancel"
        }

        override suspend fun session() = session
        override suspend fun lastSeq() = lastSeq
        val copy = FakeCopy()
        /** Set to hold a reading of the copy, with what it held when it began. */
        var readGate: CompletableDeferred<Unit>? = null
        override val messages = flow {
            val now = copy.messages.value
            readGate?.await()
            emit(now)
            emitAll(copy.messages)
        }
        /** Set to hold the next page request until it completes. */
        var pageGate: CompletableDeferred<Unit>? = null
        var caughtUp = 0
        /** With no page queued the server has nothing new. */
        override suspend fun catchUp(): ApiResult<Unit> {
            caughtUp++
            return if (pages.isEmpty()) ApiResult.Ok(Unit) else copy.catchUp { page(null) }
        }
        override suspend fun olderPage(before: Long) = page(before).also { if (it is ApiResult.Ok) keepOlder(before, it.value) }
        override suspend fun keepOlder(before: Long, page: MessagePage) = copy.keepOlder(before, page)
        private suspend fun page(before: Long?): ApiResult<MessagePage> {
            pageCursors += before
            pageGate?.await()
            return pages.removeFirst()
        }
        val aroundPages = ArrayDeque<ApiResult<MessagePage>>()
        val afterPages = ArrayDeque<ApiResult<MessagePage>>()
        val arounds = mutableListOf<Long>()
        val afters = mutableListOf<Long>()
        override suspend fun pageAround(messageId: Long): ApiResult<MessagePage> {
            arounds += messageId
            return aroundPages.removeFirst()
        }
        override suspend fun pageAfter(messageId: Long): ApiResult<MessagePage> {
            afters += messageId
            return afterPages.removeFirst()
        }
        val rewinds = mutableListOf<Pair<String, Long>>()
        var rewindAnswer: ApiResult<SendResult> = ApiResult.Ok(SendResult(SendState.STARTED))
        var rewindGate: CompletableDeferred<ApiResult<SendResult>>? = null
        override suspend fun sendRewind(text: String, fromId: Long): ApiResult<SendResult> {
            rewinds += text to fromId
            return rewindGate?.await() ?: rewindAnswer
        }
        val droppedFrom = mutableListOf<Long>()
        override suspend fun dropFrom(fromId: Long) {
            droppedFrom += fromId
            copy.dropFrom(fromId)
        }
        val voices = mutableListOf<Upload>()
        var voiceAnswer: ApiResult<SendResult> = ApiResult.Ok(SendResult(SendState.STARTED))
        val shared = mutableListOf<Pair<String, List<String>>>()
        var sharedAnswer: ApiResult<SendResult> = ApiResult.Ok(SendResult(SendState.STARTED))
        /** Like the real one: stored first, so a send without network leaves it in the queue. */
        override suspend fun send(text: String, files: List<Upload>, voice: Upload?, clientMessageId: String, wanted: () -> Boolean): ApiResult<SendResult> {
            this.wanted = wanted
            if (keepFails && (files.isNotEmpty() || voice != null)) throw IOException("cannot read")
            val answer = when {
                voice != null -> voiceAnswer.also { voices += voice }
                files.isNotEmpty() -> sharedAnswer.also { shared += text to files.map { it.fileName } }
                else -> {
                    sent += text
                    sendAnswer?.await() ?: ApiResult.Ok(SendResult(SendState.STARTED))
                }
            }
            if (answer is ApiResult.NetworkError) queue(text, files, voice)
            return answer
        }
        var wanted: () -> Boolean = { true }
        val downloads = mutableListOf<String>()
        var downloadAnswer: ApiResult<DownloadedFile> = ApiResult.Ok(DownloadedFile("audio/mp4", "voz.m4a", byteArrayOf(9, 9)))
        /** Set to hold downloads until it completes. */
        var downloadGate: CompletableDeferred<Unit>? = null
        override suspend fun downloadTo(fileId: String, target: File): ApiResult<DownloadedFileInfo> {
            downloads += fileId
            downloadGate?.await()
            return when (val answer = downloadAnswer) {
                is ApiResult.Ok -> {
                    target.writeBytes(answer.value.bytes)
                    ApiResult.Ok(DownloadedFileInfo(answer.value.mimeType, answer.value.fileName, answer.value.bytes.size.toLong()))
                }
                is ApiResult.HttpError -> answer
                is ApiResult.NetworkError -> answer
            }
        }
        override suspend fun markRead(seq: Long): ApiResult<Int> {
            reads += seq
            return ApiResult.Ok(0)
        }
        override suspend fun cancel(): ApiResult<Boolean> {
            cancels += Unit
            cancelGate?.await()
            return cancelAnswer
        }
        override suspend fun delete(consolidate: Boolean?): ApiResult<Boolean> {
            deletes += consolidate
            return deleteAnswers.removeFirst()
        }
    }

    private val source = FakeSource()
    private var now = 1_000L

    @get:org.junit.Rule
    val folder = org.junit.rules.TemporaryFolder()

    private val mediaLimit = kotlinx.coroutines.flow.MutableStateFlow<Long?>(null)
    private val media by lazy {
        MediaCache(
            root = File(folder.root, "media"),
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined),
            limitBytes = mediaLimit,
            io = kotlinx.coroutines.Dispatchers.Unconfined,
        )
    }

    private fun message(id: Long?, role: String, content: String, attachments: List<Attachment> = emptyList()) =
        Message(id, role, content, "2026-12-03T10:00:00+00:00", attachments)

    private fun session(unread: Int = 0, working: Boolean = false) =
        Session("s1", "inaki", Session.KIND_PERSISTENT, "Asturias", "a", "a", unread, working)

    private val picked = FakePickedFiles()

    private class FakeReadMark(var mark: Long? = null) : ReadMark {
        val written = mutableListOf<Long>()
        override suspend fun read() = mark
        override suspend fun write(messageId: Long) {
            written += messageId
            mark = messageId
        }
    }

    private val readMark = FakeReadMark()

    private val inSight = kotlinx.coroutines.flow.MutableStateFlow(true)

    private fun vm(title: String? = "Asturias", focus: Long? = null) =
        ChatViewModel(title, source, clock = { now }, picked = picked, focus = focus, readMark = readMark, inSight = inSight)

    private fun ChatViewModel.texts() = state.value.messages.map { it.text }

    private fun emit(event: ServerEvent) {
        source.copy.apply(event, "s1")
        check(source.events.tryEmit(event))
    }

    private fun page(vararg newestFirst: Message, next: Long? = null) =
        ApiResult.Ok(MessagePage(newestFirst.toList(), next))

    // --- devices (client-declared-tools S5) ---------------------------------------------

    private val phone = UserDevice("phone", "Pixel", "android", connected = true, tools = listOf("get_location"))

    @Test
    fun `the devices of the chat come as it opens, and again on reconnecting`() {
        source.userDevices = null
        val vm = vm()
        assertEquals(ChatDevices(), vm.state.value.devices)

        source.userDevices = listOf(phone)
        source.chosenDevices = setOf("phone")
        source.reconnected.tryEmit(Unit)

        assertEquals(listOf(phone), vm.state.value.devices.using)
    }

    @Test
    fun `a device is chosen for this chat, and one that could not be kept is said`() {
        source.userDevices = listOf(phone)
        val vm = vm()

        vm.chooseDevice("phone", true)
        assertEquals(setOf("phone"), source.chosenDevices)
        assertNull(vm.state.value.problem)

        source.keepsDevices = false
        vm.chooseDevice("phone", false)
        assertEquals(setOf("phone"), vm.state.value.devices.chosen)
        assertEquals(ChatProblem.DevicesNotKept, vm.state.value.problem)
    }

    // --- opening -----------------------------------------------------------------------

    @Test
    fun `opening shows the conversation oldest first, without the tool trail`() {
        source.pages += page(
            message(4, "assistant", "Encontré tres casas"),
            message(3, "tool_result", "{...}"),
            message(2, "assistant", ""),
            message(1, "user", "Busca casas rurales"),
        )

        val vm = vm()

        assertEquals(listOf("Busca casas rurales", "Encontré tres casas"), vm.texts())
        assertEquals(listOf(ChatRole.USER, ChatRole.AGENT), vm.state.value.messages.map { it.role })
        assertFalse(vm.state.value.loading)
        assertEquals(listOf<Long?>(null), source.pageCursors)
    }

    @Test
    fun `a message with only attachments is still shown`() {
        val photo = Attachment("f1", "casa.jpg", "image/jpeg", 10)
        source.pages += page(message(1, "user", "", listOf(photo)))

        assertEquals(listOf(photo), vm().state.value.messages.single().attachments)
    }

    @Test
    fun `older pages are prepended until there are no more`() {
        source.pages += page(message(3, "user", "c"), next = 3)
        source.pages += page(message(2, "assistant", "b"), message(1, "user", "a"))
        val vm = vm()

        vm.loadOlder()
        vm.loadOlder()

        assertEquals(listOf("a", "b", "c"), vm.texts())
        assertEquals(listOf<Long?>(null, 3), source.pageCursors)
    }

    /** Offline history S3: without the server the kept copy is still there to read. */
    @Test
    fun `without the server the kept messages are shown and the failure is told`() {
        source.copy.holds(message(1, "user", "hola"), message(2, "assistant", "qué tal"))
        source.pages += ApiResult.NetworkError(IOException("offline"))

        val vm = vm()

        assertEquals(listOf("hola", "qué tal"), vm.texts())
        assertEquals(listOf(1L, 2L), vm.state.value.messages.map { it.id })
        assertEquals(ChatProblem.LoadFailed, vm.state.value.problem)
        assertEquals(false, vm.state.value.loading)
    }

    /** Offline history S3, S4: the server's page replaces the kept copy and is kept in turn. */
    @Test
    fun `the copy brought up to date replaces the one shown at once`() {
        source.copy.holds(message(1, "user", "viejo"))
        val newestFirst = listOf(message(3, "assistant", "b"), message(2, "user", "a"))
        source.pages += ApiResult.Ok(MessagePage(newestFirst, 2))

        val vm = vm()

        assertEquals(listOf("a", "b"), vm.texts())
        assertEquals(2L, vm.state.value.olderCursor)
        assertNull(vm.state.value.problem)
    }

    /** Offline history S4: older pages loaded by scrolling are kept too. */
    @Test
    fun `older history goes before what is shown`() {
        source.pages += ApiResult.Ok(MessagePage(listOf(message(3, "user", "c")), 3))
        val older = listOf(message(2, "assistant", "b"), message(1, "user", "a"))
        source.pages += ApiResult.Ok(MessagePage(older, null))
        val vm = vm()

        vm.loadOlder()

        assertEquals(listOf("a", "b", "c"), vm.texts())
    }

    /** Offline history S5: when the stream comes back the open chat reloads its newest page and keeps it. */
    @Test
    fun `a reconnect brings the open chat up to date`() {
        source.copy.holds(message(1, "user", "hola"), hasOlder = true)
        source.pages += ApiResult.NetworkError(IOException("offline"))
        val vm = vm()
        val fresh = listOf(message(2, "assistant", "te escribí"), message(1, "user", "hola"))
        source.pages += ApiResult.Ok(MessagePage(fresh, 1))

        check(source.reconnected.tryEmit(Unit))

        assertEquals(listOf("hola", "te escribí"), vm.texts())
        assertNull(vm.state.value.problem)
        assertEquals(1L, vm.state.value.olderCursor)
    }

    @Test
    fun `a page that fails to load says so and can be retried`() {
        source.pages += ApiResult.NetworkError(IOException("x"))
        source.pages += page(message(1, "user", "a"))
        val vm = vm()
        assertEquals(ChatProblem.LoadFailed, vm.state.value.problem)

        vm.retry()

        assertEquals(listOf("a"), vm.texts())
        assertNull(vm.state.value.problem)
    }

    @Test
    fun `opening a session marks it read once its messages are loaded`() {
        source.pages += page()

        vm()

        assertEquals(1, source.opened)
    }

    @Test
    fun `opening a session the agent is working on shows it working`() {
        source.session = session(working = true)
        source.pages += page()

        assertEquals(now, vm().state.value.turn!!.startedAt)
    }

    // --- sending -----------------------------------------------------------------------

    @Test
    fun `a sent message shows at once and is not duplicated when the server echoes it`() {
        source.pages += page()
        val vm = vm()

        vm.setDraft("  Y que admita perros ")
        vm.send()

        assertEquals("", vm.state.value.draft)
        assertEquals(listOf("Y que admita perros"), source.sent)
        assertTrue(vm.state.value.messages.single().pending)

        // An echo without an id (an older server): the copy is asked for.
        source.pages += page(message(1, "user", "Y que admita perros"))
        emit(ServerEvent.MessageCreated("s1", message(null, "user", "Y que admita perros"), 10))

        assertEquals(listOf("Y que admita perros"), vm.texts())
        assertFalse(vm.state.value.messages.single().pending)
    }

    // --- voice notes (S11) -----------------------------------------------------------------

    private val note = Upload("voz.m4a", "audio/mp4", byteArrayOf(1, 2).toRequestBody())
    private val noteContent = "@audio voz.m4a (audio/mp4) at file:f1\n@transcription: busca casas rurales"

    /** S11, CA-9: the note shows at once and the server's copy brings its transcription. */
    @Test
    fun `a voice note shows at once and the server's copy adds its transcription`() {
        source.pages += page()
        val vm = vm()

        vm.sendVoice(note)

        assertEquals(listOf(note), source.voices)
        val pending = vm.state.value.messages.single()
        assertTrue(pending.pending && pending.voice)

        emit(ServerEvent.MessageCreated("s1", message(7, "user", noteContent), 10))

        val shown = vm.state.value.messages.single()
        assertFalse(shown.pending)
        assertTrue(shown.voice)
        assertEquals("busca casas rurales", shown.transcription)
        assertEquals("", shown.text)
    }

    /** S11: a voice note in the history shows as audio with its transcription, not as markers. */
    @Test
    fun `a voice note in the history shows its transcription`() {
        source.pages += page(message(1, "user", "$noteContent\n@caption: en Asturias"))

        val bubble = vm().state.value.messages.single()

        assertTrue(bubble.voice)
        assertEquals("busca casas rurales", bubble.transcription)
        assertEquals("en Asturias", bubble.text)
    }

    /** The app-wide player: it holds one track, owns its pin, and its state is what the chat shows. */
    private class FakePlayer : AudioPlayer {
        val played = mutableListOf<List<Byte>>()
        val tracks = mutableListOf<AudioTrack>()
        var stops = 0
        var resumes = 0
        var pauses = 0
        val seeks = mutableListOf<Long>()
        var position = 0L
        var accepts = true

        /** While set, [play] waits for it, as the real player does while it connects to the service. */
        var connecting: kotlinx.coroutines.CompletableDeferred<Unit>? = null
        private val state = MutableStateFlow<AudioPlayback?>(null)
        private var held: MediaPin? = null
        override val current: StateFlow<AudioPlayback?> = state

        val afters = mutableListOf<CascadeFrom?>()

        override suspend fun play(track: AudioTrack, after: CascadeFrom?): Boolean {
            afters += after
            return play(track)
        }

        override suspend fun play(track: AudioTrack): Boolean {
            connecting?.await()
            if (!accepts) {
                track.pin.close()
                return false
            }
            held?.close()
            held = track.pin
            played += track.file.readBytes().toList()
            tracks += track
            state.value = AudioPlayback(track.id, playing = true)
            return true
        }

        override fun resume() {
            resumes++
            state.value = state.value?.copy(playing = true)
        }

        override fun stop() {
            stops++
            end()
        }

        /** The track ended on its own, or the notification was dismissed. */
        fun end() {
            held?.close()
            held = null
            state.value = null
        }

        /** The chat's pause button, and the notification's. */
        override fun pause() {
            pauses++
            state.value = state.value?.copy(playing = false)
        }

        override fun seekTo(positionMs: Long) {
            seeks += positionMs
            position = positionMs
        }

        override fun progress(): AudioProgress? = state.value?.let { AudioProgress(position, 9_000) }

        /** Another chat's track is loaded. */
        fun loadOther(id: String) {
            state.value = AudioPlayback(id, playing = true)
        }
    }

    private val player = FakePlayer()
    private val audio = Attachment("f1", "voz.m4a", "audio/mp4", 2)

    private fun voiceVm(vararg newestFirst: Message): ChatViewModel {
        source.pages += page(*newestFirst)
        return ChatViewModel("Asturias", source, clock = { now }, player = player, media = media)
    }

    /** CA-9: the bubble plays its audio, fetched from the server once. */
    @Test
    fun `a voice note plays its audio and fetches it once`() {
        val vm = voiceVm(message(1, "user", noteContent, listOf(audio)))
        val key = vm.state.value.messages.single().key

        vm.toggleVoice(key)
        assertEquals(VoicePlayback("file:f1", loading = false), vm.state.value.voice)
        player.end()
        assertNull(vm.state.value.voice, "it ended")

        vm.toggleVoice(key)

        assertEquals(listOf("f1"), source.downloads)
        assertEquals(listOf(listOf<Byte>(9, 9), listOf<Byte>(9, 9)), player.played)
    }

    /** A voice note is speech for the system's audio handling; an audio file the agent sends is music. */
    @Test
    fun `voice notes are played as speech and audio files as music`() {
        val vm = mediaVm(message(1, "user", noteContent, listOf(audio)), message(2, "assistant", "escuchá", listOf(song)))
        val note = vm.state.value.messages.first { it.id == 1L }.key

        vm.toggleVoice(note)
        vm.toggleAudio(song)

        assertEquals(listOf(true, false), player.tracks.map { it.speech })
    }

    /** Tapping the playing note pauses it: it stays loaded, where it was. */
    @Test
    fun `tapping the playing note pauses it`() {
        val vm = voiceVm(message(1, "user", noteContent, listOf(audio)))
        val key = vm.state.value.messages.single().key
        vm.toggleVoice(key)

        vm.toggleVoice(key)

        assertEquals(VoicePlayback("file:f1", loading = false, paused = true), vm.state.value.voice)
        assertEquals(1, player.pauses)
        assertEquals(0, player.stops)
    }

    /** The stop button unloads the note, playing or paused. */
    @Test
    fun `stopping unloads the note`() {
        val vm = voiceVm(message(1, "user", noteContent, listOf(audio)))
        val key = vm.state.value.messages.single().key
        vm.toggleVoice(key)

        vm.stopPlayback()

        assertNull(vm.state.value.voice)
        assertEquals(1, player.stops)
    }

    /** The slider: the chat reads where its track is, and moves it. */
    @Test
    fun `the loaded note can be read and moved`() {
        val vm = voiceVm(message(1, "user", noteContent, listOf(audio)))
        assertNull(vm.playbackProgress(), "nothing loaded")
        vm.toggleVoice(vm.state.value.messages.single().key)

        vm.seekPlayback(5_000)

        assertEquals(listOf(5_000L), player.seeks)
        assertEquals(AudioProgress(5_000, 9_000), vm.playbackProgress())
    }

    /** What another chat plays is not this chat's to stop, move or show. */
    @Test
    fun `another chat's track is left alone`() {
        val vm = voiceVm(message(1, "user", noteContent, listOf(audio)))
        player.loadOther("srv/other/k9")

        vm.stopPlayback()
        vm.seekPlayback(5_000)

        assertEquals(0, player.stops)
        assertEquals(emptyList(), player.seeks)
        assertNull(vm.playbackProgress())
    }

    /** CA-9: one note at a time: playing another stops the first. */
    @Test
    fun `playing another note stops the first`() {
        val other = Attachment("f2", "otra.m4a", "audio/mp4", 2)
        val vm = voiceVm(message(2, "user", noteContent, listOf(other)), message(1, "user", noteContent, listOf(audio)))
        val (first, second) = vm.state.value.messages.map { it.key }
        vm.toggleVoice(first)

        vm.toggleVoice(second)

        assertEquals(VoicePlayback("file:f2", loading = false), vm.state.value.voice)
        assertEquals(listOf("f1", "f2"), source.downloads)
        player.end()
        assertNull(vm.state.value.voice)
    }

    /** S8: the notification's pause shows in the chat as a paused note; a tap resumes it. */
    @Test
    fun `a note paused from the notification can be resumed from the chat`() {
        val vm = voiceVm(message(1, "user", noteContent, listOf(audio)))
        val key = vm.state.value.messages.single().key
        vm.toggleVoice(key)

        player.pause()
        assertEquals(VoicePlayback("file:f1", loading = false, paused = true), vm.state.value.voice)
        vm.toggleVoice(key)

        assertEquals(1, player.resumes)
        assertEquals(0, player.stops)
        assertEquals(VoicePlayback("file:f1", loading = false), vm.state.value.voice)
        assertEquals(1, player.played.size, "resumed, not played again")
    }

    /** S7: audio of another chat playing is not this chat's: nothing shows as playing here. */
    @Test
    fun `audio of another session does not show as playing here`() {
        val vm = voiceVm(message(1, "user", noteContent, listOf(audio)))

        player.loadOther("srv/other-session/m1")

        assertNull(vm.state.value.voice)
    }

    /** S8: the notification says the file's name and the session, and opens this chat. */
    @Test
    fun `the track carries the file name, the session and the chat to open`() {
        val vm = voiceVm(message(1, "user", noteContent, listOf(audio)))

        vm.toggleVoice(vm.state.value.messages.single().key, subtitle = "Asturias trip")

        val track = player.tracks.single()
        assertEquals("voz.m4a", track.title)
        assertEquals("Asturias trip", track.subtitle)
        assertEquals(dev.inaki.app.playback.ChatTarget("srv", "s1", "Asturias"), track.chat)
        assertEquals("srv/s1/file:f1", track.id)
        assertEquals(1L, track.messageId)
    }

    /** S7: a player that cannot play says so, and the file is not left pinned. */
    @Test
    fun `a player that cannot play says so`() {
        player.accepts = false
        val vm = voiceVm(message(1, "user", noteContent, listOf(audio)))

        vm.toggleVoice(vm.state.value.messages.single().key)

        assertEquals(ChatProblem.VoicePlaybackFailed, vm.state.value.problem)
        assertNull(vm.state.value.voice)
    }

    /** CA-9: audio that cannot be fetched says so and plays nothing. */
    @Test
    fun `audio that cannot be fetched says so`() {
        source.downloadAnswer = ApiResult.NetworkError(IOException("x"))
        val vm = voiceVm(message(1, "user", noteContent, listOf(audio)))

        vm.toggleVoice(vm.state.value.messages.single().key)

        assertEquals(ChatProblem.VoicePlaybackFailed, vm.state.value.problem)
        assertNull(vm.state.value.voice)
        assertEquals(emptyList(), player.played)
    }

    /** S7: the audio goes on in the background: leaving the chat does not stop it. */
    @Test
    fun `leaving the chat keeps the note playing`() {
        source.pages += page(message(1, "user", noteContent, listOf(audio)))
        val store = ViewModelStore()
        val vm = ViewModelProvider.create(store, viewModelFactory {
            initializer { ChatViewModel("Asturias", source, clock = { now }, player = player, media = media) }
        })[ChatViewModel::class]
        vm.toggleVoice(vm.state.value.messages.single().key)

        store.clear()

        assertEquals(0, player.stops)
        assertNotNull(player.current.value)
    }

    /** audio-cascade S8: what a cascade plays in this chat shows on its bubble, by file. */
    @Test
    fun `a track of this chat started by the cascade shows as playing`() {
        val vm = voiceVm(message(1, "user", noteContent, listOf(audio)))

        player.loadOther("srv/s1/file:f1")

        assertEquals(VoicePlayback("file:f1", loading = false), vm.state.value.voice)
    }

    /** audio-cascade S2: the chat asks the player to go on through the session's audios, oldest first. */
    @Test
    fun `playing an audio asks to cascade through the session's audios oldest first`() {
        val vm = mediaVm(message(1, "user", noteContent, listOf(audio)), message(2, "assistant", "escuchá", listOf(song)))

        vm.toggleVoice(vm.state.value.messages.first { it.id == 1L }.key, subtitle = "Asturias trip")
        vm.toggleAudio(song)

        val expected = CascadeFrom("srv", FilesQuery(sessionId = "s1", order = FilesOrder.OLDEST), mapOf("s1" to TrackLabel("Asturias", "Asturias trip")))
        assertEquals(expected, player.afters.first())
        assertEquals("srv/s1/file:${song.fileId}", player.tracks.last().id)
    }

    /** S11: the server kept the audio without a turn (`depositado` + `aviso`): say why. */
    @Test
    fun `a voice note kept without a turn says why`() {
        source.pages += page()
        source.voiceAnswer = ApiResult.Ok(SendResult(SendState.DEPOSITED, warning = "transcripcion_fallida"))
        val vm = vm()

        vm.sendVoice(note)

        assertEquals(ChatProblem.VoiceNotTranscribed("transcripcion_fallida"), vm.state.value.problem)
        assertTrue(vm.state.value.messages.single().voice)
    }

    /** S11: a voice note the server refused is not shown as sent. */
    @Test
    fun `a voice note the server refused says so`() {
        source.pages += page()
        source.voiceAnswer = ApiResult.HttpError(413, "fichero_demasiado_grande", "")
        val vm = vm()

        vm.sendVoice(note)

        assertEquals(emptyList(), vm.state.value.messages)
        assertEquals(emptyList(), vm.state.value.queued)
        assertIs<ChatProblem.SendFailed>(vm.state.value.problem)
        // What was said is not lost: the screen may put it back.
        val another = Upload(note.fileName, note.mimeType, note.body)
        vm.sendVoice(another)
        assertEquals(listOf(note, another), vm.state.value.returnedVoices)
        vm.voicesReturned(listOf(note))
        assertEquals(listOf(another), vm.state.value.returnedVoices)
    }

    /** S16: a voice note recorded without network waits on the device, like text. */
    @Test
    fun `a voice note sent without network is queued as pending`() {
        source.pages += page()
        source.voiceAnswer = ApiResult.NetworkError(IOException("x"))
        val vm = vm()

        vm.sendVoice(note)

        assertEquals(emptyList(), vm.state.value.messages)
        val queued = vm.state.value.queued.single()
        assertEquals(listOf(QueuedFile(note.fileName, note.mimeType, voice = true)), queued.files)
        assertNull(vm.state.value.problem)
    }

    /** S16: while earlier messages wait for the network, a voice note waits behind them, in order. */
    @Test
    fun `a voice note recorded while others wait is queued behind them`() {
        source.pages += page()
        source.queued.value = listOf(QueuedMessage(7, "srv", "s1", "antes", 0))
        val vm = vm()

        vm.sendVoice(note)

        assertEquals(emptyList(), source.voices)
        assertEquals(listOf(emptyList(), listOf(true)), vm.state.value.queued.map { q -> q.files.map { it.voice } })
        assertEquals(emptyList(), vm.state.value.messages)
    }

    // --- shared from another app (S12) -------------------------------------------------------

    private val photo = SharedFile("content://media/1", "IMG_2041.jpg", "image/jpeg", 1)

    /** RF-I6, RF-I5: a share shows at once with its files; the server's copy confirms it. */
    @Test
    fun `a share shows at once with its files and the server's copy confirms it`() {
        source.pages += page()
        val vm = vm()

        vm.sendShared("mirá esto", listOf(photo))

        assertEquals(listOf("mirá esto" to listOf("IMG_2041.jpg")), source.shared)
        val pending = vm.state.value.messages.single()
        assertTrue(pending.pending)
        assertEquals(listOf("IMG_2041.jpg"), pending.attachments.map { it.name })

        val stored = Attachment("f9", "IMG_2041.jpg", "image/jpeg", 1)
        emit(ServerEvent.MessageCreated("s1", message(8, "user", "@image IMG_2041.jpg (image/jpeg) at file:f9\n@caption: mirá esto", listOf(stored)), 11))

        val shown = vm.state.value.messages.single()
        assertFalse(shown.pending)
        assertEquals("mirá esto", shown.text)
        assertEquals(listOf(stored), shown.attachments)
    }

    /** RF-I6: a shared link alone is a text message, so it can wait for the network like one. */
    @Test
    fun `a shared text alone is sent as a message and keeps the draft`() {
        source.pages += page()
        val vm = vm()
        vm.setDraft("a medias")

        vm.sendShared(" https://ejemplo.com ", emptyList())

        assertEquals(listOf("https://ejemplo.com"), source.sent)
        assertEquals(emptyList(), source.shared)
        assertEquals("a medias", vm.state.value.draft)
    }

    /** RF-I6: a share the server refused is not lost silently: its text returns. */
    @Test
    fun `a share the server refused returns its text and says so`() {
        source.pages += page()
        source.sharedAnswer = ApiResult.HttpError(413, "fichero_demasiado_grande", "")
        val vm = vm()

        vm.sendShared("mirá esto", listOf(photo))

        assertEquals(emptyList(), vm.state.value.messages)
        assertEquals(emptyList(), vm.state.value.queued)
        assertEquals("mirá esto", vm.state.value.draft)
        assertIs<ChatProblem.SendFailed>(vm.state.value.problem)
        // The selection comes back too, so the person can drop the file that was refused.
        assertEquals(listOf(photo), vm.state.value.returnedFiles)
        assertEquals(emptyList(), picked.released)

        vm.filesReturned()
        assertEquals(emptyList(), vm.state.value.returnedFiles)
    }

    @Test
    fun `a text that comes back while another is written is kept apart`() {
        source.pages += page()
        source.sharedAnswer = ApiResult.HttpError(413, "fichero_demasiado_grande", "")
        val vm = vm()
        vm.setDraft("a medias")

        vm.sendShared("mirá esto", listOf(photo))
        vm.sendShared("", listOf(photo))

        assertEquals("a medias", vm.state.value.draft)
        assertEquals(listOf("mirá esto"), vm.state.value.returnedTexts)
        vm.textsReturned(listOf("mirá esto"))
        assertEquals(emptyList(), vm.state.value.returnedTexts)
    }

    /** R1-001: once the server has the files the chat lets them go (a camera shot is deleted). */
    @Test
    fun `files the server took are let go`() {
        source.pages += page()
        val vm = vm()

        vm.sendShared("mirá esto", listOf(photo))

        assertEquals(listOf(photo), picked.released)
        assertEquals(emptyList(), vm.state.value.returnedFiles)
    }

    /** S16: a share made without network waits on the device with its files and text. */
    @Test
    fun `a share sent without network is queued with its files`() {
        source.pages += page()
        source.sharedAnswer = ApiResult.NetworkError(IOException("x"))
        val vm = vm()

        vm.sendShared("mirá esto", listOf(photo))

        assertEquals(emptyList(), vm.state.value.messages)
        val queued = vm.state.value.queued.single()
        assertEquals("mirá esto", queued.text)
        assertEquals(listOf(QueuedFile("IMG_2041.jpg", "image/jpeg")), queued.files)
        assertEquals("", vm.state.value.draft)
        assertNull(vm.state.value.problem)
        // A sealed copy waits in the outbox: the picked file is no longer needed.
        assertEquals(listOf(photo), picked.released)
    }

    /** S16: a share made while others wait goes behind them, without trying the server first. */
    @Test
    fun `a share made while others wait is queued behind them`() {
        source.pages += page()
        source.queued.value = listOf(QueuedMessage(7, "srv", "s1", "antes", 0))
        val vm = vm()

        vm.sendShared("mirá esto", listOf(photo))

        assertEquals(emptyList(), source.shared)
        assertEquals(listOf("antes", "mirá esto"), vm.state.value.queued.map { it.text })
        assertEquals(listOf(photo), picked.released)
    }

    /** S16: a share whose files cannot be kept (the grant is gone) is reported and its text returns. */
    @Test
    fun `a share that cannot be kept offline returns its text and says so`() {
        source.pages += page()
        source.sharedAnswer = ApiResult.NetworkError(IOException("x"))
        source.keepFails = true
        val vm = vm()

        vm.sendShared("mirá esto", listOf(photo))

        assertEquals(emptyList(), vm.state.value.messages)
        assertEquals(emptyList(), vm.state.value.queued)
        assertEquals("mirá esto", vm.state.value.draft)
        assertIs<ChatProblem.SendFailed>(vm.state.value.problem)
        assertEquals(listOf(photo), vm.state.value.returnedFiles)
        assertEquals(emptyList(), picked.released)
    }

    @Test
    fun `a blank draft is not sent`() {
        source.pages += page()
        val vm = vm()

        vm.setDraft("   ")
        vm.send()

        assertEquals(emptyList(), source.sent)
    }

    @Test
    fun `a message the server refused goes back to the draft`() {
        source.pages += page()
        source.sendAnswer = CompletableDeferred(ApiResult.HttpError(409, "turno_en_curso", ""))
        val vm = vm()

        vm.setDraft("hola")
        vm.send()

        assertEquals(emptyList(), vm.texts())
        assertEquals("hola", vm.state.value.draft)
        assertIs<ChatProblem.SendFailed>(vm.state.value.problem)
    }

    /** S10: written without network, it waits on the device as pending instead of failing. */
    @Test
    fun `a message sent without network is queued as pending`() {
        source.pages += page()
        source.sendAnswer = CompletableDeferred(ApiResult.NetworkError(IOException("x")))
        val vm = vm()

        vm.setDraft("hola")
        vm.send()

        assertEquals(emptyList(), vm.texts())
        assertEquals(listOf("hola"), vm.state.value.queued.map { it.text })
        assertEquals("", vm.state.value.draft)
        assertNull(vm.state.value.problem)
    }

    /** S10: while earlier messages wait for the network, a new one waits behind them. */
    @Test
    fun `a message written while others wait is queued behind them`() {
        source.pages += page()
        source.queued.value = listOf(QueuedMessage(7, "srv", "s1", "antes", 0))
        val vm = vm()

        vm.setDraft("después")
        vm.send()

        assertEquals(emptyList(), source.sent)
        assertEquals(listOf("antes", "después"), vm.state.value.queued.map { it.text })
        assertEquals(emptyList(), vm.texts())
    }

    /** S10: a message the server refused (a revoked token, before re-pairing) can be tried again. */
    @Test
    fun `a refused message can be tried again`() {
        source.pages += page()
        source.queued.value = listOf(QueuedMessage(7, "srv", "s1", "luego", 0, failure = "no_autenticado"))
        val vm = vm()

        vm.retryQueued(7)

        assertEquals(listOf(7L), source.retriedQueued)
        assertEquals(listOf<String?>(null), vm.state.value.queued.map { it.failure })
    }

    /** S10: leaving the chat while a message is on its way does not lose it. */
    @Test
    fun `a message whose send fails after leaving the chat is still queued`() {
        source.pages += page()
        val answer = CompletableDeferred<ApiResult<SendResult>>()
        source.sendAnswer = answer
        val store = ViewModelStore()
        val vm = ViewModelProvider.create(store, viewModelFactory { initializer { vm() } })[ChatViewModel::class]

        vm.setDraft("hola")
        vm.send()
        store.clear()
        answer.complete(ApiResult.NetworkError(IOException("x")))

        assertEquals(listOf("hola"), source.queued.value.map { it.text })
    }

    /** chat-sync S6: refused once the chat was left, nobody would get the text back: it stays in the queue. */
    @Test
    fun `a message is wanted back only while its chat is open`() {
        source.pages += page()
        source.sendAnswer = CompletableDeferred()
        val store = ViewModelStore()
        val vm = ViewModelProvider.create(store, viewModelFactory { initializer { vm() } })[ChatViewModel::class]
        vm.setDraft("hola")
        vm.send()

        assertTrue(source.wanted())
        store.clear()

        assertFalse(source.wanted())
    }

    /** S10: the person can cancel a pending message while it waits. */
    @Test
    fun `a queued message can be cancelled`() {
        source.pages += page()
        source.queued.value = listOf(QueuedMessage(7, "srv", "s1", "luego", 0))
        val vm = vm()
        assertEquals(listOf("luego"), vm.state.value.queued.map { it.text })

        vm.cancelQueued(7)

        assertEquals(listOf(7L), source.cancelledQueued)
        assertEquals(emptyList(), vm.state.value.queued)
    }

    // --- ticks and editing what the agent has not read (message-queue) -----------------------

    private fun queuedRow(id: Long, text: String) = Message(id, "user", text, clientMessageId = "c$id", delivery = Message.QUEUED)
    private fun onServer(id: Long, text: String) = QueuedMessage(id, "srv", "s1", text, 0, clientMessageId = "c$id", onServer = true)

    /** A question being answered, and "uno" and "dos" sent meanwhile from here. */
    private fun twoQueued(): ChatViewModel {
        source.pages += page(queuedRow(3, "dos"), queuedRow(2, "uno"), message(1, "user", "Busca casas"))
        source.queued.value = listOf(onServer(2, "uno"), onServer(3, "dos"))
        return vm().also { emit(ServerEvent.TurnStarted("s1")) }
    }

    private fun ChatViewModel.ticks() = state.value.let { now -> now.messages.map { it.tick(now.tellsRead) } }

    @Test
    fun `a message goes from waiting to received to read`() {
        source.pages += page()
        val answer = CompletableDeferred<ApiResult<SendResult>>()
        source.sendAnswer = answer
        val vm = vm()
        vm.setDraft("uno")
        vm.send()
        assertEquals(listOf<MessageTick?>(MessageTick.WAITING), vm.ticks())

        answer.complete(ApiResult.Ok(SendResult(SendState.QUEUED, messageId = 2, delivery = Message.QUEUED)))
        assertEquals(listOf<MessageTick?>(MessageTick.RECEIVED), vm.ticks())

        val row = queuedRow(2, "uno").copy(clientMessageId = vm.state.value.messages.single().clientMessageId)
        source.copy.holds(row)
        assertEquals(listOf<MessageTick?>(MessageTick.RECEIVED), vm.ticks())

        source.copy.holds(row.copy(delivery = null))
        assertEquals(listOf<MessageTick?>(MessageTick.READ), vm.ticks())
    }

    @Test
    fun `a server that never says when a message is read only has it received`() {
        source.tells = false
        source.pages += page(message(1, "user", "a"))

        assertEquals(listOf<MessageTick?>(MessageTick.RECEIVED), vm().ticks())
    }

    @Test
    fun `only messages sent from here and not read can be edited`() {
        val voice = onServer(4, "").copy(files = listOf(QueuedFile("v.m4a", "audio/mp4", voice = true)))
        source.pages += page(queuedRow(5, "ajeno"), queuedRow(4, ""), queuedRow(2, "uno"), message(1, "user", "a"))
        source.queued.value = listOf(onServer(2, "uno"), voice)
        val state = vm().state.value

        assertEquals(listOf("uno"), state.messages.filter { state.canEdit(it) }.map { it.text })
        assertFalse(state.messages.any { it.delivery != null && state.canRewind(it) })
        assertEquals(emptyList(), state.queued, "they are in the conversation already")
    }

    @Test
    fun `editing puts the text in the composer and the next ones on pause`() {
        val vm = twoQueued()
        vm.setDraft("a medias")

        vm.startEdit("c2")

        val state = vm.state.value
        assertEquals("uno", state.draft)
        assertEquals(QueuedEdit("c2", draft = "a medias", open = true), state.edit)
        assertEquals(listOf("Busca casas"), vm.texts())
        assertEquals(listOf("uno" to false, "dos" to true), state.queued.map { it.text to state.isPaused(it) })
        assertTrue(state.queued.none { state.canEdit(it) }, "one at a time")
    }

    @Test
    fun `saving sends the new text and gives the draft back`() {
        val vm = twoQueued()
        vm.setDraft("a medias")
        vm.startEdit("c2")

        vm.setDraft("uno bien")
        vm.send()

        assertEquals(listOf("begin c2", "save c2 uno bien"), source.edits)
        assertEquals(emptyList(), source.sent)
        assertNull(vm.state.value.edit)
        assertEquals("a medias", vm.state.value.draft)
    }

    @Test
    fun `cancelling gives the draft back and lets the original go`() {
        val vm = twoQueued()
        vm.setDraft("a medias")
        vm.startEdit("c2")
        vm.setDraft("otra cosa")

        vm.cancelEdit()

        assertEquals(listOf("begin c2", "cancel"), source.edits)
        assertNull(vm.state.value.edit)
        assertEquals("a medias", vm.state.value.draft)
    }

    /** The box holds another message meanwhile: emptied to write it again, it is still that one. */
    @Test
    fun `a text that comes back during an edit waits for it to end`() {
        val vm = twoQueued()
        source.sendAnswer = CompletableDeferred()
        vm.setDraft("rechazado")
        vm.send()
        vm.startEdit("c2")
        vm.setDraft("")

        source.sendAnswer!!.complete(ApiResult.HttpError(400, "invalido", ""))

        assertEquals("", vm.state.value.draft)
        vm.cancelEdit()
        assertEquals("rechazado", vm.state.value.draft)
    }

    @Test
    fun `a text that comes back during an edit goes before the draft that waits`() {
        val vm = twoQueued()
        source.sendAnswer = CompletableDeferred()
        vm.setDraft("rechazado")
        vm.send()
        vm.setDraft("a medias")
        vm.startEdit("c2")
        vm.setDraft("")

        source.sendAnswer!!.complete(ApiResult.HttpError(400, "invalido", ""))

        assertEquals("", vm.state.value.draft)
        vm.cancelEdit()
        assertEquals("rechazado\n\na medias", vm.state.value.draft)
    }

    @Test
    fun `a text that comes back during a rewind waits for it to end`() {
        conversation()
        val vm = vm()
        source.sharedAnswer = ApiResult.HttpError(413, "fichero_demasiado_grande", "")
        vm.startRewind("m3")
        vm.setDraft("")

        vm.sendShared("rechazado", listOf(photo))

        assertEquals("", vm.state.value.draft)
        vm.cancelRewind()
        assertEquals("rechazado", vm.state.value.draft)
    }

    @Test
    fun `a rewind that is sent gives the draft back`() {
        conversation()
        val vm = vm()
        vm.setDraft("a medias")
        vm.startRewind("m3")

        vm.send()

        assertEquals(listOf("c" to 3L), source.rewinds)
        assertEquals("a medias", vm.state.value.draft)
    }

    @Test
    fun `leaving the chat in the middle of an edit lets the original go`() {
        val vm = twoQueued()
        vm.startEdit("c2")

        vm.release()

        assertEquals(listOf("begin c2", "cancel"), source.edits)
    }

    /** The answer comes once the chat is gone: nothing must stay held. */
    @Test
    fun `leaving before the edit opens lets the original go too`() {
        val gate = CompletableDeferred<Unit>()
        source.editGate = gate
        val vm = twoQueued()
        vm.startEdit("c2")

        vm.viewModelScope.cancel()
        vm.release()
        gate.complete(Unit)

        assertEquals(listOf("begin c2", "cancel"), source.edits)
    }

    @Test
    fun `a message the agent read first is not edited`() {
        source.editAnswer = QueueEditor.Edit.AlreadyRead
        val vm = twoQueued()
        vm.setDraft("a medias")

        vm.startEdit("c2")

        assertEquals(ChatProblem.EditTooLate, vm.state.value.problem)
        assertNull(vm.state.value.edit)
        assertEquals("a medias", vm.state.value.draft)
        assertEquals(listOf("Busca casas", "uno", "dos"), vm.texts())
    }

    @Test
    fun `an edit saved too late keeps what was typed`() {
        source.saveAnswer = false
        val vm = twoQueued()
        vm.startEdit("c2")
        vm.setDraft("uno bien")

        vm.send()

        assertEquals(ChatProblem.EditTooLate, vm.state.value.problem)
        assertNull(vm.state.value.edit)
        assertEquals("uno bien", vm.state.value.draft)
    }

    /** What is kept as the draft survives the process: it must not be a text that was never sent. */
    @Test
    fun `the text of an edit is not kept as the draft`() {
        val draft = FakeChatDraft("a medias")
        source.pages += page(queuedRow(2, "uno"))
        source.queued.value = listOf(onServer(2, "uno"))
        val vm = ChatViewModel("Asturias", source, draft = draft)
        vm.startEdit("c2")
        vm.setDraft("uno bien")
        main.dispatcher.scheduler.advanceUntilIdle()

        assertEquals("a medias", draft.saved)
    }

    // --- the live turn -----------------------------------------------------------------

    @Test
    fun `a turn shows its thinking, its latest intermediate and its tools, then the answer`() {
        source.pages += page(message(1, "user", "¿Queda cerca?"))
        val vm = vm()

        emit(ServerEvent.TurnStarted("s1"))
        emit(ServerEvent.TurnThinking("s1"))
        emit(ServerEvent.TurnIntermediate("s1", "Miro dónde está la casa"))
        emit(ServerEvent.ToolStarted("s1", "process_photo"))
        emit(ServerEvent.ToolStarted("s1", "maps"))
        emit(ServerEvent.ToolFinished("s1", "process_photo", true))

        val turn = vm.state.value.turn!!
        assertTrue(turn.thinking)
        assertEquals("Miro dónde está la casa", turn.intermediate)
        assertEquals(listOf(ToolRun("process_photo", true), ToolRun("maps", null)), turn.tools)

        emit(ServerEvent.MessageCreated("s1", message(4, "assistant", "A 20 minutos"), 11))
        // The reload after the turn brings the server's copy of the trail.
        fun call(id: String, name: String) = kotlinx.serialization.json.buildJsonObject {
            put("id", kotlinx.serialization.json.JsonPrimitive(id))
            put("function", kotlinx.serialization.json.buildJsonObject { put("name", kotlinx.serialization.json.JsonPrimitive(name)) })
        }
        source.pages += page(
            message(4, "assistant", "A 20 minutos"),
            Message(3, "tool_result", "ok", null, toolCallId = "c1"),
            Message(2, "assistant", "Miro dónde está la casa", null, toolCalls = listOf(call("c1", "process_photo"), call("c2", "maps"))),
            message(1, "user", "¿Queda cerca?"),
        )
        emit(ServerEvent.TurnFinished("s1", 12))

        assertNull(vm.state.value.turn)
        // What the agent said and called on the way stays in the chat, before its answer.
        assertEquals(listOf(ChatRole.USER, ChatRole.AGENT, ChatRole.TOOLS, ChatRole.AGENT), vm.state.value.messages.map { it.role })
        assertEquals(listOf("¿Queda cerca?", "Miro dónde está la casa", "", "A 20 minutos"), vm.texts())
        assertEquals(listOf(ToolRun("process_photo", true, output = "ok"), ToolRun("maps", true)), vm.state.value.messages[2].tools)
    }

    private fun call(id: String, name: String, args: String) = kotlinx.serialization.json.buildJsonObject {
        put("id", kotlinx.serialization.json.JsonPrimitive(id))
        put(
            "function",
            kotlinx.serialization.json.buildJsonObject {
                put("name", kotlinx.serialization.json.JsonPrimitive(name))
                put("arguments", kotlinx.serialization.json.JsonPrimitive(args))
            },
        )
    }

    private fun waitToolDetail() = main.dispatcher.scheduler.advanceTimeBy(TOOL_DETAIL_DELAY_MS + 1)

    @Test
    fun `a running call takes its arguments, then its result, from the history the server keeps during the turn`() {
        val earlier = listOf(
            message(3, "assistant", "Hecho"),
            Message(2, "tool", "old", null, toolCallId = "c0"),
            Message(1, "assistant", "", null, toolCalls = listOf(call("c0", "tts", """{"text":"viejo"}"""))),
        )
        source.pages += ApiResult.Ok(MessagePage(earlier, null))
        val vm = vm()

        emit(ServerEvent.TurnStarted("s1"))
        // Both calls are written before the first runs; the call of the earlier turn is not this one.
        val calls = Message(5, "assistant", "", null, toolCalls = listOf(call("c1", "tts", """{"text":"nuevo"}"""), call("c2", "maps", """{"q":"Gijón"}""")))
        source.pages += ApiResult.Ok(MessagePage(listOf(calls, message(4, "user", "Léelo")) + earlier, null))
        emit(ServerEvent.ToolStarted("s1", "tts"))
        waitToolDetail()

        val args = listOf(ToolArg("text", "\"nuevo\""))
        assertEquals(listOf(ToolRun("tts", null, args)), vm.state.value.turn!!.tools)

        source.pages += ApiResult.Ok(MessagePage(listOf(Message(6, "tool", "sent", null, toolCallId = "c1"), calls, message(4, "user", "Léelo")) + earlier, null))
        emit(ServerEvent.ToolFinished("s1", "tts", true))
        waitToolDetail()

        assertEquals(listOf(ToolRun("tts", true, args, output = "sent")), vm.state.value.turn!!.tools)
    }

    @Test
    fun `a long turn does not use up the requests the server takes`() {
        source.pages += page(message(1, "user", "Hola"))
        vm()
        emit(ServerEvent.TurnStarted("s1"))
        val before = source.caughtUp

        // A minute of a call every second, each with its beginning and its end.
        repeat(60) {
            emit(ServerEvent.ToolStarted("s1", "search"))
            main.dispatcher.scheduler.advanceTimeBy(500)
            emit(ServerEvent.ToolFinished("s1", "search", true))
            main.dispatcher.scheduler.advanceTimeBy(500)
        }

        val asked = source.caughtUp - before
        assertTrue(asked in 20..28, "asked $asked times")
        // The next turn starts over.
        emit(ServerEvent.TurnFinished("s1", 12))
        emit(ServerEvent.TurnStarted("s1"))
        val next = source.caughtUp
        emit(ServerEvent.ToolStarted("s1", "search"))
        waitToolDetail()
        assertEquals(next + 1, source.caughtUp)
    }

    @Test
    fun `calls the history does not match by name are left without detail`() {
        source.pages += page(message(1, "user", "Hola"))
        val vm = vm()

        emit(ServerEvent.TurnStarted("s1"))
        source.pages += page(Message(2, "assistant", "", null, toolCalls = listOf(call("c1", "maps", "{}"))), message(1, "user", "Hola"))
        emit(ServerEvent.ToolStarted("s1", "tts"))
        waitToolDetail()

        assertEquals(listOf(ToolRun("tts", null)), vm.state.value.turn!!.tools)
    }

    @Test
    fun `each message of the agent during a turn opens a new bubble and a new tool group after it`() {
        source.pages += page(message(1, "user", "Busca casas"))
        val vm = vm()

        emit(ServerEvent.TurnStarted("s1"))
        emit(ServerEvent.TurnIntermediate("s1", "Busco"))
        emit(ServerEvent.TurnIntermediate("s1", "Busco en el mapa"))
        emit(ServerEvent.ToolStarted("s1", "maps"))
        emit(ServerEvent.ToolStarted("s1", "maps"))
        emit(ServerEvent.ToolFinished("s1", "maps", true))
        emit(ServerEvent.TurnIntermediate("s1", "Ahora los precios"))
        emit(ServerEvent.ToolStarted("s1", "prices"))
        emit(ServerEvent.ToolFinished("s1", "maps", false))

        val items = vm.state.value.turn!!.items
        assertEquals(listOf(ChatRole.AGENT, ChatRole.TOOLS, ChatRole.AGENT, ChatRole.TOOLS), items.map { it.role })
        assertEquals("Busco en el mapa", items[0].text)
        assertEquals(listOf(ToolRun("maps", true), ToolRun("maps", false)), items[1].tools)
        assertEquals(listOf(ToolRun("prices", null)), items[3].tools)
        assertEquals(items.size, items.map { it.key }.toSet().size)
    }

    @Test
    fun `an intermediate message the server also sends as created is shown once`() {
        source.pages += page(message(1, "user", "Hola"))
        val vm = vm()

        emit(ServerEvent.TurnStarted("s1"))
        emit(ServerEvent.TurnIntermediate("s1", "Miro"))
        emit(ServerEvent.MessageCreated("s1", message(2, "assistant", "Miro"), 11))
        source.pages += page(message(2, "assistant", "Miro"), message(1, "user", "Hola"))
        emit(ServerEvent.TurnFinished("s1", 12))

        assertEquals(listOf("Hola", "Miro"), vm.texts())
    }

    @Test
    fun `a message sent during a turn shows where the agent was, and the agent goes on after it`() {
        source.pages += page(message(1, "user", "Busca casas"))
        source.sendAnswer = CompletableDeferred(ApiResult.Ok(SendResult(SendState.QUEUED)))
        val vm = vm()

        emit(ServerEvent.TurnStarted("s1"))
        emit(ServerEvent.TurnIntermediate("s1", "Busco"))
        emit(ServerEvent.ToolStarted("s1", "maps"))
        vm.setDraft("Y con piscina")
        vm.send()

        val sent = vm.state.value.turn!!.items.last()
        assertEquals(ChatRole.USER, sent.role)
        assertEquals("Y con piscina", sent.text)
        assertTrue(sent.pending)
        assertTrue(sent.sent)
        assertEquals(listOf("Busca casas"), vm.texts())

        emit(ServerEvent.InflightAck("s1"))
        emit(ServerEvent.ToolFinished("s1", "maps", true))
        emit(ServerEvent.ToolStarted("s1", "prices"))
        emit(ServerEvent.TurnIntermediate("s1", "Ahora con piscina"))

        val items = vm.state.value.turn!!.items
        assertEquals(listOf(ChatRole.AGENT, ChatRole.TOOLS, ChatRole.USER, ChatRole.TOOLS, ChatRole.AGENT), items.map { it.role })
        assertEquals(listOf(ToolRun("maps", true)), items[1].tools)
        assertEquals(listOf(ToolRun("prices", null)), items[3].tools)
    }

    @Test
    fun `the text the agent was writing keeps growing above a message sent meanwhile`() {
        source.pages += page(message(1, "user", "Busca casas"))
        val vm = vm()

        emit(ServerEvent.TurnStarted("s1"))
        emit(ServerEvent.TurnIntermediate("s1", "Busco"))
        vm.setDraft("Y con piscina")
        vm.send()
        emit(ServerEvent.TurnIntermediate("s1", "Busco en el mapa"))

        val items = vm.state.value.turn!!.items
        assertEquals(listOf(ChatRole.AGENT, ChatRole.USER), items.map { it.role })
        assertEquals("Busco en el mapa", items[0].text)
    }

    @Test
    fun `a message sent during a turn keeps its place when the server echoes it and when the turn ends`() {
        source.pages += page(message(1, "user", "Busca casas"))
        source.sendAnswer = CompletableDeferred(ApiResult.Ok(SendResult(SendState.QUEUED)))
        val vm = vm()

        emit(ServerEvent.TurnStarted("s1"))
        emit(ServerEvent.TurnIntermediate("s1", "Busco"))
        vm.setDraft("Y con piscina")
        vm.send()
        source.pages += page(message(3, "user", "Y con piscina"), message(2, "assistant", "Busco"), message(1, "user", "Busca casas"))
        emit(ServerEvent.MessageCreated("s1", message(null, "user", "Y con piscina"), 10))
        emit(ServerEvent.TurnIntermediate("s1", "Tres casas"))

        assertEquals(listOf("Busca casas", "Busco", "Y con piscina"), vm.texts())
        val echoed = vm.state.value.messages.last()
        assertFalse(echoed.pending)
        assertEquals(listOf("Tres casas"), vm.state.value.turn!!.items.map { it.text })

        // The server keeps the joined message in the order it came (incremental persist).
        source.pages += page(message(4, "assistant", "Tres casas"), message(3, "user", "Y con piscina"), message(2, "assistant", "Busco"), message(1, "user", "Busca casas"))
        emit(ServerEvent.MessageCreated("s1", message(4, "assistant", "Tres casas"), 11))
        emit(ServerEvent.TurnFinished("s1", 12))

        assertEquals(listOf("Busca casas", "Busco", "Y con piscina", "Tres casas"), vm.texts())
    }

    @Test
    fun `the trail after a message joined mid-turn never reuses a key the conversation already shows`() {
        source.pages += page(message(1, "user", "Busca casas"))
        source.sendAnswer = CompletableDeferred(ApiResult.Ok(SendResult(SendState.QUEUED)))
        val vm = vm()

        emit(ServerEvent.TurnStarted("s1"))
        emit(ServerEvent.TurnIntermediate("s1", "Busco"))
        emit(ServerEvent.ToolStarted("s1", "maps"))
        vm.setDraft("Y con piscina")
        vm.send()
        emit(ServerEvent.MessageCreated("s1", message(null, "user", "Y con piscina"), 10))
        emit(ServerEvent.TurnIntermediate("s1", "Tres casas"))
        emit(ServerEvent.ToolStarted("s1", "prices"))

        // One list draws both: a repeated key crashes it.
        val state = vm.state.value
        val keys = state.messages.map { it.key } + state.turn!!.items.map { it.key }
        assertEquals(keys, keys.distinct())
    }

    @Test
    fun `a message refused during a turn leaves the trail and goes back to the draft`() {
        source.pages += page(message(1, "user", "Busca casas"))
        source.sendAnswer = CompletableDeferred(ApiResult.HttpError(400, "invalido", ""))
        val vm = vm()

        emit(ServerEvent.TurnStarted("s1"))
        emit(ServerEvent.TurnIntermediate("s1", "Busco"))
        vm.setDraft("Y con piscina")
        vm.send()

        assertEquals(listOf(ChatRole.AGENT), vm.state.value.turn!!.items.map { it.role })
        assertEquals("Y con piscina", vm.state.value.draft)
    }

    @Test
    fun `history shows what the agent said between tool calls and groups the calls in a row`() {
        fun call(id: String, name: String) = kotlinx.serialization.json.buildJsonObject {
            put("id", kotlinx.serialization.json.JsonPrimitive(id))
            put("function", kotlinx.serialization.json.buildJsonObject { put("name", kotlinx.serialization.json.JsonPrimitive(name)) })
        }
        source.pages += page(
            message(7, "assistant", "Tres casas"),
            Message(6, "tool_result", "Error: timeout", null, toolCallId = "c3"),
            Message(5, "assistant", "Ahora precios", null, toolCalls = listOf(call("c3", "prices"))),
            Message(4, "tool_result", "ok", null, toolCallId = "c2"),
            Message(3, "assistant", "", null, toolCalls = listOf(call("c2", "maps"))),
            Message(2, "assistant", "Busco", null, toolCalls = listOf(call("c1", "search"))),
            message(1, "user", "Busca casas"),
        )

        val messages = vm().state.value.messages

        assertEquals(
            listOf(ChatRole.USER, ChatRole.AGENT, ChatRole.TOOLS, ChatRole.AGENT, ChatRole.TOOLS, ChatRole.AGENT),
            messages.map { it.role },
        )
        assertEquals(listOf("Busca casas", "Busco", "", "Ahora precios", "", "Tres casas"), messages.map { it.text })
        assertEquals(listOf(ToolRun("search", true), ToolRun("maps", true, output = "ok")), messages[2].tools)
        assertEquals(listOf(ToolRun("prices", false, output = "Error: timeout")), messages[4].tools)
    }

    @Test
    fun `a reload replaces the live trail with the server's copy`() {
        source.pages += page(message(1, "user", "Hola"))
        val vm = vm()
        emit(ServerEvent.TurnStarted("s1"))
        emit(ServerEvent.TurnIntermediate("s1", "Miro"))
        // The end of the turn reloads the page.
        source.pages += page(message(2, "assistant", "Miro"), message(1, "user", "Hola"))
        emit(ServerEvent.TurnFinished("s1", 12))

        assertEquals(listOf("Hola", "Miro"), vm.texts())
    }

    @Test
    fun `a failed turn ends the activity and says why`() {
        source.pages += page()
        val vm = vm()
        emit(ServerEvent.TurnStarted("s1"))

        emit(ServerEvent.TurnFailed("s1", "proveedor_no_disponible", 5))

        assertNull(vm.state.value.turn)
        assertEquals(ChatProblem.TurnFailed("proveedor_no_disponible"), vm.state.value.problem)
    }

    @Test
    fun `an answer already shown is not added twice`() {
        source.pages += page(message(2, "assistant", "hola"))
        val vm = vm()

        emit(ServerEvent.MessageCreated("s1", message(2, "assistant", "hola"), 9))

        assertEquals(listOf("hola"), vm.texts())
    }

    @Test
    fun `what arrives while nobody looks is read once somebody does`() {
        source.pages += page(message(1, "assistant", "Hola"))
        val vm = vm()
        assertEquals(listOf(1L), readMark.written)

        inSight.value = false
        emit(ServerEvent.MessageCreated("s1", message(2, "assistant", "Uno"), seq = 8))
        emit(ServerEvent.MessageCreated("s1", message(3, "assistant", "Dos"), seq = 9))

        assertEquals(listOf("Hola", "Uno", "Dos"), vm.texts())
        assertEquals(emptyList(), source.reads)
        assertEquals(listOf(1L), readMark.written)

        inSight.value = true

        assertEquals(listOf(9L), source.reads)
        assertEquals(listOf(1L, 3L), readMark.written)
    }

    @Test
    fun `a chat opened while nobody looks is not read yet`() {
        inSight.value = false
        source.pages += page(message(1, "assistant", "Hola"))
        vm()
        assertEquals(0, source.opened)

        inSight.value = true

        assertEquals(1, source.opened)
    }

    @Test
    fun `new messages while the chat is open are marked read`() {
        source.pages += page()
        vm()

        emit(ServerEvent.MessageCreated("s1", message(2, "assistant", "hola"), 9))

        assertEquals(listOf(9L), source.reads)
    }

    @Test
    fun `events of other sessions are ignored`() {
        source.pages += page()
        val vm = vm()

        emit(ServerEvent.TurnStarted("other"))
        emit(ServerEvent.MessageCreated("other", message(5, "assistant", "x"), 3))

        assertNull(vm.state.value.turn)
        assertEquals(emptyList(), vm.texts())
        assertEquals(emptyList(), source.reads)
    }

    @Test
    fun `a resync reloads the conversation`() {
        source.pages += page(message(1, "user", "a"))
        source.pages += page(message(2, "assistant", "b"), message(1, "user", "a"))
        val vm = vm()

        emit(ServerEvent.Resync)

        assertEquals(listOf("a", "b"), vm.texts())
    }

    @Test
    fun `stopping a turn asks the server to cancel it`() {
        source.pages += page()
        val vm = vm()

        vm.stop()

        assertEquals(1, source.cancels.size)
    }

    @Test
    fun `a turn asked to stop says so at once, and only asks once, until it ends`() {
        source.pages += page()
        source.cancelGate = CompletableDeferred()
        val vm = vm()
        emit(ServerEvent.TurnStarted("s1"))
        assertFalse(vm.state.value.turn!!.stopping)

        vm.stop()
        assertTrue(vm.state.value.turn!!.stopping)
        source.cancelGate!!.complete(Unit)
        emit(ServerEvent.ToolFinished("s1", "shell_exec", false))
        vm.stop()

        assertTrue(vm.state.value.turn!!.stopping)
        assertEquals(1, source.cancels.size)

        emit(ServerEvent.TurnFinished("s1", 12))
        assertNull(vm.state.value.turn)
        emit(ServerEvent.TurnStarted("s1"))
        assertFalse(vm.state.value.turn!!.stopping)
    }

    @Test
    fun `a stop that does not reach the server says so and can be asked again`() {
        source.pages += page()
        source.cancelAnswer = ApiResult.NetworkError(IOException("offline"))
        val vm = vm()
        emit(ServerEvent.TurnStarted("s1"))

        vm.stop()

        assertFalse(vm.state.value.turn!!.stopping)
        assertEquals(ChatProblem.StopFailed, vm.state.value.problem)
        vm.stop()
        assertEquals(2, source.cancels.size)
    }

    @Test
    fun `a failed stop says nothing when the turn ended meanwhile`() {
        source.pages += page()
        source.cancelGate = CompletableDeferred()
        source.cancelAnswer = ApiResult.NetworkError(IOException("offline"))
        val vm = vm()
        emit(ServerEvent.TurnStarted("s1"))
        vm.stop()
        emit(ServerEvent.TurnFinished("s1", 12))

        source.cancelGate!!.complete(Unit)

        assertNull(vm.state.value.turn)
        assertNull(vm.state.value.problem)
    }

    @Test
    fun `stopping a turn the server no longer runs ends it here and asks for what was missed`() {
        source.pages += page()
        source.cancelAnswer = ApiResult.Ok(false)
        val vm = vm()
        emit(ServerEvent.TurnStarted("s1"))
        source.pages += page(message(2, "assistant", "Listo"), message(1, "user", "Dale"))

        vm.stop()

        assertNull(vm.state.value.turn)
        assertNull(vm.state.value.problem)
        assertEquals(listOf("Dale", "Listo"), vm.texts())
    }

    @Test
    fun `a new turn is not stopping, even if the end of the stopped one was missed`() {
        source.pages += page()
        val vm = vm()
        emit(ServerEvent.TurnStarted("s1"))
        vm.stop()

        emit(ServerEvent.TurnStarted("s1"))

        assertFalse(vm.state.value.turn!!.stopping)
    }

    @Test
    fun `a stop can be asked again after a reconnection`() {
        source.pages += page()
        val vm = vm()
        emit(ServerEvent.TurnStarted("s1"))
        vm.stop()

        emit(ServerEvent.Resync)

        assertFalse(vm.state.value.turn!!.stopping)
    }

    @Test
    fun `a new title from the server replaces the one shown`() {
        source.pages += page()
        val vm = vm(title = null)

        emit(ServerEvent.SessionUpdated(session().copy(title = "Viaje a Asturias"), 4))

        assertEquals("Viaje a Asturias", vm.state.value.title)
    }

    // --- marking unread ------------------------------------------------------------------

    @Test
    fun `marking unread from the chat asks for it once and leaves the chat`() {
        source.pages += page()
        val vm = vm()

        vm.markUnread()

        assertEquals(1, source.unreadMarks)
        assertTrue(vm.state.value.markedUnread)
    }

    @Test
    fun `while marking unread the chat shows it is working and asks only once`() {
        source.pages += page()
        val gate = CompletableDeferred<Unit>()
        source.markUnreadGate = gate
        val vm = vm()

        vm.markUnread()
        assertTrue(vm.state.value.markingUnread)
        vm.markUnread()
        assertEquals(1, source.unreadMarks)

        gate.complete(Unit)
        assertTrue(vm.state.value.markedUnread)
    }

    @Test
    fun `a refused mark stays in the chat and says so`() {
        source.pages += page()
        source.markUnreadAnswer = false
        val vm = vm()

        vm.markUnread()

        assertFalse(vm.state.value.markedUnread)
        assertFalse(vm.state.value.markingUnread)
        assertEquals(ChatProblem.MarkUnreadFailed, vm.state.value.problem)
    }

    // --- renaming ------------------------------------------------------------------------

    @Test
    fun `renaming asks for the title and shows the one the server kept`() {
        source.pages += page()
        source.renameAnswer = Session("s1", "inaki", Session.KIND_PERSISTENT, "Viaje", "2026-12-01T00:00:00+00:00", "2026-12-01T00:00:00+00:00")
        val vm = vm()

        vm.askRename()
        assertEquals(RenameDialog(busy = false), vm.state.value.rename)

        vm.confirmRename(" Viaje ")

        assertEquals(listOf(" Viaje "), source.renames)
        assertEquals("Viaje", vm.state.value.title)
        assertNull(vm.state.value.rename)
    }

    @Test
    fun `a rename that fails keeps the title and says so`() {
        source.pages += page()
        source.renameAnswer = null
        val vm = vm()

        vm.askRename()
        vm.confirmRename("Viaje")

        assertEquals("Asturias", vm.state.value.title)
        assertNull(vm.state.value.rename)
        assertEquals(ChatProblem.RenameFailed, vm.state.value.problem)
    }

    @Test
    fun `dismissing the rename sends nothing`() {
        source.pages += page()
        val vm = vm()

        vm.askRename()
        vm.dismissRename()

        assertNull(vm.state.value.rename)
        assertTrue(source.renames.isEmpty())
    }

    // --- deleting (S4) -------------------------------------------------------------------

    @Test
    fun `deleting asks first, and a session with nothing to learn is deleted straight away`() {
        source.pages += page()
        source.deleteAnswers += ApiResult.Ok(false)
        val vm = vm()

        vm.askDelete()
        assertEquals(DeleteDialog(pending = null, busy = false), vm.state.value.delete)

        vm.confirmDelete(consolidate = null)

        assertEquals(listOf<Boolean?>(null), source.deletes)
        assertTrue(vm.state.value.deleted)
    }

    @Test
    fun `unlearned messages offer learn and delete, or delete without learning`() {
        source.pages += page()
        source.deleteAnswers += ApiResult.HttpError(409, "sin_consolidar", "x", pending = 14)
        source.deleteAnswers += ApiResult.Ok(true)
        val vm = vm()
        vm.askDelete()

        vm.confirmDelete(consolidate = null)
        assertEquals(DeleteDialog(pending = 14, busy = false), vm.state.value.delete)
        assertFalse(vm.state.value.deleted)

        vm.confirmDelete(consolidate = true)
        assertEquals(listOf(null, true), source.deletes)
        assertTrue(vm.state.value.deleted)
    }

    @Test
    fun `a delete the server refuses keeps the session and says why`() {
        source.pages += page()
        source.deleteAnswers += ApiResult.HttpError(502, "consolidacion_fallida", "x")
        val vm = vm()
        vm.askDelete()

        vm.confirmDelete(consolidate = true)

        assertNull(vm.state.value.delete)
        assertFalse(vm.state.value.deleted)
        assertEquals(ChatProblem.DeleteFailed("consolidacion_fallida"), vm.state.value.problem)
    }

    @Test
    fun `cancelling the dialog deletes nothing`() {
        source.pages += page()
        val vm = vm()
        vm.askDelete()

        vm.dismissDelete()

        assertNull(vm.state.value.delete)
        assertEquals(emptyList(), source.deletes)
    }

    @Test
    fun `a session deleted on another device closes the chat`() {
        source.pages += page()
        val vm = vm()

        emit(ServerEvent.SessionDeleted("s1", 8))

        assertTrue(vm.state.value.deleted)
    }

    // --- what the agent sends (S18, RF-O2) -------------------------------------------------

    private class FakeSaver : FileSaver {
        val written = mutableListOf<Pair<String, List<Byte>>>()
        var fails = false
        override suspend fun write(target: String, source: File) {
            if (fails) throw IOException("disk full")
            written += target to source.readBytes().toList()
        }
    }

    private val saver = FakeSaver()
    private val photoFile = Attachment("p1", "plato.jpg", "image/jpeg", 2)
    private val song = Attachment("a7", "receta.mp3", "audio/mpeg", 2)
    private val pdfFile = Attachment("d3", "menu.pdf", "application/pdf", 2)

    private fun mediaVm(vararg newestFirst: Message): ChatViewModel {
        source.pages += page(*newestFirst)
        return ChatViewModel("Asturias", source, clock = { now }, player = player, saver = saver, media = media)
    }

    /** S18, S5: a photo is streamed from the server once and then served from the cache on disk. */
    @Test
    fun `an attachment is fetched once and then kept on disk`() = kotlinx.coroutines.test.runTest {
        val vm = mediaVm(message(1, "assistant", "mirá", listOf(photoFile)))

        assertEquals(listOf<Byte>(9, 9), vm.attachmentFile(photoFile)?.readBytes()?.toList())
        assertEquals(listOf<Byte>(9, 9), vm.attachmentFile(photoFile)?.readBytes()?.toList())

        assertEquals(listOf("p1"), source.downloads)
        assertEquals("plato.jpg", vm.attachmentFile(photoFile)?.name)
    }

    @Test
    fun `an attachment that cannot be fetched is null, and is tried again later`() = kotlinx.coroutines.test.runTest {
        val vm = mediaVm(message(1, "assistant", "mirá", listOf(photoFile)))
        source.downloadAnswer = ApiResult.NetworkError(IOException("x"))

        assertNull(vm.attachmentFile(photoFile))
        source.downloadAnswer = ApiResult.Ok(DownloadedFile("image/jpeg", "plato.jpg", byteArrayOf(4)))

        assertEquals(listOf<Byte>(4), vm.attachmentFile(photoFile)?.readBytes()?.toList())
    }

    @Test
    fun `without a media cache nothing is fetched`() = kotlinx.coroutines.test.runTest {
        source.pages += page(message(1, "assistant", "mirá", listOf(photoFile)))

        assertNull(vm().attachmentFile(photoFile))
        assertEquals(emptyList(), source.downloads)
    }

    /** S5: the file that is playing is in use, so it is not evicted; once it ends it is fair game. */
    @Test
    fun `the audio that is playing is not evicted from the cache`() = kotlinx.coroutines.test.runTest {
        mediaLimit.value = 1
        val vm = mediaVm(message(1, "assistant", "escuchá", listOf(song)))
        vm.toggleAudio(song)

        vm.attachmentFile(pdfFile)

        assertNotNull(media.cached(MediaKey("srv", "a7")))
        player.end()
        assertNull(media.cached(MediaKey("srv", "a7")), "released: the limit applies again")
    }

    /** A tap while the player is still connecting is replaced by another: the abandoned track's file is not kept. */
    @Test
    fun `a play that is cancelled while the player connects releases its file`() = kotlinx.coroutines.test.runTest {
        mediaLimit.value = null
        val other = Attachment("a8", "otra.mp3", "audio/mpeg", 2)
        val vm = mediaVm(message(1, "assistant", "escuchá", listOf(song, other)))
        player.connecting = kotlinx.coroutines.CompletableDeferred()
        vm.toggleAudio(song)
        // The person taps another file: the first play is cancelled while it waits for the player.
        vm.toggleAudio(other)

        mediaLimit.value = 1

        assertNull(media.cached(MediaKey("srv", "a7")), "the cancelled play left nothing holding the file")
        assertNotNull(media.cached(MediaKey("srv", "a8")), "the one still connecting keeps its file")
    }

    @Test
    fun `stopping the audio releases its file`() = kotlinx.coroutines.test.runTest {
        mediaLimit.value = 1
        val vm = mediaVm(message(1, "assistant", "escuchá", listOf(song)))
        vm.toggleAudio(song)

        vm.stopPlayback()

        assertNull(media.cached(MediaKey("srv", "a7")))
    }

    /** S18: an audio file the agent sends plays in the chat, one sound at a time; a second tap pauses it. */
    @Test
    fun `an audio file plays from its bubble, pauses on a second tap and stops`() {
        val vm = mediaVm(message(1, "assistant", "escuchá", listOf(song)))

        vm.toggleAudio(song)
        assertEquals(VoicePlayback("file:a7", loading = false), vm.state.value.voice)
        assertEquals(listOf(listOf<Byte>(9, 9)), player.played)

        vm.toggleAudio(song)
        assertEquals(VoicePlayback("file:a7", loading = false, paused = true), vm.state.value.voice)

        vm.stopPlayback()

        assertNull(vm.state.value.voice)
        assertTrue(player.stops > 0)
    }

    /** S18: a file of another kind is saved where the person chose, and they are told. */
    @Test
    fun `a file is saved where the person chose`() {
        val vm = mediaVm(message(1, "assistant", "acá va", listOf(pdfFile)))

        vm.saveAttachment(pdfFile, target = "content://docs/menu.pdf")

        assertEquals(listOf("content://docs/menu.pdf" to listOf<Byte>(9, 9)), saver.written)
        assertEquals(ChatProblem.FileSaved("menu.pdf"), vm.state.value.problem)
    }

    /** S9: a file opens in the system's app: fetched into the cache once, then the screen is asked to open it. */
    @Test
    fun `a file to open is fetched and handed to the screen`() = kotlinx.coroutines.test.runTest {
        val vm = mediaVm(message(1, "assistant", "acá va", listOf(pdfFile)))

        vm.openAttachment(pdfFile)

        val request = assertNotNull(vm.state.value.openRequest)
        assertEquals("menu.pdf", request.name)
        assertEquals("application/pdf", request.mime)
        assertEquals(listOf<Byte>(9, 9), request.file.readBytes().toList())
        assertNull(vm.state.value.opening)
    }

    @Test
    fun `a file to share is fetched and handed to the screen as a share`() = kotlinx.coroutines.test.runTest {
        val vm = mediaVm(message(1, "assistant", "acá va", listOf(pdfFile)))

        vm.shareAttachment(pdfFile)

        val request = assertNotNull(vm.state.value.openRequest)
        assertTrue(request.share)
        assertEquals("menu.pdf", request.name)
        assertEquals(listOf<Byte>(9, 9), request.file.readBytes().toList())
    }

    @Test
    fun `a file to open is not a share`() = kotlinx.coroutines.test.runTest {
        val vm = mediaVm(message(1, "assistant", "acá va", listOf(pdfFile)))

        vm.openAttachment(pdfFile)

        assertFalse(assertNotNull(vm.state.value.openRequest).share)
    }

    @Test
    fun `an agent file message shows its caption apart, not its file lines`() = kotlinx.coroutines.test.runTest {
        val vm = mediaVm(message(1, "assistant", "@file menu.pdf (application/pdf) at file:d3\n@caption: El menú de hoy", listOf(pdfFile)))

        val bubble = vm.state.value.messages.single()
        assertEquals("", bubble.text)
        assertEquals("El menú de hoy", bubble.caption)
    }

    @Test
    fun `an agent file sent by its path hides its file line and keeps the path for its details`() = kotlinx.coroutines.test.runTest {
        val content = "@file menu.pdf (application/pdf) at /srv/gateway/d3.pdf\n@caption: El menú de hoy\n\nAquí lo tienes."
        val vm = mediaVm(message(1, "assistant", content, listOf(pdfFile)))

        val bubble = vm.state.value.messages.single()
        assertEquals("Aquí lo tienes.", bubble.text)
        assertEquals("El menú de hoy", bubble.caption)
        assertEquals(mapOf("menu.pdf" to "/srv/gateway/d3.pdf"), bubble.filePaths)
    }

    @Test
    fun `an agent answer that echoes a sent file's lines shows only its own words`() = kotlinx.coroutines.test.runTest {
        val content = "@file menu.pdf (application/pdf) at /srv/gateway/d3.pdf\n@caption: El menú de hoy\n\nAquí lo tienes."
        val vm = mediaVm(message(1, "assistant", content))

        val bubble = vm.state.value.messages.single()
        assertEquals("Aquí lo tienes.", bubble.text)
        assertNull(bubble.caption)
        assertEquals(mapOf("menu.pdf" to "/srv/gateway/d3.pdf"), bubble.filePaths)
    }

    @Test
    fun `an agent answer without files has no caption`() = kotlinx.coroutines.test.runTest {
        val vm = mediaVm(message(1, "assistant", "hola\n@caption: tal cual"))

        val bubble = vm.state.value.messages.single()
        assertEquals("hola\n@caption: tal cual", bubble.text)
        assertNull(bubble.caption)
    }

    @Test
    fun `a file being fetched to open says so, and a second tap waits`() = kotlinx.coroutines.test.runTest {
        val vm = mediaVm(message(1, "assistant", "acá va", listOf(pdfFile)))
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        source.downloadGate = gate

        vm.openAttachment(pdfFile)
        vm.openAttachment(pdfFile)

        assertEquals("d3", vm.state.value.opening)
        gate.complete(Unit)
        assertEquals(listOf("d3"), source.downloads)
    }

    /** The window between fetching a file and the other app starting: a trim may not evict it. */
    @Test
    fun `a file to open is kept in the cache until the viewer was started`() = kotlinx.coroutines.test.runTest {
        mediaLimit.value = 1
        val vm = mediaVm(message(1, "assistant", "acá va", listOf(pdfFile, photoFile)))
        vm.openAttachment(pdfFile)

        // Another download would evict the oldest file, which is the one about to be opened.
        vm.attachmentFile(photoFile)
        assertNotNull(media.cached(MediaKey("srv", "d3")), "held while the request is pending")

        vm.openHandled(noApp = false)
        assertNull(media.cached(MediaKey("srv", "d3")), "released once the viewer started")
    }

    @Test
    fun `a file to open is released when the chat goes away before the viewer started`() = kotlinx.coroutines.test.runTest {
        mediaLimit.value = 1
        val vm = mediaVm(message(1, "assistant", "acá va", listOf(pdfFile)))
        vm.openAttachment(pdfFile)

        vm.release()

        assertNull(media.cached(MediaKey("srv", "d3")))
    }

    @Test
    fun `a file that cannot be fetched to open says so`() = kotlinx.coroutines.test.runTest {
        val vm = mediaVm(message(1, "assistant", "acá va", listOf(pdfFile)))
        source.downloadAnswer = ApiResult.NetworkError(IOException("x"))

        vm.openAttachment(pdfFile)

        assertEquals(ChatProblem.OpenFailed("menu.pdf"), vm.state.value.problem)
        assertNull(vm.state.value.openRequest)
        assertNull(vm.state.value.opening)
    }

    @Test
    fun `when no app can open the file the person is told`() = kotlinx.coroutines.test.runTest {
        val vm = mediaVm(message(1, "assistant", "acá va", listOf(pdfFile)))
        vm.openAttachment(pdfFile)

        vm.openHandled(noApp = true)

        assertNull(vm.state.value.openRequest)
        assertEquals(ChatProblem.NoAppToOpen("menu.pdf"), vm.state.value.problem)
    }

    @Test
    fun `an opened file clears the request without a message`() = kotlinx.coroutines.test.runTest {
        val vm = mediaVm(message(1, "assistant", "acá va", listOf(pdfFile)))
        vm.openAttachment(pdfFile)

        vm.openHandled(noApp = false)

        assertNull(vm.state.value.openRequest)
        assertNull(vm.state.value.problem)
    }

    @Test
    fun `a file that cannot be saved says so`() {
        val vm = mediaVm(message(1, "assistant", "acá va", listOf(pdfFile)))
        saver.fails = true

        vm.saveAttachment(pdfFile, target = "content://docs/menu.pdf")

        assertEquals(ChatProblem.SaveFailed("menu.pdf"), vm.state.value.problem)
    }

    @Test
    fun `a file that cannot be downloaded is not saved and says so`() {
        val vm = mediaVm(message(1, "assistant", "acá va", listOf(pdfFile)))
        source.downloadAnswer = ApiResult.NetworkError(IOException("x"))

        vm.saveAttachment(pdfFile, target = "content://docs/menu.pdf")

        assertEquals(emptyList(), saver.written)
        assertEquals(ChatProblem.SaveFailed("menu.pdf"), vm.state.value.problem)
    }

    /** Drafts: an unsent text survives leaving the session and comes back when it is reopened. */
    @Test
    fun `an unsent text is kept and comes back when the session reopens`() {
        source.pages += page()
        source.pages += page()
        val draft = FakeChatDraft()
        ChatViewModel("Asturias", source, clock = { now }, draft = draft).setDraft("a medio escribir")

        assertEquals("a medio escribir", draft.saved)
        assertEquals("a medio escribir", ChatViewModel("Asturias", source, clock = { now }, draft = draft).state.value.draft)
    }

    @Test
    fun `sending forgets the session draft`() {
        source.pages += page()
        val draft = FakeChatDraft("hola")
        val vm = ChatViewModel("Asturias", source, clock = { now }, draft = draft)

        vm.send()

        assertEquals("", draft.saved)
    }

    // --- rewind (S1-S4, S6, S7) -----------------------------------------------------------

    /** a(1) b(2) c(3) d(4): user, agent, user, agent. */
    private fun conversation() {
        source.pages += page(
            message(4, "assistant", "d"),
            message(3, "user", "c"),
            message(2, "assistant", "b"),
            message(1, "user", "a"),
        )
    }

    private fun ChatViewModel.bubble(id: Long) = state.value.messages.first { it.id == id }

    @Test
    fun `rewind is offered only for a user message with an id, while nothing else is going on`() {
        conversation()
        val vm = vm()
        val state = vm.state.value
        assertTrue(state.canRewind(vm.bubble(3)))
        assertFalse(state.canRewind(vm.bubble(4)))
        assertFalse(state.canRewind(vm.bubble(3).copy(id = null)))
        assertFalse(state.canRewind(vm.bubble(3).copy(pending = true)))
        assertFalse(state.copy(turn = TurnActivity(1)).canRewind(vm.bubble(3)))
        assertFalse(
            state.copy(queued = listOf(QueuedMessage(1, "srv", "s1", "x", 0))).canRewind(vm.bubble(3)),
        )
        assertFalse(state.copy(rewind = Rewind("m1", 1, "", false)).canRewind(vm.bubble(3)))
    }

    @Test
    fun `starting a rewind puts the message in the draft and keeps the one it replaced`() {
        conversation()
        val vm = vm()
        vm.setDraft("a medias")

        vm.startRewind("m3")

        val state = vm.state.value
        assertEquals("c", state.draft)
        assertEquals(Rewind("m3", 3, "a medias", sending = false), state.rewind)
        assertEquals(2, state.rewindCount())
        assertEquals(listOf("a", "b", "c", "d"), vm.texts())
        assertTrue(source.rewinds.isEmpty())
    }

    @Test
    fun `a voice note rewinds with its transcription, else its caption`() {
        conversation()
        val vm = vm()
        val voice = vm.bubble(3).copy(voice = true, transcription = "lo que dije", text = "pie")

        assertEquals("lo que dije", voice.rewindText())
        assertEquals("pie", voice.copy(transcription = null).rewindText())
        assertEquals("c", vm.bubble(3).rewindText())
    }

    @Test
    fun `starting a rewind where it is not offered does nothing`() {
        conversation()
        val vm = vm()

        vm.startRewind("m4")

        assertNull(vm.state.value.rewind)
        assertEquals("", vm.state.value.draft)
    }

    @Test
    fun `cancelling a rewind restores the previous draft and erases nothing`() {
        conversation()
        val vm = vm()
        vm.setDraft("a medias")
        vm.startRewind("m3")

        vm.cancelRewind()

        assertNull(vm.state.value.rewind)
        assertEquals("a medias", vm.state.value.draft)
        assertEquals(listOf("a", "b", "c", "d"), vm.texts())
        assertTrue(source.rewinds.isEmpty())
    }

    @Test
    fun `sending while rewinding is one rewind request that erases the bubbles and drops the cache`() {
        conversation()
        val vm = vm()
        vm.startRewind("m3")
        vm.setDraft("c editado")

        vm.send()

        assertEquals(listOf("c editado" to 3L), source.rewinds)
        assertTrue(source.sent.isEmpty())
        assertEquals(listOf(3L), source.droppedFrom)
        val state = vm.state.value
        assertEquals(listOf("a", "b", "c editado"), vm.texts())
        assertTrue(state.messages.last().pending)
        assertNull(state.rewind)
        assertEquals("", state.draft)
        assertNull(state.problem)
    }

    @Test
    fun `a rewind whose new message echoes before the answer shows it once`() {
        conversation()
        val vm = vm()
        val gate = CompletableDeferred<ApiResult<SendResult>>()
        source.rewindGate = gate
        vm.startRewind("m3")
        vm.setDraft("nuevo")
        vm.send()

        // The stream outruns the HTTP answer: the truncation, then the echo of the new message.
        emit(ServerEvent.MessagesTruncated("s1", 3, 21))
        emit(ServerEvent.MessageCreated("s1", message(null, "user", "nuevo"), 22))
        gate.complete(ApiResult.Ok(SendResult(SendState.STARTED)))

        assertEquals(listOf("a", "b", "nuevo"), vm.texts())
        assertNull(vm.state.value.rewind)
    }

    @Test
    fun `its own truncation arriving while the rewind is sending keeps it sending`() {
        conversation()
        val vm = vm()
        val gate = CompletableDeferred<ApiResult<SendResult>>()
        source.rewindGate = gate
        vm.startRewind("m3")
        vm.setDraft("nuevo")
        vm.send()

        emit(ServerEvent.MessagesTruncated("s1", 3, 21))

        assertEquals(Rewind("m3", 3, "", sending = true), vm.state.value.rewind)
        assertEquals("nuevo", vm.state.value.draft)
        gate.complete(ApiResult.Ok(SendResult(SendState.STARTED)))
        assertNull(vm.state.value.rewind)
        assertEquals("", vm.state.value.draft)
        assertEquals(listOf("a", "b", "nuevo"), vm.texts())
    }

    @Test
    fun `a rewind also erases the later bubbles that have no id yet`() {
        conversation()
        val vm = vm()
        emit(ServerEvent.MessageCreated("s1", message(null, "user", "sin id"), 20))
        vm.startRewind("m3")
        vm.setDraft("nuevo")

        vm.send()

        assertEquals(listOf("a", "b", "nuevo"), vm.texts())
    }

    @Test
    fun `a rewind without network erases nothing, is not queued and keeps the rewind and the draft`() {
        conversation()
        val vm = vm()
        vm.startRewind("m3")
        vm.setDraft("c editado")
        source.rewindAnswer = ApiResult.NetworkError(IOException("offline"))
        // The check that follows finds the message still there: the server did not take it.
        source.pages += page(message(4, "assistant", "d"), message(3, "user", "c"), message(2, "assistant", "b"), message(1, "user", "a"))

        vm.send()

        val state = vm.state.value
        assertEquals(listOf("a", "b", "c", "d"), vm.texts())
        assertTrue(source.droppedFrom.isEmpty())
        assertTrue(source.queued.value.isEmpty())
        assertEquals(Rewind("m3", 3, "", sending = false), state.rewind)
        assertEquals("c editado", state.draft)
        assertIs<ChatProblem.RewindFailed>(state.problem)
        assertIs<ApiResult.NetworkError>((state.problem as ChatProblem.RewindFailed).error)
    }

    @Test
    fun `a rewind the server refuses shows why and keeps the rewind`() {
        conversation()
        val vm = vm()
        vm.startRewind("m3")
        source.rewindAnswer = ApiResult.HttpError(409, "turno_en_curso", "")

        vm.send()

        val state = vm.state.value
        assertEquals(listOf("a", "b", "c", "d"), vm.texts())
        assertTrue(source.droppedFrom.isEmpty())
        assertEquals("turno_en_curso", ((state.problem as ChatProblem.RewindFailed).error as ApiResult.HttpError).error)
        assertEquals(3L, state.rewind?.fromId)
        assertFalse(state.rewind!!.sending)
        assertEquals("c", state.draft)
    }

    @Test
    fun `a turn starting cancels an open rewind and restores the draft`() {
        conversation()
        val vm = vm()
        vm.setDraft("a medias")
        vm.startRewind("m3")

        emit(ServerEvent.TurnStarted("s1"))

        assertNull(vm.state.value.rewind)
        assertEquals("a medias", vm.state.value.draft)
        assertEquals(listOf("a", "b", "c", "d"), vm.texts())
        assertTrue(vm.state.value.turn != null)
    }

    @Test
    fun `the turn of our own rewind starting before the answer does not cancel it`() {
        conversation()
        val vm = vm()
        vm.startRewind("m3")
        vm.setDraft("c editado")
        val answer = CompletableDeferred<ApiResult<SendResult>>()
        source.rewindAnswer = ApiResult.Ok(SendResult(SendState.STARTED))
        // The answer arrives after the stream's turn.started.
        source.rewindGate = answer

        vm.send()
        emit(ServerEvent.TurnStarted("s1"))
        answer.complete(ApiResult.Ok(SendResult(SendState.STARTED)))

        assertEquals(listOf("a", "b", "c editado"), vm.texts() + vm.state.value.turn!!.items.map { it.text })
        assertNull(vm.state.value.rewind)
        assertEquals("", vm.state.value.draft)
    }

    @Test
    fun `a truncation from another device removes the erased bubbles but not one sent from here`() {
        conversation()
        val vm = vm()
        vm.setDraft("nuevo"); vm.send()

        emit(ServerEvent.MessagesTruncated("s1", 3, 30))

        assertEquals(listOf("a", "b", "nuevo"), vm.texts())
        assertTrue(vm.state.value.messages.last().pending)
    }

    @Test
    fun `a truncation of another session changes nothing`() {
        conversation()
        val vm = vm()

        emit(ServerEvent.MessagesTruncated("otra", 1, 30))

        assertEquals(listOf("a", "b", "c", "d"), vm.texts())
    }

    @Test
    fun `a truncation while rewinding to an erased message ends the rewind`() {
        conversation()
        val vm = vm()
        vm.setDraft("a medias")
        vm.startRewind("m3")

        emit(ServerEvent.MessagesTruncated("s1", 2, 30))

        assertNull(vm.state.value.rewind)
        assertEquals("a medias", vm.state.value.draft)
        assertEquals(listOf("a"), vm.texts())
    }

    @Test
    fun `a finished turn refreshes the newest page quietly so the last user message gets its id`() {
        source.pages += page(message(1, "assistant", "hola"))
        val vm = vm()
        vm.setDraft("pregunta")
        vm.send()
        emit(ServerEvent.TurnStarted("s1"))
        emit(ServerEvent.MessageCreated("s1", message(3, "assistant", "respuesta"), 6))
        assertNull(vm.state.value.messages.first { it.text == "pregunta" }.id)
        source.pages += page(message(3, "assistant", "respuesta"), message(2, "user", "pregunta"), message(1, "assistant", "hola"))
        val gate = CompletableDeferred<Unit>()
        source.pageGate = gate

        emit(ServerEvent.TurnFinished("s1", 7))

        // Still on the way: no spinner, the conversation stays as it was.
        assertFalse(vm.state.value.loading)
        assertNull(vm.state.value.turn)
        gate.complete(Unit)

        assertFalse(vm.state.value.loading)
        assertEquals(listOf("hola", "pregunta", "respuesta"), vm.texts())
        assertEquals(listOf<Long?>(1, 2, 3), vm.state.value.messages.map { it.id })
        assertTrue(vm.state.value.canRewind(vm.bubble(2)))
    }

    @Test
    fun `a failed quiet refresh after a turn says nothing`() {
        conversation()
        val vm = vm()
        emit(ServerEvent.TurnStarted("s1"))
        source.pages += ApiResult.NetworkError(IOException("offline"))

        emit(ServerEvent.TurnFinished("s1", 7))

        assertNull(vm.state.value.problem)
        assertEquals(listOf("a", "b", "c", "d"), vm.texts())
    }

    @Test
    fun `a quiet refresh keeps the older history already paged in and its cursor`() {
        source.pages += page(message(4, "assistant", "d"), message(3, "user", "c"), next = 3)
        source.pages += page(message(2, "assistant", "b"), message(1, "user", "a"))
        val vm = vm()
        vm.loadOlder()
        assertNull(vm.state.value.olderCursor)
        emit(ServerEvent.TurnStarted("s1"))
        source.pages += page(message(5, "assistant", "e"), message(4, "assistant", "d"), message(3, "user", "c"), next = 3)

        emit(ServerEvent.TurnFinished("s1", 7))

        assertEquals(listOf("a", "b", "c", "d", "e"), vm.texts())
        assertNull(vm.state.value.olderCursor)
    }

    @Test
    fun `a quiet refresh that answers after a truncation is dropped`() {
        conversation()
        val vm = vm()
        emit(ServerEvent.TurnStarted("s1"))
        source.pages += page(message(4, "assistant", "d"), message(3, "user", "c"), message(2, "assistant", "b"), message(1, "user", "a"))
        val gate = CompletableDeferred<Unit>()
        source.pageGate = gate
        emit(ServerEvent.TurnFinished("s1", 7))

        emit(ServerEvent.MessagesTruncated("s1", 3, 30))
        gate.complete(Unit)

        assertEquals(listOf("a", "b"), vm.texts())
    }

    @Test
    fun `a quiet refresh on its way does not hold back the next events`() {
        conversation()
        val vm = vm()
        emit(ServerEvent.TurnStarted("s1"))
        source.pages += page(message(4, "assistant", "d"))
        source.pageGate = CompletableDeferred()

        emit(ServerEvent.TurnFinished("s1", 7))
        emit(ServerEvent.TurnStarted("s1"))

        assertNotNull(vm.state.value.turn)
    }

    @Test
    fun `a rewind cut off after the server took it is finished from the server's copy`() {
        conversation()
        val vm = vm()
        vm.startRewind("m3")
        vm.setDraft("nuevo")
        source.rewindAnswer = ApiResult.NetworkError(IOException("timeout"))
        source.pages += page(message(5, "user", "nuevo"), message(2, "assistant", "b"), message(1, "user", "a"))

        vm.send()

        val state = vm.state.value
        assertEquals(listOf("a", "b", "nuevo"), vm.texts())
        assertNull(state.rewind)
        assertEquals("", state.draft)
        assertNull(state.problem)
    }

    @Test
    fun `a rewind cut off that cannot be checked says so and keeps the rewind`() {
        conversation()
        val vm = vm()
        vm.startRewind("m3")
        vm.setDraft("nuevo")
        source.rewindAnswer = ApiResult.NetworkError(IOException("timeout"))
        source.pages += ApiResult.NetworkError(IOException("offline"))

        vm.send()

        val state = vm.state.value
        assertEquals(listOf("a", "b", "c", "d"), vm.texts())
        assertTrue(source.droppedFrom.isEmpty())
        assertEquals(Rewind("m3", 3, "", sending = false), state.rewind)
        assertEquals("nuevo", state.draft)
        assertEquals(ChatProblem.RewindUnconfirmed, state.problem)
    }

    @Test
    fun `a rewind to a message that is gone closes the rewind and keeps what was typed`() {
        conversation()
        val vm = vm()
        vm.startRewind("m3")
        vm.setDraft("c editado")
        source.rewindAnswer = ApiResult.HttpError(422, "rebobinado_invalido", "")
        source.pages += page(message(2, "assistant", "b"), message(1, "user", "a"))

        vm.send()

        val state = vm.state.value
        assertNull(state.rewind)
        assertEquals("c editado", state.draft)
        assertEquals("rebobinado_invalido", ((state.problem as ChatProblem.RewindFailed).error as ApiResult.HttpError).error)
        assertEquals(listOf("a", "b"), vm.texts())
    }

    @Test
    fun `a 422 while the server still holds the message erases nothing and closes the rewind`() {
        conversation()
        val vm = vm()
        vm.startRewind("m3")
        vm.setDraft("c editado")
        source.rewindAnswer = ApiResult.HttpError(422, "rebobinado_invalido", "")
        source.pages += page(message(4, "assistant", "d"), message(3, "user", "c"), message(2, "assistant", "b"), message(1, "user", "a"))

        vm.send()

        val state = vm.state.value
        assertEquals(listOf("a", "b", "c", "d"), vm.texts())
        assertTrue(source.droppedFrom.isEmpty())
        assertNull(state.rewind)
        assertEquals("c editado", state.draft)
        assertIs<ChatProblem.RewindFailed>(state.problem)
    }

    @Test
    fun `a rewind cut off whose new message is not saved yet keeps what was typed`() {
        conversation()
        val vm = vm()
        vm.startRewind("m3")
        vm.setDraft("nuevo")
        source.rewindAnswer = ApiResult.NetworkError(IOException("timeout"))
        source.pages += page(message(2, "assistant", "b"), message(1, "user", "a"))

        vm.send()

        val state = vm.state.value
        assertEquals(listOf("a", "b"), vm.texts())
        assertNull(state.rewind)
        assertEquals("nuevo", state.draft)
    }

    @Test
    fun `a rewind cut off whose check does not reach back to the message cannot be confirmed`() {
        conversation()
        val vm = vm()
        vm.startRewind("m3")
        vm.setDraft("nuevo")
        source.rewindAnswer = ApiResult.NetworkError(IOException("timeout"))
        source.pages += page(message(40, "assistant", "z"), next = 40)

        vm.send()

        val state = vm.state.value
        assertEquals(listOf("z"), vm.texts())
        assertEquals(Rewind("m3", 3, "", sending = false), state.rewind)
        assertEquals(ChatProblem.RewindUnconfirmed, state.problem)
    }

    @Test
    fun `a quiet refresh that no longer meets the paged history starts over from it`() {
        source.pages += page(message(4, "assistant", "d"), message(3, "user", "c"), next = 3)
        source.pages += page(message(2, "assistant", "b"), message(1, "user", "a"))
        val vm = vm()
        vm.loadOlder()
        emit(ServerEvent.TurnStarted("s1"))
        source.pages += page(message(10, "assistant", "j"), message(9, "user", "i"), next = 9)

        emit(ServerEvent.TurnFinished("s1", 7))

        assertEquals(listOf("i", "j"), vm.texts())
        assertEquals(9L, vm.state.value.olderCursor)
    }

    @Test
    fun `a plain send without a rewind still uses the normal request`() {
        conversation()
        val vm = vm()
        vm.setDraft("hola")

        vm.send()

        assertEquals(listOf("hola"), source.sent)
        assertTrue(source.rewinds.isEmpty())
        assertTrue(source.droppedFrom.isEmpty())
        assertEquals(listOf("a", "b", "c", "d", "hola"), vm.texts())
    }

    @Test
    fun `turn finished still clears the turn`() {
        conversation()
        val vm = vm()
        emit(ServerEvent.TurnStarted("s1"))
        assertTrue(vm.state.value.turn != null)
        source.pages += page(message(4, "assistant", "d"), message(3, "user", "c"), message(2, "assistant", "b"), message(1, "user", "a"))

        emit(ServerEvent.TurnFinished("s1", 9))

        assertNull(vm.state.value.turn)
    }

    // --- opened on a message (media-library S9) -------------------------------------------

    private fun around(vararg newestFirst: Message, next: Long? = null, newer: Long? = null) =
        ApiResult.Ok(MessagePage(newestFirst.toList(), next, newer))

    private fun missing() = ApiResult.HttpError(404, "mensaje_no_encontrado", "no existe")

    @Test
    fun `opening on a message asks for the page around it and never for the newest`() {
        source.aroundPages += around(
            message(7, "assistant", "g"), message(6, "user", "f"), message(5, "assistant", "e"), message(4, "user", "d"),
            next = 4, newer = 7,
        )

        val vm = vm(focus = 5)

        assertEquals(listOf(5L), source.arounds)
        assertTrue(source.pageCursors.isEmpty())
        assertEquals(listOf("d", "e", "f", "g"), vm.texts())
        assertEquals(4L, vm.state.value.olderCursor)
        assertEquals(7L, vm.state.value.newerCursor)
        assertEquals(5L, vm.state.value.focusId)
        assertEquals(5L, vm.state.value.highlightId)
        assertTrue(vm.state.value.highlightOn)
        assertFalse(vm.state.value.loading)
        assertEquals(1, source.opened)
        assertEquals(1, source.caughtUp, "the copy is up to date for the next time")
    }

    @Test
    fun `the highlight goes off after a couple of seconds and the scroll request is answered`() {
        source.aroundPages += around(message(5, "assistant", "e"), message(4, "user", "d"))
        val vm = vm(focus = 5)

        vm.focusHandled()
        assertNull(vm.state.value.focusId)
        assertTrue(vm.state.value.highlightOn)
        main.dispatcher.scheduler.advanceTimeBy(HIGHLIGHT_MS + 1)

        assertFalse(vm.state.value.highlightOn)
        assertEquals(5L, vm.state.value.highlightId)
    }

    @Test
    fun `older pages of an opened window go before it and newer ones after it, in order`() {
        source.aroundPages += around(message(6, "user", "f"), message(5, "assistant", "e"), next = 5, newer = 6)
        source.pages += page(message(9, "assistant", "i"), next = 9)
        source.pages += page(message(4, "user", "d"), message(3, "assistant", "c"), next = 3)
        source.afterPages += around(message(8, "user", "h"), message(7, "assistant", "g"), newer = 8)
        source.afterPages += around(message(9, "assistant", "i"))
        val vm = vm(focus = 5)

        vm.loadOlder()
        vm.loadNewer()
        assertEquals(listOf("c", "d", "e", "f", "g", "h"), vm.texts())
        assertEquals(8L, vm.state.value.newerCursor)
        vm.loadNewer()

        assertEquals(listOf("c", "d", "e", "f", "g", "h", "i"), vm.texts())
        assertEquals(listOf<Long?>(null, 5), source.pageCursors)
        assertEquals(listOf(6L, 8L), source.afters)
        assertNull(vm.state.value.newerCursor)
        assertEquals(3L, vm.state.value.olderCursor)
        // Offline history S4: the pages around and after are kept like any other.
    }

    @Test
    fun `a live message while newer history remains waits and takes its place when the newest is reached`() {
        source.aroundPages += around(message(5, "assistant", "e"), message(4, "user", "d"), newer = 5)
        source.afterPages += around(message(7, "assistant", "g"), message(6, "user", "f"))
        val vm = vm(focus = 4)

        emit(ServerEvent.MessageCreated("s1", message(8, "assistant", "h"), 31))
        assertEquals(listOf("d", "e"), vm.texts())
        assertTrue(source.reads.isEmpty())
        vm.loadNewer()

        assertEquals(listOf("d", "e", "f", "g", "h"), vm.texts())
        assertEquals(listOf(31L), source.reads)
    }

    @Test
    fun `a live message in a window that already reaches the newest is appended at once`() {
        source.aroundPages += around(message(5, "assistant", "e"), message(4, "user", "d"))
        val vm = vm(focus = 4)

        emit(ServerEvent.MessageCreated("s1", message(6, "assistant", "f"), 31))

        assertEquals(listOf("d", "e", "f"), vm.texts())
    }

    @Test
    fun `a rewind that erased the newer history leaves the window as the newest`() {
        source.aroundPages += around(message(5, "assistant", "e"), message(4, "user", "d"), newer = 5)
        val vm = vm(focus = 4)
        emit(ServerEvent.MessageCreated("s1", message(9, "assistant", "z"), 31))

        emit(ServerEvent.MessagesTruncated("s1", 5, 32))

        assertEquals(listOf("d"), vm.texts())
        assertNull(vm.state.value.newerCursor)
        assertTrue(source.afters.isEmpty())
    }

    @Test
    fun `go to newest drops the window and loads the newest page, then live messages append again`() {
        source.aroundPages += around(message(5, "assistant", "e"), message(4, "user", "d"), newer = 5)
        source.pages += page(message(12, "assistant", "l"), message(11, "user", "k"))
        val vm = vm(focus = 4)

        vm.goToNewest()

        assertEquals(listOf<Long?>(null), source.pageCursors)
        assertEquals(listOf("k", "l"), vm.texts())
        assertNull(vm.state.value.newerCursor)
        assertNull(vm.state.value.highlightId)
        emit(ServerEvent.MessageCreated("s1", message(13, "user", "m"), 40))
        assertEquals(listOf("k", "l", "m"), vm.texts())
    }

    @Test
    fun `a missing message falls back to the normal chat with a short notice`() {
        source.aroundPages += missing()
        source.pages += page(message(2, "assistant", "b"), message(1, "user", "a"))

        val vm = vm(focus = 99)

        assertEquals(listOf("a", "b"), vm.texts())
        assertEquals(listOf<Long?>(null), source.pageCursors)
        assertEquals(ChatProblem.MessageNotFound, vm.state.value.problem)
        assertNull(vm.state.value.newerCursor)
        assertNull(vm.state.value.focusId)
    }

    @Test
    fun `without network the focus falls back to the kept copy and the load failure`() {
        source.copy.holds(message(1, "user", "hola"))
        source.aroundPages += ApiResult.NetworkError(IOException("offline"))
        source.pages += ApiResult.NetworkError(IOException("offline"))

        val vm = vm(focus = 1)

        assertEquals(listOf("hola"), vm.texts())
        assertEquals(ChatProblem.LoadFailed, vm.state.value.problem)
    }

    @Test
    fun `focusing a message already on screen scrolls and highlights it without a request`() {
        conversation()
        val vm = vm()
        val id = vm.state.value.messages.first().id!!

        vm.focusOn(id)

        assertEquals(id, vm.state.value.focusId)
        assertEquals(id, vm.state.value.highlightId)
        assertTrue(source.arounds.isEmpty())
    }

    @Test
    fun `focusing a message that is not loaded replaces the window with the page around it`() {
        conversation()
        val vm = vm()
        source.aroundPages += around(message(52, "assistant", "y"), message(51, "user", "x"), next = 51, newer = 52)

        vm.focusOn(51)

        assertEquals(listOf(51L), source.arounds)
        assertEquals(listOf("x", "y"), vm.texts())
        assertEquals(51L, vm.state.value.highlightId)
    }

    @Test
    fun `a reconnect does not pull an opened window to the newest page`() {
        source.aroundPages += around(message(5, "assistant", "e"), message(4, "user", "d"), newer = 5)
        val vm = vm(focus = 4)

        check(source.reconnected.tryEmit(Unit))

        assertEquals(listOf("d", "e"), vm.texts())
        assertTrue(source.pageCursors.isEmpty())
    }

    @Test
    fun `sending from an opened window goes back to the newest first`() {
        source.aroundPages += around(message(5, "assistant", "e"), message(4, "user", "d"), newer = 5)
        source.pages += page(message(12, "assistant", "l"), message(11, "user", "k"))
        val vm = vm(focus = 4)
        vm.setDraft("hola")

        vm.send()

        assertEquals(listOf("hola"), source.sent)
        assertEquals(listOf("k", "l", "hola"), vm.texts())
        assertNull(vm.state.value.newerCursor)
    }

    /** Regression: a chat opened without a message never asks around/after and keeps appending live messages. */
    @Test
    fun `opening normally never asks around or after`() {
        conversation()

        val vm = vm()
        emit(ServerEvent.MessageCreated("s1", message(5, "assistant", "e"), 31))

        assertTrue(source.arounds.isEmpty() && source.afters.isEmpty())
        assertEquals(listOf<Long?>(null), source.pageCursors)
        assertNull(vm.state.value.newerCursor)
        assertNull(vm.state.value.focusId)
        assertEquals("e", vm.texts().last())
    }

    // --- opened on the first unread message (first-unread S2-S4) ----------------------------

    private fun toolCall(id: Long) =
        Message(id, "assistant", "", "2026-12-03T10:00:00+00:00", toolCalls = listOf(call("c$id", "buscar", "{}")))

    @Test
    fun `an unread session with a read mark opens on the page around the mark, with the line on the first newer message`() {
        source.unread = true
        readMark.mark = 5
        source.aroundPages += around(
            message(8, "assistant", "h"), message(7, "assistant", "g"), message(6, "assistant", "f"), message(5, "user", "e"), message(4, "assistant", "d"),
            next = 4,
        )

        val vm = vm()

        assertEquals(listOf(5L), source.arounds)
        assertTrue(source.pageCursors.isEmpty())
        assertEquals(listOf("d", "e", "f", "g", "h"), vm.texts())
        assertEquals("m6", vm.state.value.newFromKey)
        assertEquals(3, vm.state.value.newCount())
        assertTrue(vm.state.value.unreadScroll)
        assertNull(vm.state.value.focusId)
        assertNull(vm.state.value.highlightId)
        assertFalse(vm.state.value.loading)
        assertEquals(1, source.opened)
    }

    @Test
    fun `the line goes above tool calls made after the mark, and they do not count as messages`() {
        source.unread = true
        readMark.mark = 5
        source.aroundPages += around(message(7, "assistant", "g"), toolCall(6), message(5, "user", "e"))

        val vm = vm()

        assertEquals(ChatRole.TOOLS, vm.state.value.messages[1].role)
        assertEquals(vm.state.value.messages[1].key, vm.state.value.newFromKey)
        assertEquals(1, vm.state.value.newCount())
    }

    @Test
    fun `a session read already opens at the newest even with a read mark`() {
        readMark.mark = 5
        source.pages += page(message(6, "assistant", "f"), message(5, "user", "e"))

        val vm = vm()

        assertTrue(source.arounds.isEmpty())
        assertEquals(listOf<Long?>(null), source.pageCursors)
        assertNull(vm.state.value.newFromKey)
        assertFalse(vm.state.value.unreadScroll)
    }

    @Test
    fun `an unread session without a read mark opens at the newest`() {
        source.unread = true
        source.pages += page(message(6, "assistant", "f"), message(5, "user", "e"))

        val vm = vm()

        assertTrue(source.arounds.isEmpty())
        assertNull(vm.state.value.newFromKey)
    }

    @Test
    fun `nothing newer than the mark opens at the newest without a line`() {
        source.unread = true
        readMark.mark = 6
        source.aroundPages += around(message(6, "assistant", "f"), message(5, "user", "e"))
        source.pages += page(message(6, "assistant", "f"), message(5, "user", "e"))

        val vm = vm()

        assertEquals(listOf<Long?>(null), source.pageCursors)
        assertNull(vm.state.value.newFromKey)
        assertFalse(vm.state.value.unreadScroll)
    }

    @Test
    fun `a mark whose message is gone opens at the newest with no error`() {
        source.unread = true
        readMark.mark = 5
        source.aroundPages += missing()
        source.pages += page(message(9, "assistant", "i"))

        val vm = vm()

        assertEquals(listOf("i"), vm.texts())
        assertNull(vm.state.value.newFromKey)
        assertNull(vm.state.value.problem)
    }

    @Test
    fun `the scroll to the line is asked once`() {
        source.unread = true
        readMark.mark = 5
        source.aroundPages += around(message(6, "assistant", "f"), message(5, "user", "e"))
        val vm = vm()

        vm.unreadHandled()

        assertFalse(vm.state.value.unreadScroll)
        assertEquals("m6", vm.state.value.newFromKey)
    }

    @Test
    fun `the newest message shown becomes the read mark, and new ones move it`() {
        source.pages += page(message(6, "assistant", "f"), message(5, "user", "e"))
        val vm = vm()

        assertEquals(6L, readMark.mark)
        emit(ServerEvent.MessageCreated("s1", message(7, "assistant", "g"), 3))

        assertEquals(listOf("e", "f", "g"), vm.texts())
        assertEquals(7L, readMark.mark)
    }

    @Test
    fun `the read mark waits while newer history is still to be paged in`() {
        source.unread = true
        readMark.mark = 5
        source.aroundPages += around(message(7, "assistant", "g"), message(6, "assistant", "f"), message(5, "user", "e"), newer = 7)
        source.afterPages += around(message(9, "assistant", "i"), message(8, "assistant", "h"))
        val vm = vm()

        assertTrue(readMark.written.isEmpty())
        vm.loadNewer()

        assertEquals(listOf(9L), readMark.written)
        assertEquals(4, vm.state.value.newCount())
    }

    @Test
    fun `following the newest after opening on the first unread lets the list follow new messages again`() {
        source.unread = true
        readMark.mark = 5
        source.aroundPages += around(message(6, "assistant", "f"), message(5, "user", "e"))
        val vm = vm()

        vm.goToNewest()

        assertEquals(listOf("e", "f"), vm.texts())
        assertEquals("m6", vm.state.value.newFromKey)
        assertTrue(source.pageCursors.isEmpty())
    }

    @Test
    fun `the person's own messages after the mark stay above the line and do not count`() {
        source.unread = true
        readMark.mark = 5
        source.aroundPages += around(
            message(9, "assistant", "i"), message(8, "user", "h"), message(7, "assistant", "g"), message(6, "user", "f"), message(5, "assistant", "e"),
        )

        val vm = vm()

        assertEquals("m7", vm.state.value.newFromKey)
        assertEquals(2, vm.state.value.newCount())
    }

    @Test
    fun `only the person's own messages after the mark open at the newest without a line`() {
        source.unread = true
        readMark.mark = 5
        source.aroundPages += around(message(6, "user", "f"), message(5, "assistant", "e"))
        source.pages += page(message(6, "user", "f"), message(5, "assistant", "e"))

        val vm = vm()

        assertNull(vm.state.value.newFromKey)
    }

    // --- everything shown comes from the device copy (chat-sync S12-S15) -------------------------

    private fun ChatViewModel.running() = state.value.turn!!.items.flatMap { it.tools }.map { it.name }

    @Test
    fun `what reaches the copy shows without asking the server`() {
        conversation()
        val vm = vm()

        source.copy.holds(message(3, "user", "c"), message(4, "assistant", "d"), message(5, "user", "desde Telegram"))

        assertEquals(listOf("c", "d", "desde Telegram"), vm.texts())
        assertEquals(1, source.caughtUp)
    }

    /** The original problem: leaving during a turn and coming back showed neither the message nor the steps. */
    @Test
    fun `opened during a turn, the message and the steps so far show from the copy, offline too`() {
        source.session = session(working = true)
        val step = Message(4, "assistant", "Busco", null, toolCalls = listOf(call("c1", "web", "{}")))
        source.copy.holds(message(1, "user", "a"), message(2, "assistant", "b"), message(3, "user", "Busca casas"), step)
        source.pages += ApiResult.NetworkError(IOException("offline"))

        val vm = vm()

        assertEquals(listOf("a", "b", "Busca casas", "Busco", ""), vm.texts())
        assertEquals(listOf(ToolRun("web", null)), vm.state.value.messages.last().tools)
        assertNotNull(vm.state.value.turn)

        // What comes next is live, and what was there stays once.
        emit(ServerEvent.ToolStarted("s1", "maps"))
        assertEquals(listOf("a", "b", "Busca casas", "Busco", ""), vm.texts())
        assertEquals(listOf("maps"), vm.running())
    }

    @Test
    fun `a step that comes while the chat decides where to open is not lost`() {
        source.unread = true
        source.session = session(working = true)
        readMark.mark = 5
        val answer = CompletableDeferred<Unit>()
        source.pageGate = answer
        source.pages += page(message(6, "assistant", "f"), message(5, "user", "e"))
        val vm = vm()
        // The server answered already without this call; the answer is still on its way.
        emit(ServerEvent.ToolStarted("s1", "web"))
        source.pages += page(Message(7, "assistant", "", null, toolCalls = listOf(call("c1", "web", "{}"))), message(6, "assistant", "f"), message(5, "user", "e"))

        answer.complete(Unit)

        val calls = vm.state.value.messages.flatMap { it.tools }.map { it.name } + vm.running()
        assertEquals(listOf("web"), calls)
        assertEquals("m6", vm.state.value.newFromKey)
    }

    @Test
    fun `an old reading of the copy does not cover a newer one`() {
        conversation()
        val vm = vm()
        val reading = CompletableDeferred<Unit>()
        source.readGate = reading
        emit(ServerEvent.TurnFinished("s1", 5))

        emit(ServerEvent.MessageCreated("s1", message(5, "assistant", "e"), 6))
        source.readGate = null
        reading.complete(Unit)

        assertEquals(listOf("a", "b", "c", "d", "e"), vm.texts())
    }

    @Test
    fun `the unread line comes from the copy, offline too`() {
        source.unread = true
        readMark.mark = 2
        source.copy.holds(message(1, "user", "a"), message(2, "assistant", "b"), message(3, "user", "c"), message(4, "assistant", "d"))
        source.pages += ApiResult.NetworkError(IOException("offline"))

        val vm = vm()

        assertEquals(listOf("a", "b", "c", "d"), vm.texts())
        assertEquals("m4", vm.state.value.newFromKey)
        assertTrue(source.arounds.isEmpty())
    }

    @Test
    fun `a message the copy holds is opened from it, offline too`() {
        source.copy.holds(message(1, "user", "a"), message(2, "assistant", "b"), message(3, "user", "c"))
        source.pages += ApiResult.NetworkError(IOException("offline"))

        val vm = vm(focus = 2)

        assertEquals(listOf("a", "b", "c"), vm.texts())
        assertEquals(2L, vm.state.value.highlightId)
        assertTrue(source.arounds.isEmpty())
    }

    @Test
    fun `going from a window to a message the copy holds shows the copy`() {
        source.copy.holds(message(40, "user", "x"), message(41, "assistant", "y"), hasOlder = true)
        source.aroundPages += around(message(6, "user", "f"), message(5, "assistant", "e"), next = 5, newer = 6)
        val vm = vm(focus = 5)
        assertEquals(listOf("e", "f"), vm.texts())

        vm.focusOn(41)

        assertEquals(listOf("x", "y"), vm.texts())
        assertEquals(41L, vm.state.value.highlightId)
        assertNull(vm.state.value.newerCursor)
        assertEquals(listOf(5L), source.arounds)
    }

    @Test
    fun `older history stays on screen when the copy changes`() {
        source.pages += page(message(4, "assistant", "d"), message(3, "user", "c"), next = 3)
        source.pages += page(message(2, "assistant", "b"), message(1, "user", "a"))
        val vm = vm()
        vm.loadOlder()

        emit(ServerEvent.MessageCreated("s1", message(5, "user", "e"), 6))

        assertEquals(listOf("a", "b", "c", "d", "e"), vm.texts())
        assertNull(vm.state.value.olderCursor)
    }

    // --- live steps and the copy's, each once (chat-sync S13) -------------------------------------

    private val c1 = call("c1", "maps", "{}")
    private val c2 = call("c2", "tts", "{}")
    private fun ChatViewModel.everyTool() =
        (state.value.messages + state.value.turn?.items.orEmpty()).flatMap { it.tools }.map { it.name }
    private fun ChatViewModel.everyText() =
        (state.value.messages + state.value.turn?.items.orEmpty()).filter { it.role != ChatRole.TOOLS }.map { it.text }

    /** Chat opened mid-turn, one assistant row with two calls; the second starts afterwards. */
    @Test
    fun `a message with two calls shows each once when opened during the first`() {
        val user = message(1, "user", "hola")
        val calls = Message(2, "assistant", "", null, toolCalls = listOf(c1, c2))
        source.session = session(working = true)
        source.pages += page(calls, user)
        val vm = vm()
        assertEquals(listOf("maps", "tts"), vm.everyTool())
        emit(ServerEvent.ToolFinished("s1", "maps", true))
        emit(ServerEvent.ToolStarted("s1", "tts"))
        assertEquals(listOf("maps", "tts"), vm.everyTool())
        waitToolDetail()
        assertEquals(listOf("maps", "tts"), vm.everyTool())
    }

    /** Same with a reconnect in the middle of a turn followed live. */
    @Test
    fun `a message with two calls shows each once after a reconnect during the first`() {
        val user = message(1, "user", "hola")
        val calls = Message(2, "assistant", "", null, toolCalls = listOf(c1, c2))
        source.copy.holds(user)
        val vm = vm()
        emit(ServerEvent.TurnStarted("s1"))
        emit(ServerEvent.ToolStarted("s1", "maps"))
        source.pages += page(calls, user)
        check(source.reconnected.tryEmit(Unit))
        assertEquals(listOf("maps", "tts"), vm.everyTool())
        emit(ServerEvent.ToolFinished("s1", "maps", true))
        emit(ServerEvent.ToolStarted("s1", "tts"))
        assertEquals(listOf("maps", "tts"), vm.everyTool())
    }

    /** The events of a row arrive after the catch-up that already brought it. */
    @Test
    fun `events told after the copy holds their message add nothing`() {
        val user = message(1, "user", "hola")
        val row = Message(2, "assistant", "Miro", null, toolCalls = listOf(c1))
        source.session = session(working = true)
        source.pages += page(row, user)
        val vm = vm()
        emit(ServerEvent.TurnIntermediate("s1", "Miro"))
        emit(ServerEvent.ToolStarted("s1", "maps"))
        assertEquals(listOf("hola", "Miro"), vm.everyText())
        assertEquals(listOf("maps"), vm.everyTool())
    }

    /** Calls keep coming while the server answers. */
    @Test
    fun `calls announced while the server answers are not lost`() {
        val user = message(1, "user", "hola")
        source.copy.holds(user)
        val vm = vm()
        emit(ServerEvent.TurnStarted("s1"))
        val gate = CompletableDeferred<Unit>()
        source.pageGate = gate
        fun row(id: Long, name: String) = Message(id, "assistant", "", null, toolCalls = listOf(call("k$id", name, "{}")))
        // each catch-up holds the rows stored before it was asked
        source.pages += page(user)
        source.pages += page(row(2, "t0"), user)
        source.pages += page(row(3, "t1"), row(2, "t0"), user)
        check(source.reconnected.tryEmit(Unit))
        // one call announced while each of the three catch-ups is in flight
        val gates = listOf(gate, CompletableDeferred(), CompletableDeferred<Unit>())
        for (i in 0..2) {
            source.pageGate = gates.getOrNull(i + 1)
            emit(ServerEvent.ToolStarted("s1", "t$i"))
            gates[i].complete(Unit)
        }
        assertEquals(listOf("t0", "t1", "t2"), vm.everyTool())
        // the debounced detail catch-up brings the third row too
        source.pageGate = null
        source.pages += page(row(4, "t2"), row(3, "t1"), row(2, "t0"), user)
        waitToolDetail()
        assertEquals(listOf("t0", "t1", "t2"), vm.everyTool())
    }

    /** A rewind made elsewhere whose new message reaches the copy before the chat hears of the erase. */
    @Test
    fun `a rewind told late does not take the new message with it`() {
        source.copy.holds(message(1, "user", "a"), message(2, "assistant", "b"))
        val vm = vm()
        val truncated = ServerEvent.MessagesTruncated("s1", 1, 10)
        val created = ServerEvent.MessageCreated("s1", message(3, "user", "a2"), 11)
        source.copy.apply(truncated, "s1")
        source.copy.apply(created, "s1")
        check(source.events.tryEmit(truncated))
        check(source.events.tryEmit(created))
        assertEquals(listOf("a2"), vm.everyText())
    }

    /** Focus on a message that is gone while an older page of the window is loading. */
    @Test
    fun `older history can be asked for again after going to a message that is gone`() {
        source.copy.holds(message(9, "user", "z"), hasOlder = true)
        source.aroundPages += ApiResult.Ok(MessagePage(listOf(message(3, "user", "c")), 3, 3))
        val vm = vm(focus = 3)
        val gate = CompletableDeferred<Unit>()
        source.pageGate = gate
        source.pages += page(message(9, "user", "z"), next = 9)
        vm.loadOlder()
        source.pages += page(message(2, "user", "b"))
        source.aroundPages += ApiResult.HttpError(404, "mensaje_no_encontrado", "x")
        source.pageGate = null
        source.pages += page(message(9, "user", "z"), next = 9)
        vm.focusOn(100)
        gate.complete(Unit)
        assertFalse(vm.state.value.loadingOlder)
    }
    /** A server that stores no tool rows (persist_tool_calls off): live steps must not depend on them. */
    @Test
    fun `on a server that stores no steps, a reconnect keeps the live ones`() {
        val user = message(1, "user", "hola")
        source.copy.holds(user)
        val vm = vm()
        emit(ServerEvent.TurnStarted("s1"))
        emit(ServerEvent.TurnIntermediate("s1", "Miro"))
        emit(ServerEvent.ToolStarted("s1", "maps"))
        check(source.reconnected.tryEmit(Unit))
        assertEquals(listOf("maps"), vm.everyTool())
        assertEquals(listOf("hola", "Miro"), vm.everyText())
    }

    /** The turn before was cut (failed or stopped) with no final answer; the next one calls the same tool. No reconnect. */
    @Test
    fun `a new turn leaves the steps of a cut turn where they were`() {
        val old = Message(2, "assistant", "", null, toolCalls = listOf(call("old", "maps", """{"q":"viejo"}""")))
        source.copy.holds(message(1, "user", "uno"), old, Message(3, "tool", "resultado viejo", null, toolCallId = "old"), message(4, "user", "dos"))
        val vm = vm()
        emit(ServerEvent.TurnStarted("s1"))
        emit(ServerEvent.ToolStarted("s1", "maps"))
        fun shape() = (vm.state.value.messages + vm.state.value.turn?.items.orEmpty()).map { bubble ->
            if (bubble.role == ChatRole.TOOLS) bubble.tools.joinToString { "${it.name}:${it.output}" } else bubble.text
        }
        assertEquals(listOf("uno", "maps:resultado viejo", "dos", "maps:null"), shape())
    }
}
