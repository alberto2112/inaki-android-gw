package dev.inaki.app.ui.chat

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.R
import dev.inaki.app.playback.AudioProgress
import dev.inaki.core.api.Attachment
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceNoteTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val play = context.getString(R.string.chat_voice_play)
    private val pause = context.getString(R.string.chat_voice_pause)
    private val stop = context.getString(R.string.chat_voice_stop)
    private val seek = context.getString(R.string.chat_media_seek)
    private val audio = Attachment("f1", "voz.m4a", "audio/mp4", 2)

    @Test
    fun `the server's voice note can be played, and the playing one paused`() {
        val bubble = ChatBubble("k1", ChatRole.USER, "", listOf(audio), voice = true, transcription = "hola")
        val toggled = mutableListOf<String>()
        var playback by mutableStateOf<VoicePlayback?>(null)
        compose.setContent { UserMessage(bubble, "Inaki", voice = playback, onVoice = { toggled += it }) }

        compose.onNodeWithContentDescription(play).performClick()
        // The player marks a note by its file (audio-cascade S8), also when a cascade started it.
        playback = VoicePlayback("file:f1", loading = false)
        compose.onNodeWithContentDescription(pause).performClick()

        assertEquals(listOf("k1", "k1"), toggled)
    }

    @Test
    fun `a playing note shows its slider, with stop at its end`() {
        var stopped = 0
        val controls = AudioControls(progress = { AudioProgress(3_000, 9_000) }, onSeek = {}, onStop = { stopped++ })
        var playback by mutableStateOf<VoicePlayback?>(null)
        compose.setContent { VoiceNote("hola", playback, onToggle = {}, controls = controls, durationMs = 9_000) }
        compose.onNodeWithText("0:09").assertExists()
        compose.onNodeWithContentDescription(seek).assertDoesNotExist()

        playback = VoicePlayback("k1", loading = false)

        compose.onNodeWithText("0:03 / 0:09").assertExists()
        compose.onNodeWithContentDescription(seek).assertExists()
        compose.onNodeWithContentDescription(stop).performClick()
        assertEquals(1, stopped)
    }

    @Test
    fun `moving the slider seeks the note`() {
        val seeks = mutableListOf<Long>()
        val controls = AudioControls(progress = { AudioProgress(3_000, 9_000) }, onSeek = { seeks += it }, onStop = {})
        compose.setContent { VoiceNote("hola", VoicePlayback("k1", loading = false), onToggle = {}, controls = controls) }

        compose.onNodeWithContentDescription(seek).performSemanticsAction(SemanticsActions.SetProgress) { it(6_000f) }

        assertEquals(listOf(6_000L), seeks)
        compose.onNodeWithText("0:06 / 0:09").assertExists()
    }

    @Test
    fun `a touch on the slider maps to the track between the thumb's insets`() {
        assertEquals(0f, positionAt(x = 0f, width = 114, thumb = 14f, length = 9_000f))
        assertEquals(4_500f, positionAt(x = 57f, width = 114, thumb = 14f, length = 9_000f))
        assertEquals(9_000f, positionAt(x = 200f, width = 114, thumb = 14f, length = 9_000f))
    }

    @Test
    fun `a note still on its way has nothing to play`() {
        val bubble = ChatBubble("local-1", ChatRole.USER, "", pending = true, voice = true)
        compose.setContent { UserMessage(bubble, "Inaki", onVoice = {}) }

        compose.onNodeWithContentDescription(play).assertDoesNotExist()
    }

    @Test
    fun `a note paused from the notification offers to play again`() {
        val bubble = ChatBubble("k1", ChatRole.USER, "", listOf(audio), voice = true, transcription = "hola")
        compose.setContent { UserMessage(bubble, "Inaki", voice = VoicePlayback("file:f1", loading = false, paused = true), onVoice = {}) }

        compose.onNodeWithContentDescription(play).assertExists()
        compose.onNodeWithContentDescription(stop).assertDoesNotExist()
    }
}
