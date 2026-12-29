package dev.inaki.app.playback

import dev.inaki.app.data.media.MediaPin
import dev.inaki.app.data.media.PinnedFile
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Attachment
import dev.inaki.core.api.FileKind
import dev.inaki.core.api.FileOrigin
import dev.inaki.core.api.FilesOrder
import dev.inaki.core.api.FilesPage
import dev.inaki.core.api.FilesQuery
import dev.inaki.core.api.LibraryFile
import dev.inaki.core.api.Message
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.servers.LiveUpdate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** audio-cascade S2, S3, S6: the queue that plays the next audio when one ends. */
class CascadePlayerTest {
    @get:Rule
    val folder = TemporaryFolder()

    /**
     * A player with a playlist: [advance] is a track ending and the next one starting. As the
     * service does, a cascade's last track that ends stays loaded (ended, nothing playing) until
     * the app appends the next one, which then plays, or unloads it; any other track is unloaded.
     */
    private class PlaylistPlayer : AudioPlayer {
        val playlist = mutableListOf<AudioTrack>()
        var index = 0
        val played = mutableListOf<AudioTrack>()
        var stops = 0
        var pauses = 0
        private val state = MutableStateFlow<AudioPlayback?>(null)
        override val current: StateFlow<AudioPlayback?> = state

        override suspend fun play(track: AudioTrack): Boolean {
            playlist.forEach { it.pin.close() }
            playlist.clear()
            playlist += track
            played += track
            index = 0
            state.value = AudioPlayback(track.id, playing = true)
            return true
        }

        override suspend fun append(track: AudioTrack): Boolean {
            if (playlist.isEmpty()) {
                track.pin.close()
                return false
            }
            playlist += track
            if (state.value == null) {
                // Ended at the last one: the new one plays at once.
                index = playlist.lastIndex
                state.value = AudioPlayback(track.id, playing = true)
            }
            return true
        }

        fun advance() {
            if (index < playlist.lastIndex) {
                index++
                state.value = AudioPlayback(playlist[index].id, playing = true)
                return
            }
            if (!playlist[index].cascade) {
                playlist.forEach { it.pin.close() }
                playlist.clear()
            }
            state.value = null
        }

        override fun resume() = Unit

        override fun pause() {
            pauses++
            state.value = state.value?.copy(playing = false)
        }

        override fun seekTo(positionMs: Long) = Unit

        override fun progress(): AudioProgress? = null

        override fun stop() {
            stops++
            playlist.forEach { it.pin.close() }
            playlist.clear()
            state.value = null
        }

        fun ids() = playlist.map { it.id }
    }

    private inner class FakeSource : CascadeSource {
        val queries = mutableListOf<Pair<String, FilesQuery>>()
        val answers = ArrayDeque<ApiResult<FilesPage>>()
        val fetched = mutableListOf<String>()
        var fetchFails = false
        var fetchGate: CompletableDeferred<Unit>? = null
        var filesGate: CompletableDeferred<Unit>? = null
        val pins = mutableMapOf<String, Boolean>()
        override val events = MutableSharedFlow<LiveUpdate>(extraBufferCapacity = 16)

        override suspend fun files(serverId: String, query: FilesQuery): ApiResult<FilesPage> {
            queries += serverId to query
            filesGate?.let { gate ->
                filesGate = null
                gate.await()
            }
            return answers.removeFirstOrNull() ?: ApiResult.Ok(FilesPage(emptyList(), null))
        }

        override suspend fun fetch(serverId: String, file: LibraryFile): PinnedFile? {
            fetched += file.fileId
            // A download that finishes even after its cascade was replaced.
            fetchGate?.let { gate -> withContext(NonCancellable) { gate.await() } }
            if (fetchFails) return null
            pins[file.fileId] = false
            return PinnedFile(folder.newFile(), MediaPin { pins[file.fileId] = true })
        }
    }

    private val inner = PlaylistPlayer()
    private val source = FakeSource()
    private val enabled = MutableStateFlow(true)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val cascade = CascadePlayer(inner, source, enabled, scope)

    @After
    fun tearDown() = scope.cancel()

