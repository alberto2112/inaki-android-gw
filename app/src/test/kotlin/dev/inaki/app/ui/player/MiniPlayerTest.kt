package dev.inaki.app.ui.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onRoot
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
import kotlin.test.assertTrue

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
        val seeks = mutableListOf<Long>()
        var position = 12_000L
        override fun seekTo(positionMs: Long) { seeks += positionMs }
        override fun progress() = AudioProgress(position, 72_000)
        override fun stop() { current.value = null }
    }

    private val opened = mutableListOf<TrackInfo>()
    private var side by mutableStateOf<Boolean?>(false)

    private var height by mutableStateOf<Float?>(0.5f)
    private val placed = mutableListOf<Float>()

    private fun show(player: FakePlayer) = compose.setContent {
        MiniPlayerHost(player, sideTab = side, sideHeight = height, onSideHeight = { placed += it; height = it }, onOpen = { opened += it }) {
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

    private fun skip(name: String) {
        compose.onNodeWithContentDescription(name).performClick()
        pass(100)
    }

    @Test fun `the strip goes back and forward 5 seconds`() {
        val player = FakePlayer(info)
        held(player)
        skip("Back 5 seconds")
        skip("Forward 5 seconds")
        assertEquals(listOf(7_000L, 17_000L), player.seeks)
    }

    @Test fun `skipping 5 seconds stays inside the track`() {
        val player = FakePlayer(info)
        held(player)
        player.position = 2_000
        skip("Back 5 seconds")
        player.position = 70_000
        skip("Forward 5 seconds")
        assertEquals(listOf(0L, 72_000L), player.seeks)
    }

    @Test fun `the unfolded side tab goes back and forward 5 seconds`() {
        side = true
        val player = FakePlayer(info)
        held(player)
        compose.onNodeWithContentDescription("Back 5 seconds").assertDoesNotExist()
        skip("Pause")
        pass(600)
        skip("Back 5 seconds")
        skip("Forward 5 seconds")
        assertEquals(listOf(7_000L, 17_000L), player.seeks)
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

    // --- moving the side tab ----------------------------------------------------------------

    private fun button(name: String = "Pause") = compose.onNodeWithContentDescription(name).getUnclippedBoundsInRoot()

    /** Holds the button until it lifts, drags it by [by] pixels in steps, and lets go. */
    private fun dragBy(vararg by: Float) {
        val node = compose.onNodeWithContentDescription("Pause")
        node.performTouchInput { down(center) }
        pass(700)
        for (step in by) {
            node.performTouchInput { moveBy(Offset(0f, step)) }
            pass(50)
        }
        node.performTouchInput { up() }
        pass(600)
    }

    @Test fun `held and dragged, the side tab stays where it is left, without pausing`() {
        side = true
        val player = FakePlayer(info)
        held(player)
        val before = button()
        dragBy(60f, 40f)
        val after = button()
        assertEquals(100f, (after.top - before.top).value, 1.5f)
        assertEquals(before.left, after.left)
        assertEquals(true, player.current.value?.playing)
        compose.onNodeWithText("walk.mp3", substring = true).assertDoesNotExist()
        assertEquals(1, placed.size)
        // A tap still pauses, there.
        compose.onNodeWithContentDescription("Pause").performClick()
        pass(600)
        assertEquals(false, player.current.value?.playing)
        assertEquals(after.top, button("Play").top)
    }

    @Test fun `no drag, however wild, takes the side tab off the screen`() {
        side = true
        held(FakePlayer(info))
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        for (jump in listOf(100_000f, -100_000f)) {
            dragBy(jump)
            val at = button()
            assertTrue(at.top >= screen.top && at.bottom <= screen.bottom, "$jump left it at $at of $screen")
            assertTrue(placed.last() in 0f..1f)
        }
    }

    @Test fun `a stored height out of range is still drawn on the screen`() {
        side = true
        for (wrong in listOf(-5f, 9f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val top = sideTabTop(wrong, min = 20f, max = 500f, keyboardMax = 900f)
            assertTrue(top in 20f..500f, "$wrong -> $top")
        }
    }

    @Test fun `the keyboard lifts the side tab only while it would cover it`() {
        assertEquals(260f, sideTabTop(0.5f, min = 20f, max = 500f, keyboardMax = 300f))
        assertEquals(300f, sideTabTop(0.9f, min = 20f, max = 500f, keyboardMax = 300f))
        // A window smaller than the tab still shows its top.
        assertEquals(20f, sideTabTop(0.9f, min = 20f, max = 5f, keyboardMax = -40f))
    }

    @Test fun `holding without dragging changes nothing`() {
        side = true
        val player = FakePlayer(info)
        held(player)
        val before = button()
        dragBy()
        assertEquals(before, button())
        assertEquals(emptyList(), placed)
        assertEquals(true, player.current.value?.playing)
    }

    @Test fun `a screen reader can move the side tab too`() {
        side = true
        held(FakePlayer(info))
        val before = button()
        val actions = compose.onNodeWithContentDescription("Pause").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnUiThread { actions.first { it.label == "Move down" }.action() }
        pass(100)
        assertTrue(button().top > before.top)
    }

    @Test fun `a drag starts from where the tab is now, also after it was moved another way`() {
        side = true
        held(FakePlayer(info))
        dragBy(40f)
        compose.runOnUiThread { height = 0.2f }
        // One frame to notice the change, the next to draw it.
        pass(16)
        pass(100)
        val before = button()
        dragBy(30f)
        assertEquals(30f, (button().top - before.top).value, 1.5f)
    }
}
