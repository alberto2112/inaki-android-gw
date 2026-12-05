package dev.inaki.app.ui.chat

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.R
import dev.inaki.app.data.voice.NoteRecorder
import dev.inaki.core.api.Upload
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceButtonTest {
    @get:Rule
    val compose = createComposeRule()

    private class FakeRecorder : NoteRecorder {
        var started = 0
        var cancelled = 0
        val note = Upload("voice.m4a", "audio/mp4", byteArrayOf(1).toRequestBody())
        override fun start(): Boolean {
            started++
            return true
        }
        override fun stop() = note
        override fun cancel() {
            cancelled++
        }
    }

    private val recorder = FakeRecorder()
    private val sent = mutableListOf<Upload>()
    private var recording = false
    private val hold = ApplicationProvider.getApplicationContext<Context>().getString(R.string.chat_record)

    @Before
    fun grantMic() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        compose.setContent { VoiceButton(onVoice = { sent += it }, onRecording = { recording = it }, recorder = recorder) }
    }

    @Test
    fun `holding and releasing sends the note`() {
        compose.onNodeWithContentDescription(hold).performTouchInput {
            down(center)
            up()
        }

        assertEquals(listOf(recorder.note), sent)
        assertEquals(0, recorder.cancelled)
    }

    @Test
    fun `sliding left discards the note at once, before letting go`() {
        compose.onNodeWithContentDescription(hold).performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(-SLIDE.toPx(), 0f))
        }
        compose.waitForIdle()

        assertEquals(1, recorder.cancelled, "discarded while the finger is still down")
        assertFalse(recording)

        compose.onNodeWithContentDescription(hold).performTouchInput { up() }
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `a slide short of the mark still sends, even off the button`() {
        compose.onNodeWithContentDescription(hold).performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(-60.dp.toPx(), 0f))
            up()
        }

        assertEquals(listOf(recorder.note), sent)
        assertEquals(0, recorder.cancelled)
    }

    @Test
    fun `the finger drifting up or right while holding does not lose the note`() {
        compose.onNodeWithContentDescription(hold).performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(40.dp.toPx(), -150.dp.toPx()))
            up()
        }

        assertEquals(listOf(recorder.note), sent)
        assertEquals(0, recorder.cancelled)
    }

    private companion object {
        val SLIDE = 120.dp
    }
}