    private val chat = CascadeFrom("srv", FilesQuery(sessionId = "s1", order = FilesOrder.OLDEST), mapOf("s1" to TrackLabel("Lisboa", "Lisboa")))

    private fun audio(id: String, session: String = "s1", voice: Boolean = false) =
        LibraryFile(id, "$id.m4a", "audio/mp4", 10, sessionId = session, created = "2026-12-16T10:00:00+00:00", voice = voice)

    private fun next(vararg files: LibraryFile) = ApiResult.Ok(FilesPage(files.toList(), null))

    private var pinsOfFirst = 0

    private fun track(fileId: String, session: String = "s1") = AudioTrack(
        id = audioTrackId("srv", session, fileId),
        file = folder.newFile(),
        title = "$fileId.m4a",
        subtitle = "Lisboa",
        chat = ChatTarget("srv", session, "Lisboa"),
        pin = MediaPin { pinsOfFirst++ },
    )

    private fun play(track: AudioTrack, from: CascadeFrom? = chat) = runBlocking { cascade.play(track, from) }

    private fun arrives(session: String, mime: String = "audio/mp4", serverId: String = "srv") {
        val message = Message(50, "assistant", "", null, listOf(Attachment("new", "new.m4a", mime, 10)))
        check(source.events.tryEmit(LiveUpdate(serverId, StreamUpdate.Event(ServerEvent.MessageCreated(session, message, 90)))))
    }

    @Test
    fun `with the switch off an audio plays alone, as today`() {
        enabled.value = false

        play(track("a1"))

        assertEquals(listOf("srv/s1/file:a1"), inner.ids())
        assertFalse(inner.played.single().cascade)
        assertTrue(source.queries.isEmpty())
    }

    @Test
    fun `without a list to follow an audio plays alone`() {
        play(track("a1"), from = null)

        assertEquals(listOf("srv/s1/file:a1"), inner.ids())
        assertTrue(source.queries.isEmpty())
    }

    @Test
    fun `in a chat the session's next audio, oldest first, is fetched and queued behind the one playing`() {
        source.answers += next(audio("a2", voice = true))

        play(track("a1"))

        assertEquals(
            listOf("srv" to FilesQuery(sessionId = "s1", kind = FileKind.AUDIO, limit = 1, order = FilesOrder.OLDEST, afterFile = "a1")),
            source.queries,
        )
        assertEquals(listOf("srv/s1/file:a1", "srv/s1/file:a2"), inner.ids())
        val (first, queued) = inner.playlist
        assertTrue(first.cascade, "the first one is part of the cascade too: the notification shows previous and next")
        assertTrue(queued.cascade)
        assertTrue(queued.speech, "a voice note is speech")
        assertEquals("a2.m4a", queued.title)
        assertEquals("Lisboa", queued.subtitle)
        assertEquals(ChatTarget("srv", "s1", "Lisboa"), queued.chat)
    }

    @Test
    fun `when the next one starts, the one after it is fetched`() {
        source.answers += next(audio("a2"))
        source.answers += next(audio("a3"))
        play(track("a1"))

        inner.advance()

        assertEquals("a2", source.queries.last().second.afterFile)
        assertEquals(listOf("srv/s1/file:a1", "srv/s1/file:a2", "srv/s1/file:a3"), inner.ids())
        assertEquals(2, source.queries.size, "one fetch per audio started, not more")
    }

    @Test
    fun `in the library the next one is asked with the filters and the order of the cascade`() {
        val library = CascadeFrom(
            "srv",
            FilesQuery(origin = FileOrigin.AGENT, q = "nota", order = FilesOrder.OLDEST),
            mapOf("s2" to TrackLabel("Oporto", "Iñaki")),
        )
        source.answers += next(audio("b7", session = "s2"))

        play(track("a1"), from = library)

        assertEquals(
            FilesQuery(kind = FileKind.AUDIO, origin = FileOrigin.AGENT, q = "nota", order = FilesOrder.OLDEST, limit = 1, afterFile = "a1"),
            source.queries.single().second,
        )
        val queued = inner.playlist.last()
        assertEquals("srv/s2/file:b7", queued.id)
        assertEquals("Iñaki", queued.subtitle)
        assertEquals(ChatTarget("srv", "s2", "Oporto"), queued.chat)
    }

