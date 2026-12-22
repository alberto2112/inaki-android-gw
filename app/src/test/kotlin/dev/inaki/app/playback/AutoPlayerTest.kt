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
        val throwing = mutableSetOf<String>()
        var released = 0

        override suspend fun opened(serverId: String, sessionId: String): Long? = opened["$serverId/$sessionId"]

        override suspend fun fetch(serverId: String, file: Attachment): PinnedFile? {
            fetched += file.fileId
            gates[file.fileId]?.await()
            if (file.fileId in throwing) throw java.io.IOException("cache broke")
            if (file.fileId in failing) return null
            return PinnedFile(folder.newFile(), MediaPin { released++ })
        }

        override suspend fun title(serverId: String, sessionId: String): String? = "Lisboa"
    }

    private val player = RecordingPlayer()
    private val source = FakeSource()

    private var allowed = true

    private fun autoPlayer() = AutoPlayer(source, player, clock = { NOW }, mayPlay = { allowed })

    private fun audio(id: String, origin: String? = "agente", mime: String = "audio/ogg") =
        Attachment(id, "$id.ogg", mime, 10, origin = origin)

    private suspend fun arrives(
        vararg files: Attachment,
        role: String = "assistant",
        session: String = "s1",
        serverId: String = "srv",
        id: Long = 50,
        at: Long? = null,
    ) = source.events.emit(
        LiveUpdate(serverId, StreamUpdate.Event(ServerEvent.MessageCreated(session, Message(id, role, "", at?.let(::stamp), files.toList()), 90))),
    )

    /** A server timestamp, with its offset. */
    private fun stamp(at: Long) = java.time.Instant.ofEpochMilli(at).atOffset(java.time.ZoneOffset.ofHours(1)).toString()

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
        assertEquals(50L, track.messageId)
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

    @Test
    fun `an audio the person starts while the reply downloads is not cut, the reply waits behind it`() = runTest(UnconfinedTestDispatcher()) {
        val gate = CompletableDeferred<Unit>()
        source.gates["a1"] = gate
        backgroundScope.launch { autoPlayer().run() }

        arrives(audio("a1"))
        player.state.value = AudioPlayback("srv/s9/file:other", playing = true)
        gate.complete(Unit)

        assertEquals(listOf("append ${id("a1")}"), player.calls)
    }

    @Test
    fun `an arrival that fails unexpectedly does not end auto-play, the next one still plays`() = runTest(UnconfinedTestDispatcher()) {
        source.throwing += "a1"
        backgroundScope.launch { autoPlayer().run() }

        arrives(audio("a1"), id = 50)
        arrives(audio("a2"), id = 51)

        assertEquals(listOf("play ${id("a2")}"), player.calls)
    }

    @Test
    fun `the same message arriving twice plays once`() = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.launch { autoPlayer().run() }

        arrives(audio("a1"), at = NOW - 60_000L)
        player.stop()
        arrives(audio("a1"), at = NOW - 60_000L)

        assertEquals(listOf("play ${id("a1")}"), player.calls)
        assertEquals(listOf("a1"), source.fetched)
    }

    @Test
    fun `an older reply replayed after a message was sent does not play, a fresh one does`() = runTest(UnconfinedTestDispatcher()) {
        backgroundScope.launch { autoPlayer().run() }

        // The window opened two minutes ago; this reply is from three hours back, replayed on reconnect.
        arrives(audio("old"), id = 10, at = NOW - 3 * 3_600_000L)
        // Stamped a few seconds before the window opened: the server's clock may lag the phone's.
        arrives(audio("skew"), id = 11, at = NOW - 2 * 60_000L - 20_000L)

        assertEquals(listOf("play ${id("skew")}"), player.calls)
        assertEquals(listOf("skew"), source.fetched)
    }

    @Test
    fun `turning auto-play off while a reply downloads stops it, and its file is let go`() = runTest(UnconfinedTestDispatcher()) {
        val gate = CompletableDeferred<Unit>()
        source.gates["a1"] = gate
        backgroundScope.launch { autoPlayer().run() }

        arrives(audio("a1"))
        source.opened.remove("srv/s1")
        gate.complete(Unit)

        assertEquals(emptyList(), player.calls)
        assertEquals(1, source.released)
    }

    private companion object {
        const val NOW = 10_000_000L
    }
}
