package dev.inaki.app.ui.chat

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsActions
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

/** The voice note recorded from the mic inside the composer's field: hold, lock, pause, cancel. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceButtonTest {
    @get:Rule
    val compose = createComposeRule()

    private class FakeRecorder : NoteRecorder {
        var started = 0
        var cancelled = 0
        var paused = 0
        var resumed = 0
        val note = Upload("voice.m4a", "audio/mp4", byteArrayOf(1).toRequestBody())
        override fun start(): Boolean {
            started++
            return true
        }
        override fun stop() = note
        override fun cancel() {
            cancelled++
        }
        override fun pause() {
            paused++
        }
        override fun resume() {
            resumed++
        }
    }

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val recorder = FakeRecorder()
    private val sent = mutableListOf<Upload>()
    private var stopped = 0
    private val hold = context.getString(R.string.chat_record)
    private val pause = context.getString(R.string.chat_record_pause)
    private val resume = context.getString(R.string.chat_record_resume)
    private val discard = context.getString(R.string.chat_record_discard)
    private val sendVoice = context.getString(R.string.chat_send_voice)
    private val stop = context.getString(R.string.chat_stop)

    @Before
    fun grantMic() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.RECORD_AUDIO)
    }

    private fun show(working: Boolean = false, stopping: Boolean = false) = compose.setContent {
        Composer(
            draft = "",
            working = working,
            onDraft = {},
            onSend = {},
            onStop = { stopped++ },
            onVoice = { sent += it },
            recorder = recorder,
            stopping = stopping,
        )
    }

    private fun lock() {
        compose.onNodeWithContentDescription(hold).performTouchInput {
            down(center)
            moveBy(Offset(0f, -LOCK.toPx()))
            up()
        }
        compose.waitForIdle()
    }

    @Test
    fun `holding and releasing sends the note`() {
        show()
        compose.onNodeWithContentDescription(hold).performTouchInput {
            down(center)
            up()
        }

        assertEquals(listOf(recorder.note), sent)
        assertEquals(0, recorder.cancelled)
    }

    @Test
    fun `sliding left discards the note at once, before letting go`() {
        show()
        compose.onNodeWithContentDescription(hold).performTouchInput {
            down(center)
            moveBy(Offset(-SLIDE.toPx(), 0f))
        }
        compose.waitForIdle()

        assertEquals(1, recorder.cancelled, "discarded while the finger is still down")

        compose.onNodeWithContentDescription(hold).performTouchInput { up() }
        assertEquals(emptyList(), sent)
    }

    /** The system taking the press away (a popup closing, a call) is not letting go: nothing is sent. */
    @Test
    fun `a press the system cancels throws the note away`() {
        show()
        compose.onNodeWithContentDescription(hold).performTouchInput {
            down(center)
            cancel()
        }
        compose.waitForIdle()

        assertEquals(emptyList(), sent)
        assertEquals(1, recorder.cancelled)
    }

    @Test
    fun `a slide short of the mark still sends, even off the button`() {
        show()
        compose.onNodeWithContentDescription(hold).performTouchInput {
            down(center)
            moveBy(Offset(-60.dp.toPx(), 0f))
            up()
        }

        assertEquals(listOf(recorder.note), sent)
        assertEquals(0, recorder.cancelled)
    }

    @Test
    fun `the finger drifting right or a little up while holding does not lose the note`() {
        show()
        compose.onNodeWithContentDescription(hold).performTouchInput {
            down(center)
            moveBy(Offset(40.dp.toPx(), -30.dp.toPx()))
            up()
        }

        assertEquals(listOf(recorder.note), sent)
        assertEquals(0, recorder.cancelled)
    }

    @Test
    fun `sliding up locks the recording, letting go keeps it and Send sends it`() {
        show()
        lock()

        assertEquals(emptyList(), sent, "still recording after the finger left")
        assertEquals(0, recorder.cancelled)

        compose.onNodeWithContentDescription(sendVoice).assertIsEnabled().performClick()
        assertEquals(listOf(recorder.note), sent)
    }

    @Test
    fun `a locked recording pauses and resumes from the mic's place`() {
        show()
        lock()

        compose.onNodeWithContentDescription(pause).performClick()
        assertEquals(1, recorder.paused)
        compose.onNodeWithContentDescription(resume).performClick()
        assertEquals(1, recorder.resumed)

        compose.onNodeWithContentDescription(sendVoice).performClick()
        assertEquals(listOf(recorder.note), sent)
    }

    @Test
    fun `the bin throws a locked recording away`() {
        show()
        lock()

        compose.onNodeWithContentDescription(discard).performClick()

        assertEquals(1, recorder.cancelled)
        assertEquals(emptyList(), sent)
        compose.onNodeWithContentDescription(hold).assertExists()
    }

    @Test
    fun `while a turn runs the mic and Stop are both there`() {
        show(working = true)

        compose.onNodeWithContentDescription(stop).performClick()
        assertEquals(1, stopped)

        compose.onNodeWithContentDescription(hold).performTouchInput {
            down(center)
            up()
        }
        assertEquals(listOf(recorder.note), sent)
    }

    @Test
    fun `Stop cannot be pressed again while the turn is stopping`() {
        show(working = true, stopping = true)

        compose.onNodeWithContentDescription(stop).assertIsNotEnabled()
    }

    @Test
    fun `a locked recording during a turn shows Send instead of Stop`() {
        show(working = true)
        lock()

        compose.onNodeWithContentDescription(stop).assertDoesNotExist()
        compose.onNodeWithContentDescription(sendVoice).performClick()
        assertEquals(listOf(recorder.note), sent)
    }

    @Test
    fun `without a gesture, activating the mic starts a locked recording`() {
        show()

        compose.onNodeWithContentDescription(hold).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        assertEquals(1, recorder.started)
        compose.onNode(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription, listOf(pause)))
            .assertExists()
        compose.onNodeWithContentDescription(sendVoice).performClick()
        assertEquals(listOf(recorder.note), sent)
    }

    private companion object {
        val SLIDE = 120.dp
        val LOCK = 100.dp
    }
}