    @Test
    fun `at the end of the session a new audio that arrives joins the cascade`() {
        play(track("a1"))
        assertEquals(1, source.queries.size)

        arrives("other-session")
        arrives("s1", mime = "image/jpeg")
        arrives("s1", serverId = "another-server")
        assertEquals(1, source.queries.size, "not this session's audio")

        source.answers += next(audio("a2"))
        arrives("s1")

        assertEquals(2, source.queries.size)
        assertEquals("a1", source.queries.last().second.afterFile)
        assertEquals(listOf("srv/s1/file:a1", "srv/s1/file:a2"), inner.ids())
    }

    @Test
    fun `a next audio that cannot be downloaded ends the cascade after the current one`() {
        source.answers += next(audio("a2"))
        source.fetchFails = true

        play(track("a1"))
        arrives("s1")

        assertEquals(listOf("srv/s1/file:a1"), inner.ids())
        assertEquals(1, source.queries.size, "it does not skip ahead or try again")
    }

    @Test
    fun `a list that cannot be read ends the cascade after the current one`() {
        source.answers += ApiResult.NetworkError(IOException("offline"))

        play(track("a1"))
        arrives("s1")

        assertEquals(listOf("srv/s1/file:a1"), inner.ids())
        assertEquals(1, source.queries.size)
    }

    @Test
    fun `playing another audio starts a new cascade and what was fetched for the old one is let go`() {
        source.answers += next(audio("a2"))
        source.fetchGate = CompletableDeferred()
        play(track("a1"))

        source.answers += next(audio("x2", session = "s9"))
        val other = CascadeFrom("srv", FilesQuery(sessionId = "s9", order = FilesOrder.OLDEST))
        play(track("x1", session = "s9"), from = other)
        source.fetchGate!!.complete(Unit)

        assertEquals(listOf("srv/s9/file:x1", "srv/s9/file:x2"), inner.ids())
        assertEquals(true, source.pins["a2"], "the old cascade's next file is released")
        assertEquals(false, source.pins["x2"], "the queued one stays pinned")
    }

    @Test
    fun `pausing keeps the cascade where it is`() {
        source.answers += next(audio("a2"))
        source.answers += next(audio("a3"))
        play(track("a1"))

        cascade.pause()
        inner.advance()

        assertEquals(1, inner.pauses)
        assertEquals(listOf("srv/s1/file:a1", "srv/s1/file:a2", "srv/s1/file:a3"), inner.ids())
    }

    @Test
    fun `stopping ends the cascade`() {
        play(track("a1"))

        cascade.stop()
        arrives("s1")

        assertEquals(1, inner.stops)
        assertEquals(1, source.queries.size)
        assertTrue(inner.ids().isEmpty())
    }

    @Test
    fun `turning the switch off ends the cascade at the audio queued`() {
        source.answers += next(audio("a2"))
        play(track("a1"))

        enabled.value = false
        inner.advance()

        assertEquals(1, source.queries.size)
        assertEquals(listOf("srv/s1/file:a1", "srv/s1/file:a2"), inner.ids())
    }

    @Test
    fun `with the switch turned off the audio queued is unloaded when it ends`() {
        source.answers += next(audio("a2"))
        play(track("a1"))

        enabled.value = false
        inner.advance()
        inner.advance()

        assertEquals(1, inner.stops)
        assertTrue(inner.ids().isEmpty())
        assertEquals(true, source.pins["a2"], "its file is released")
    }

    @Test
    fun `an audio played without a list stops the cascade that was running`() {
        source.answers += next(audio("a2"))
        play(track("a1"))

        runBlocking { cascade.play(track("solo")) }
        arrives("s1")

        assertEquals(listOf("srv/s1/file:solo"), inner.ids())
        assertFalse(inner.played.last().cascade)
        assertEquals(1, source.queries.size)
    }

    /** A server without `after_file` answers from the top of the list: an audio already queued ends the cascade. */
    @Test
    fun `an answer with an audio already in the cascade ends it instead of looping`() {
        source.answers += next(audio("a2"))
        source.answers += next(audio("a1"))
        play(track("a1"))

        inner.advance()
        arrives("s1")

        assertEquals(listOf("srv/s1/file:a1", "srv/s1/file:a2"), inner.ids())
        assertEquals(2, source.queries.size)
        assertEquals(null, source.pins["a1"], "not downloaded")
    }

