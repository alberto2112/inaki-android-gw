package dev.inaki.app.ui.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import dev.inaki.app.playback.AudioPlayback
import dev.inaki.app.playback.AudioPlayer
import dev.inaki.app.playback.AudioProgress
import dev.inaki.app.playback.AudioTrack
import dev.inaki.app.playback.ChatTarget
import dev.inaki.app.playback.TrackInfo
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MiniPlayerTest {
    @get:Rule
    val compose = createComposeRule()

    private val info = TrackInfo("walk.mp3", null, ChatTarget("srv", "s1", "Lisbon"), voice = false, messageId = 7)

    private class FakePlayer(info: TrackInfo?) : AudioPlayer {
        override val current = MutableStateFlow(info?.let { AudioPlayback("srv/s1/file:f", playing = true, info = it) })
        override suspend fun play(track: AudioTrack) = true
        override fun resume() { current.value = current.value?.copy(playing = true) }
        override fun pause() { current.value = current.value?.copy(playing = false) }
        override fun seekTo(positionMs: Long) = Unit
        override fun progress() = AudioProgress(12_000, 72_000)
        override fun stop() { current.value = null }
    }

    private val opened = mutableListOf<TrackInfo>()
    private var side by mutableStateOf<Boolean?>(false)

    private fun show(player: FakePlayer) = compose.setContent {
        MiniPlayerHost(player, sideTab = side, onOpen = { opened += it }) {
            Column(Modifier.fillMaxSize()) {
                Text("Top bar")
                MiniPlayerStrip()
                Text("Content")
            }
        }
    }

    /** Runs the animations and the timers of the next [ms]. */
    private fun pass(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun held(player: FakePlayer) {
        // The position is read in a loop while a track is loaded: the test drives the clock.
        compose.mainClock.autoAdvance = false
        show(player)
        pass(600)
    }

    @Test fun `the strip shows the track and its chat, pauses, resumes and stops`() {
        val player = FakePlayer(info)
        held(player)
        compose.onNodeWithText("walk.mp3", substring = true).assertExists()
        compose.onNodeWithText("Lisbon", substring = true).assertExists()
        compose.onNodeWithText("0:12").assertExists()

        compose.onNodeWithContentDescription("Pause").performClick()
        pass(100)
        assertEquals(false, player.current.value?.playing)
        compose.onNodeWithContentDescription("Play").performClick()
        pass(100)
        assertEquals(true, player.current.value?.playing)

        compose.onNodeWithContentDescription("Stop").performClick()
        pass(1000)
        assertEquals(null, player.current.value)
        compose.onNodeWithText("walk.mp3", substring = true).assertDoesNotExist()
    }

    @Test fun `tapping the track opens its message`() {
        held(FakePlayer(info))
        compose.onNodeWithText("walk.mp3", substring = true).performClick()
        pass(100)
        assertEquals(listOf(info), opened)
    }

    @Test fun `a voice note is called so instead of by its file name`() {
        held(FakePlayer(info.copy(title = "rec-1.m4a", voice = true)))
        compose.onNodeWithText("Voice note", substring = true).assertExists()
        compose.onNodeWithText("rec-1.m4a", substring = true).assertDoesNotExist()
    }

    @Test fun `nothing shows without a track or before the choice is read`() {
        held(FakePlayer(null))
        compose.onNodeWithContentDescription("Stop").assertDoesNotExist()
        assertEquals(
            compose.onNodeWithText("Top bar").getUnclippedBoundsInRoot().bottom,
            compose.onNodeWithText("Content").getUnclippedBoundsInRoot().top,
        )
    }

    @Test fun `before the choice is read neither player shows`() {
        side = null
        held(FakePlayer(info))
        compose.onNodeWithContentDescription("Pause").assertDoesNotExist()
    }

    @Test fun `the side tab pauses and unfolds with one tap, folds by itself and its button does not move`() {
        side = true
        val player = FakePlayer(info)
        held(player)
        // Folded: only the button, over the content and without moving it.
        compose.onNodeWithText("walk.mp3", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Stop").assertDoesNotExist()
        assertEquals(
            compose.onNodeWithText("Top bar").getUnclippedBoundsInRoot().bottom,
            compose.onNodeWithText("Content").getUnclippedBoundsInRoot().top,
        )
        val folded = compose.onNodeWithContentDescription("Pause").getUnclippedBoundsInRoot()

        compose.onNodeWithContentDescription("Pause").performClick()
        pass(600)
        assertEquals(false, player.current.value?.playing)
        compose.onNodeWithText("walk.mp3", substring = true).assertExists()
        assertEquals(folded, compose.onNodeWithContentDescription("Play").getUnclippedBoundsInRoot())

        pass(5000)
        compose.onNodeWithText("walk.mp3", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Play").assertExists()
    }

    @Test fun `the unfolded side tab stops the audio`() {
        side = true
        val player = FakePlayer(info)
        held(player)
        compose.onNodeWithContentDescription("Pause").performClick()
        pass(600)
        compose.onNodeWithContentDescription("Stop").performClick()
        pass(1000)
        assertEquals(null, player.current.value)
        compose.onNodeWithContentDescription("Play").assertDoesNotExist()
    }

    @Test fun `touching anywhere else folds the side tab`() {
        side = true
        held(FakePlayer(info))
        compose.onNodeWithContentDescription("Pause").performClick()
        pass(600)
        compose.onNodeWithText("Top bar").performTouchInput { click() }
        pass(600)
        compose.onNodeWithText("walk.mp3", substring = true).assertDoesNotExist()
    }

    @Test fun `changing the choice swaps one player for the other`() {
        held(FakePlayer(info))
        compose.onNodeWithText("walk.mp3", substring = true).assertExists()
        side = true
        pass(600)
        compose.onNodeWithText("walk.mp3", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Pause").assertExists()
    }
}
