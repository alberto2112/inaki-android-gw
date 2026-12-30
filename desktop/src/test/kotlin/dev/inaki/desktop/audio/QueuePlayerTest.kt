package dev.inaki.desktop.audio

import dev.inaki.app.data.media.MediaPin
import dev.inaki.app.playback.AudioPlayback
import dev.inaki.app.playback.AudioTrack
import dev.inaki.app.playback.ChatTarget
import dev.inaki.app.playback.TrackInfo
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class QueuePlayerTest {
    private val sounds = FakeSounds()
    private val released = mutableListOf<String>()

    private fun track(id: String, cascade: Boolean = false) =
        AudioTrack(id, File(id), "$id.mp3", "Atlas", CHAT, MediaPin { released += id }, cascade = cascade, messageId = 7)

    private fun test(body: suspend TestScope.(QueuePlayer) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        body(QueuePlayer(sounds, backgroundScope))
    }

    private val QueuePlayer.loaded get() = current.value?.trackId

    @Test
    fun `an audio plays, pauses, goes on and is gone at its end`() = test { player ->
        assertTrue(player.play(track("a")))
        assertEquals(AudioPlayback("a", playing = true, TrackInfo("a.mp3", "Atlas", CHAT, voice = false, messageId = 7)), player.current.value)
        player.pause()
        assertEquals(false, player.current.value?.playing)
        player.seekTo(4_000)
        assertEquals(4_000, player.progress()?.positionMs)
        player.resume()
        assertEquals(true, player.current.value?.playing)
        assertEquals(emptyList(), released)
        sounds.last.end()
        assertNull(player.current.value)
        assertNull(player.progress())
        assertEquals(listOf("a"), released)
    }

    @Test
    fun `another audio takes the place of the one playing`() = test { player ->
        player.play(track("a"))
        player.play(track("b"))
        assertEquals("b", player.loaded)
        assertTrue(sounds.opened.first().closed)
        assertEquals(listOf("a"), released)
    }

    @Test
    fun `a file that cannot be played leaves nothing loaded`() = test { player ->
        sounds.start = { SoundState.FAILED }
        assertFalse(player.play(track("a")))
        assertNull(player.current.value)
        assertEquals(listOf("a"), released)
    }

    @Test
    fun `one that never opens is given up`() = test { player ->
        sounds.start = { SoundState.OPENING }
        val playing = async { player.play(track("a")) }
        assertEquals("a", player.loaded)
        testScheduler.advanceTimeBy(11_000)
        assertFalse(playing.await())
        assertTrue(sounds.last.closed)
        assertNull(player.current.value)
    }

    @Test
    fun `one replaced or stopped while it opens did not fail`() = test { player ->
        sounds.start = { SoundState.OPENING }
        val first = async { player.play(track("a")) }
        val second = async { player.play(track("b")) }
        assertTrue(first.await())
        assertEquals("b", player.loaded)
        player.stop()
        assertTrue(second.await())
        assertNull(player.current.value)
    }

    @Test
    fun `cancelled while it opens it does not go on playing`() = test { player ->
        sounds.start = { SoundState.OPENING }
        val playing = launch(start = CoroutineStart.UNDISPATCHED) { player.play(track("a")) }
        playing.cancel()
        playing.join()
        assertTrue(sounds.last.closed)
        assertNull(player.current.value)
    }

    @Test
    fun `what is added plays after what was there`() = test { player ->
        assertFalse(player.append(track("z")), "there is nothing to follow")
        assertEquals(listOf("z"), released)
        player.play(track("a"))
        assertTrue(player.append(track("b")))
        assertTrue(player.append(track("c")))
        assertEquals("a", player.loaded)
        sounds.last.end()
        assertEquals("b", player.loaded)
        sounds.last.end()
        assertEquals("c", player.loaded)
        assertEquals(listOf("z", "a"), released, "the one before is kept to go back to it")
        sounds.last.end()
        assertNull(player.current.value)
        assertEquals(listOf("z", "a", "b", "c"), released)
    }

    @Test
    fun `the last of a cascade waits for the next one`() = test { player ->
        player.play(track("a", cascade = true))
        sounds.last.end()
        assertNull(player.current.value)
        assertEquals(emptyList(), released)
        assertTrue(player.append(track("b", cascade = true)))
        assertEquals("b", player.loaded)
        sounds.last.end()
        player.stop()
        assertEquals(listOf("a", "b"), released)
        assertFalse(player.append(track("c", cascade = true)))
    }

    @Test
    fun `a cascade goes back and forward`() = test { player ->
        player.play(track("alone"))
        assertEquals(Neighbours(), player.neighbours.value)
        player.play(track("a", cascade = true))
        assertEquals(Neighbours(previous = true, next = false), player.neighbours.value)
        player.append(track("b", cascade = true))
        assertEquals(Neighbours(previous = true, next = true), player.neighbours.value)
        player.next()
        assertEquals("b", player.loaded)
        assertEquals(Neighbours(previous = true, next = false), player.neighbours.value)
        player.next()
        assertEquals("b", player.loaded)
        sounds.last.position = 20_000
        player.previous()
        assertEquals("b" to 0L, player.loaded to player.progress()?.positionMs, "first to its start")
        player.previous()
        assertEquals("a", player.loaded)
        player.previous()
        assertEquals("a", player.loaded)
        sounds.last.end()
        assertEquals("b", player.loaded)
    }

    @Test
    fun `one that breaks, or does not open in its turn, is told`() = test { player ->
        sounds.start = { SoundState.FAILED }
        player.play(track("a"))
        assertFalse(player.broken.value, "whoever asked for it knows")

        sounds.start = { SoundState.PLAYING }
        player.play(track("b"))
        sounds.last.state.value = SoundState.FAILED
        assertTrue(player.broken.value)
        assertNull(player.current.value)

        player.play(track("c", cascade = true))
        assertFalse(player.broken.value)
        player.append(track("d", cascade = true))
        sounds.start = { SoundState.OPENING }
        sounds.last.end()
        assertEquals("d", player.loaded)
        testScheduler.advanceTimeBy(11_000)
        assertTrue(player.broken.value)
        assertTrue(sounds.last.closed)
        assertNull(player.current.value)
        player.brokenShown()
        assertFalse(player.broken.value)
    }

    private companion object {
        val CHAT = ChatTarget("server", "session", "Trip")
    }
}
