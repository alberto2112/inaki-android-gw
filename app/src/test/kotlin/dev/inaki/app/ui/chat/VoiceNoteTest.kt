package dev.inaki.app.ui.chat

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.R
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
    private val stop = context.getString(R.string.chat_voice_stop)
    private val audio = Attachment("f1", "voz.m4a", "audio/mp4", 2)

    @Test
    fun `the server's voice note can be played, and the playing one stopped`() {
        val bubble = ChatBubble("k1", ChatRole.USER, "", listOf(audio), voice = true, transcription = "hola")
        val toggled = mutableListOf<String>()
        var playback by mutableStateOf<VoicePlayback?>(null)
        compose.setContent { UserMessage(bubble, "Inaki", voice = playback, onVoice = { toggled += it }) }

        compose.onNodeWithContentDescription(play).performClick()
        playback = VoicePlayback("k1", loading = false)
        compose.onNodeWithContentDescription(stop).performClick()

        assertEquals(listOf("k1", "k1"), toggled)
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
        compose.setContent { UserMessage(bubble, "Inaki", voice = VoicePlayback("k1", loading = false, paused = true), onVoice = {}) }

        compose.onNodeWithContentDescription(play).assertExists()
        compose.onNodeWithContentDescription(stop).assertDoesNotExist()
    }
}