    /** Correction B1: a short audio or a slow link must not end the cascade while the next one downloads. */
    @Test
    fun `a next audio still downloading when the current one ends plays when it arrives`() {
        source.answers += next(audio("a2"))
        source.fetchGate = CompletableDeferred()
        play(track("a1"))

        inner.advance()
        assertEquals(listOf("srv/s1/file:a1"), inner.ids(), "the ended one stays loaded while the next downloads")
        assertEquals(0, inner.stops)
        source.fetchGate!!.complete(Unit)

        assertEquals(listOf("srv/s1/file:a1", "srv/s1/file:a2"), inner.ids())
        assertEquals(AudioPlayback("srv/s1/file:a2", playing = true), inner.current.value)
        assertEquals(false, source.pins["a2"], "held by the player, not leaked or released")
        assertEquals("a2", source.queries.last().second.afterFile, "and the one after it is looked for")
    }

    @Test
    fun `a next audio still being looked for when the current one ends plays when it arrives`() {
        source.answers += next(audio("a2"))
        val gate = CompletableDeferred<Unit>()
        source.filesGate = gate
        play(track("a1"))

        inner.advance()
        gate.complete(Unit)

        assertEquals(AudioPlayback("srv/s1/file:a2", playing = true), inner.current.value)
    }

    @Test
    fun `when the last one ends with nothing on its way the player is unloaded`() {
        play(track("a1"))

        inner.advance()

        assertEquals(1, inner.stops)
        assertTrue(inner.ids().isEmpty())
        assertEquals(1, pinsOfFirst, "the ended track's file is released")
    }

    @Test
    fun `when the one looked for after the end turns out not to exist the player is unloaded`() {
        val gate = CompletableDeferred<Unit>()
        source.filesGate = gate
        play(track("a1"))

        inner.advance()
        assertEquals(0, inner.stops)
        gate.complete(Unit)

        assertEquals(1, inner.stops)
        assertTrue(inner.ids().isEmpty())
    }

    @Test
    fun `when the next one fails to download after the end the player is unloaded`() {
        source.answers += next(audio("a2"))
        source.fetchGate = CompletableDeferred()
        source.fetchFails = true
        play(track("a1"))

        inner.advance()
        source.fetchGate!!.complete(Unit)

        assertEquals(1, inner.stops)
        assertTrue(inner.ids().isEmpty())
    }

    /** Correction N3: an audio that arrives while the list is being asked is not lost when the answer is empty. */
    @Test
    fun `an audio that arrives while the next one is being looked for is not lost`() {
        val gate = CompletableDeferred<Unit>()
        source.filesGate = gate
        play(track("a1"))

        arrives("s1")
        source.answers.addFirst(next())
        source.answers += next(audio("a2"))
        gate.complete(Unit)

        assertEquals(2, source.queries.size, "asked again after the empty answer")
        assertEquals(listOf("srv/s1/file:a1", "srv/s1/file:a2"), inner.ids())
    }

    @Test
    fun `the file id of a track is read back from its id`() {
        assertEquals("srv/s1/file:f9", audioTrackId("srv", "s1", "f9"))
        assertEquals("f9", fileIdOfTrack("srv/s1/file:f9"))
        assertEquals(null, fileIdOfTrack("srv/s1/m4"))
    }

    @Test
    fun `a chat's cascade follows the new audios of its session, other cascades do not`() {
        assertFalse(cascade.follows("srv", "s1"), "nothing plays")

        play(track("a1"))
        assertTrue(cascade.follows("srv", "s1"))
        assertFalse(cascade.follows("srv", "s2"))
        assertFalse(cascade.follows("other", "s1"))

        play(track("b1", session = "s2"), from = CascadeFrom("srv", FilesQuery(sessionId = "s2", order = FilesOrder.NEWEST)))
        assertFalse(cascade.follows("srv", "s2"), "newest first, a new audio is never after the one playing")

        play(track("a1"), from = null)
        assertFalse(cascade.follows("srv", "s1"), "a track played alone is no cascade")
    }
}
