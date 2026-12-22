package dev.inaki.app.ui.chat

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.R
import dev.inaki.app.data.media.MediaPin
import dev.inaki.app.playback.AudioProgress
import dev.inaki.core.api.Attachment
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** message-menu S3: swiping a message left edits it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SwipeToEditTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val bubble = ChatBubble("k1", ChatRole.USER, "buy bread and some milk")
    private var edits = 0

    private fun TouchInjectionScope.drag(x: Dp, y: Dp = 0.dp, release: Boolean = true) {
        down(center)
        repeat(20) { moveBy(Offset(x.toPx() / 20, y.toPx() / 20)) }
        if (release) up()
    }

    private val message get() = compose.onNodeWithText("buy bread and some milk")

    @Test
    fun `a long enough swipe left edits and the message goes back to its place`() {
        compose.setContent { UserMessage(bubble, "Inaki", onRewind = { edits++ }) }
        val before = message.getUnclippedBoundsInRoot()

        message.performTouchInput { drag((-90).dp) }

        compose.runOnIdle { assertEquals(1, edits) }
        assertEquals(before, message.getUnclippedBoundsInRoot())
    }

    @Test
    fun `a short swipe, or one to the right, does nothing`() {
        compose.setContent { UserMessage(bubble, "Inaki", onRewind = { edits++ }) }
        val before = message.getUnclippedBoundsInRoot()

        message.performTouchInput { drag((-50).dp) }
        message.performTouchInput { drag(90.dp) }

        compose.runOnIdle { assertEquals(0, edits) }
        assertEquals(before, message.getUnclippedBoundsInRoot())
    }

    @Test
    fun `coming back before releasing does nothing`() {
        compose.setContent { UserMessage(bubble, "Inaki", onRewind = { edits++ }) }

        message.performTouchInput {
            drag((-90).dp, release = false)
            repeat(10) { moveBy(Offset(6.dp.toPx(), 0f)) }
            up()
        }

        compose.runOnIdle { assertEquals(0, edits) }
    }

    @Test
    fun `without a rewind on offer the message does not move`() {
        compose.setContent { UserMessage(bubble, "Inaki") }
        val before = message.getUnclippedBoundsInRoot()

        message.performTouchInput { drag((-90).dp, release = false) }

        assertEquals(before, message.getUnclippedBoundsInRoot())
        message.performTouchInput { up() }
    }

    @Test
    fun `a rewind withdrawn halfway puts the message back`() {
        var offered by mutableStateOf(true)
        compose.setContent { UserMessage(bubble, "Inaki", onRewind = if (offered) ({ edits++ }) else null) }
        val before = message.getUnclippedBoundsInRoot()

        message.performTouchInput { drag((-90).dp, release = false) }
        assertTrue(message.getUnclippedBoundsInRoot().left < before.left)
        offered = false
        compose.waitForIdle()

        assertEquals(before, message.getUnclippedBoundsInRoot())
        message.performTouchInput { up() }
        compose.runOnIdle { assertEquals(0, edits) }
    }

    @Test
    fun `scrolling the list over a message does not edit it`() {
        val list = LazyListState()
        compose.setContent {
            LazyColumn(Modifier.height(300.dp), state = list) {
                item { UserMessage(bubble, "Inaki", onRewind = { edits++ }) }
                item { Text("filler", Modifier.fillMaxWidth().height(2000.dp)) }
            }
        }

        message.performTouchInput { drag((-70).dp, (-200).dp) }

        compose.runOnIdle {
            assertEquals(0, edits)
            assertTrue(list.firstVisibleItemScrollOffset > 0 || list.firstVisibleItemIndex > 0)
        }
    }

    @Test
    fun `dragging the slider of a voice note seeks and does not edit`() {
        val seeks = mutableListOf<Long>()
        val actions = AttachmentActions(
            file = { null }, pin = { MediaPin {} }, playing = null, onAudio = {}, onSave = {},
            image = { MediaImage(it.fileId) { null } }, imageLoader = MediaImageLoader.create(context),
            onOpenImage = {}, onOpen = {}, opening = null,
            audio = AudioControls(progress = { AudioProgress(8_000, 9_000) }, onSeek = { seeks += it }, onStop = {}),
        )
        val note = ChatBubble("k1", ChatRole.USER, "", listOf(Attachment("f1", "voz.m4a", "audio/mp4", 2)), voice = true, transcription = "hola")
        compose.setContent {
            UserMessage(note, "Inaki", voice = VoicePlayback("file:f1", loading = false), onVoice = {}, actions = actions, onRewind = { edits++ })
        }

        compose.onNodeWithContentDescription(context.getString(R.string.chat_media_seek)).performTouchInput { drag((-90).dp) }

        compose.runOnIdle {
            assertEquals(1, seeks.size)
            assertEquals(0, edits)
        }
    }

    @Test
    fun `a screen reader can edit without the gesture`() {
        compose.setContent { UserMessage(bubble, "Inaki", onRewind = { edits++ }) }

        val edit = message.fetchSemanticsNode().config[SemanticsActions.CustomActions].single()
        assertEquals(context.getString(R.string.chat_edit_from_here), edit.label)
        compose.runOnIdle { edit.action() }

        assertEquals(1, edits)
    }
}
