package dev.inaki.desktop.audio

import dev.inaki.app.data.media.MediaPin
import dev.inaki.app.playback.AudioTrack
import dev.inaki.app.playback.ChatTarget
import dev.nucleusframework.media.control.MediaControlEvent
import dev.nucleusframework.media.control.MediaMetadata
import dev.nucleusframework.media.control.MediaPlaybackState
import dev.nucleusframework.media.control.MediaPlaybackStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class MediaKeysTest {
    private val sounds = FakeSounds()
    private val center = object : MediaCenter {
        var on: ((MediaControlEvent) -> Unit)? = null
        var took = 0
        val what = mutableListOf<MediaMetadata>()
        val states = mutableListOf<MediaPlaybackState>()

        override fun take(on: (MediaControlEvent) -> Unit) {
            this.on = on
            took++
        }

        override fun show(what: MediaMetadata) {
            this.what += what
        }

        override fun show(state: MediaPlaybackState) {
            states += state
        }

        override fun leave() {
            on = null
        }
    }

    private fun track(id: String, voice: Boolean = false, title: String? = "Trip") =
        AudioTrack(id, File(id), "$id.mp3", "Atlas", ChatTarget("srv", "s1", title), MediaPin { }, voice = voice, cascade = true)

    private fun test(body: suspend TestScope.(QueuePlayer) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val player = QueuePlayer(sounds, backgroundScope)
        backgroundScope.launch { MediaKeys(player, center, testTimeSource).run("Voice note") }
        body(player)
    }

    private fun TestScope.pass(ms: Long) {
        testScheduler.advanceTimeBy(ms)
        testScheduler.runCurrent()
    }

    private fun playing(at: Long) = MediaPlaybackState(MediaPlaybackStatus.PLAYING, at)

    private fun paused(at: Long) = MediaPlaybackState(MediaPlaybackStatus.PAUSED, at)

    @Test
    fun `the keys are taken only while something is loaded`() = test { player ->
        assertNull(center.on)
        player.play(track("a"))
        assertEquals(listOf(MediaMetadata("a.mp3", "Trip", duration = FakeSound.LENGTH)), center.what)
        assertEquals(listOf(playing(0)), center.states)

        // Paused it goes on being the one.
        player.pause()
        pass(60_000)
        assertEquals(1, center.took)

        player.stop()
        pass(3_000)
        assertNull(center.on)
        assertEquals(MediaPlaybackStatus.STOPPED, center.states.last().status)
        player.play(track("a"))
        assertEquals(2, center.took)
    }

    @Test
    fun `a voice note goes by what it is, and one without a session title by who said it`() = test { player ->
        player.play(track("a", voice = true, title = null))
        assertEquals(MediaMetadata("Voice note", "Atlas", duration = FakeSound.LENGTH), center.what.single())
    }

    @Test
    fun `waiting for the next of a cascade does not let the keys go`() = test { player ->
        player.play(track("a"))
        sounds.last.end()
        pass(1_000)
        player.append(track("b"))
        pass(5_000)
        assertEquals(1, center.took)
        assertEquals("b.mp3", center.what.last().title)
    }

    @Test
    fun `the time is told again only when it is not the one the system counts`() = test { player ->
        player.play(track("a"))
        repeat(5) {
            sounds.last.position += 1_000
            pass(1_000)
        }
        assertEquals(listOf(playing(0)), center.states)

        player.seekTo(40_000)
        pass(1_000)
        assertEquals(playing(40_000), center.states.last())
        player.pause()
        assertEquals(paused(40_000), center.states.last())
        player.seekTo(10_000)
        pass(1_000)
        assertEquals(paused(10_000), center.states.last())
        assertEquals(4, center.states.size)
    }

    @Test
    fun `each key does its part`() = test { player ->
        player.play(track("a"))
        player.append(track("b"))
        val press = checkNotNull(center.on)
        press(MediaControlEvent.Toggle)
        assertEquals(false, player.current.value?.playing)
        press(MediaControlEvent.Toggle)
        assertEquals(true, player.current.value?.playing)
        press(MediaControlEvent.Pause)
        assertEquals(false, player.current.value?.playing)
        press(MediaControlEvent.Play)
        assertEquals(true, player.current.value?.playing)
        press(MediaControlEvent.SetPosition(9_000))
        press(MediaControlEvent.SeekBy(-2_000))
        assertEquals(7_000, sounds.last.position)
        press(MediaControlEvent.Next)
        assertEquals("b", player.current.value?.trackId)
        press(MediaControlEvent.Previous)
        assertEquals("a", player.current.value?.trackId)
        press(MediaControlEvent.Stop)
        assertNull(player.current.value)
    }
}
