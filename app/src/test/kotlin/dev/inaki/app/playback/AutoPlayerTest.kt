package dev.inaki.app.playback

import dev.inaki.app.data.media.MediaPin
import dev.inaki.app.data.media.PinnedFile
import dev.inaki.core.api.Attachment
import dev.inaki.core.api.Message
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.servers.LiveUpdate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** audio-autoplay S4: the agent's audio replies that play by themselves. */
@OptIn(ExperimentalCoroutinesApi::class)
class AutoPlayerTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** Records what is played and what is queued behind it. */
    private class RecordingPlayer : AudioPlayer {
        val calls = mutableListOf<String>()
        val tracks = mutableListOf<AudioTrack>()
        val state = MutableStateFlow<AudioPlayback?>(null)
        override val current: StateFlow<AudioPlayback?> = state
        var followed: Pair<String, String>? = null

        override suspend fun play(track: AudioTrack): Boolean {
            calls += "play ${track.id}"
            tracks += track
            state.value = AudioPlayback(track.id, playing = true)
            return true
        }

        override suspend fun append(track: AudioTrack): Boolean {
            if (state.value == null) {
                track.pin.close()
                return false
            }
            calls += "append ${track.id}"
            tracks += track
            return true
        }

        override fun follows(serverId: String, sessionId: String) = followed == serverId to sessionId

        override fun resume() = Unit
        override fun pause() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun progress(): AudioProgress? = null
        override fun stop() {
            state.value = null
        }
    }

    private inner class FakeSource : AutoPlaySource {
        override val events = MutableSharedFlow<LiveUpdate>()
        val opened = mutableMapOf("srv/s1" to NOW - 2 * 60_000L)
        val fetched = mutableListOf<String>()
        val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
        val failing = mutableSetOf<String>()

        override suspend fun opened(serverId: String, sessionId: String): Long? = opened["$serverId/$sessionId"]

        override suspend fun fetch(serverId: String, file: Attachment): PinnedFile? {
            fetched += file.fileId
            gates[file.fileId]?.await()
            if (file.fileId in failing) return null
            return PinnedFile(folder.newFile(), MediaPin {})
        }

        override suspend fun title(serverId: String, sessionId: String): String? = "Lisboa"
    }

    private val player = RecordingPlayer()
    private val source = FakeSource()

    private var allowed = true

    private fun autoPlayer() = AutoPlayer(source, player, clock = { NOW }, mayPlay = { allowed })

    private fun audio(id: String, origin: String? = "agente", mime: String = "audio/ogg") =
        Attachment(id, "$id.ogg", mime, 10, origin = origin)

    private suspend fun arrives(vararg files: Attachment, role: String = "assistant", session: String = "s1", serverId: String = "srv") =
        source.events.emit(LiveUpdate(serverId, StreamUpdate.Event(ServerEvent.MessageCreated(session, Message(50, role, "", null, files.toList()), 90))))

    private fun id(fileId: String, session: String = "s1") = audioTrackId("srv", session, fileId)

    @Test
    fun `an agent audio that arrives in a session with auto-play on, within the window, plays`() = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.launch { autoPlayer().run() }

        arrives(audio("a1"))

        assertEquals(listOf("play ${id("a1")}"), player.calls)
        val track = player.tracks.single()
        assertEquals("a1.ogg", track.title)
        assertEquals("Lisboa", track.subtitle)
        assertEquals(ChatTarget("srv", "s1", "Lisboa"), track.chat)
    }

    @Test
    fun `the person's audio and audio the agent passes on from the person do not play`() = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.launch { autoPlayer().run() }

        arrives(audio("u1", origin = "usuario"), role = "user")
        arrives(audio("u2", origin = "usuario"))

        assertEquals(emptyList(), player.calls)
        assertEquals(emptyList(), source.fetched)
    }

    @Test
    fun `nothing plays in another session, with the switch off, or once the window closed`() = runTest(UnconfinedTestDispatcher()) {
        source.opened["srv/s3"] = NOW - 7 * 60_000L
        backgroundScope.launch { autoPlayer().run() }

        arrives(audio("a1"), session = "s2")
        arrives(audio("a2"), serverId = "other")
        arrives(audio("a3"), session = "s3")

        assertEquals(emptyList(), player.calls)
        assertEquals(emptyList(), source.fetched)
    }

    @Test
    fun `several audios of a reply play in order, files that are not audio do not`() = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.launch { autoPlayer().run() }

        arrives(audio("a1"), audio("img", mime = "image/png"), audio("a2"))

        assertEquals(listOf("play ${id("a1")}", "append ${id("a2")}"), player.calls)
        assertEquals(listOf("a1", "a2"), source.fetched)
    }

    @Test
    fun `replies in a row keep their order while the first one still downloads, and the stream is not held up`() = runTest(UnconfinedTestDispatcher()) {
        val gate = CompletableDeferred<Unit>()
        source.gates["a1"] = gate
        backgroundScope.launch { autoPlayer().run() }

        arrives(audio("a1"))
        arrives(audio("a2"))
        assertEquals(emptyList(), player.calls)

        gate.complete(Unit)

        assertEquals(listOf("play ${id("a1")}", "append ${id("a2")}"), player.calls)
    }

    @Test
    fun `an audio already playing is not cut, the reply waits behind it`() = runTest(UnconfinedTestDispatcher()) {
        player.state.value = AudioPlayback("srv/s9/file:other", playing = true)
        backgroundScope.launch { autoPlayer().run() }

        arrives(audio("a1"))

        assertEquals(listOf("append ${id("a1")}"), player.calls)
    }

    @Test
    fun `a cascade of that chat already plays its new audios, so nothing more is queued`() = runTest(UnconfinedTestDispatcher()) {
        player.state.value = AudioPlayback(id("a0"), playing = true)
        player.followed = "srv" to "s1"
        backgroundScope.launch { autoPlayer().run() }

        arrives(audio("a1"))

        assertEquals(emptyList(), player.calls)
        assertEquals(emptyList(), source.fetched)
    }

    @Test
    fun `an audio that cannot be downloaded is skipped and the next one still plays`() = runTest(UnconfinedTestDispatcher()) {
        source.failing += "a1"
        backgroundScope.launch { autoPlayer().run() }

        arrives(audio("a1"), audio("a2"))

        assertEquals(listOf("play ${id("a2")}"), player.calls)
        assertTrue("a1" in source.fetched)
    }

    @Test
    fun `when discreet auto-play holds it back nothing is downloaded or played`() = runTest(UnconfinedTestDispatcher()) {
        allowed = false
        backgroundScope.launch { autoPlayer().run() }

        arrives(audio("a1"))

        assertEquals(emptyList(), player.calls)
        assertEquals(emptyList(), source.fetched)
    }

    private companion object {
        const val NOW = 10_000_000L
    }
}
