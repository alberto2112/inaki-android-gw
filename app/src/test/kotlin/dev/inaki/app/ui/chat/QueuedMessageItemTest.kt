package dev.inaki.app.ui.chat

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.R
import dev.inaki.core.outbox.QueuedFile
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QueuedMessageItemTest {
    @get:Rule
    val compose = createComposeRule()

    private val retry = ApplicationProvider.getApplicationContext<Context>().getString(R.string.chat_retry)

    @Test
    fun `a refused message offers to try again`() {
        var retried = 0
        compose.setContent { QueuedMessageItem("hola", failure = "no_autenticado", onCancel = {}, onRetry = { retried++ }) }

        compose.onNodeWithText(retry).performClick()

        assertEquals(1, retried)
    }

    @Test
    fun `a message still waiting for the network has nothing to try again`() {
        compose.setContent { QueuedMessageItem("hola", failure = null, onCancel = {}, onRetry = {}) }

        compose.onNodeWithText(retry).assertDoesNotExist()
    }

    @Test
    fun `a message on its way cannot be cancelled`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.setContent { QueuedMessageItem("hola", failure = null, onCancel = {}, sending = true) }

        compose.onNodeWithText(context.getString(R.string.chat_sending)).assertExists()
        compose.onNodeWithText(context.getString(R.string.cancel)).assertDoesNotExist()
    }

    private fun string(id: Int) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    @Test
    fun `a message behind the one being edited says it is on pause`() {
        compose.setContent { QueuedMessageItem("dos", failure = null, onCancel = {}, paused = true) }

        compose.onNodeWithText(string(R.string.chat_paused)).assertExists()
        compose.onNodeWithText(string(R.string.chat_queued)).assertDoesNotExist()
    }

    @Test
    fun `the message being edited is marked, without buttons of its own`() {
        compose.setContent { QueuedMessageItem("uno", failure = null, onCancel = {}, edited = true) }

        compose.onNodeWithContentDescription(string(R.string.chat_editing_queued)).assertExists()
        compose.onNodeWithText(string(R.string.cancel)).assertDoesNotExist()
    }

    @Test
    fun `holding a waiting message offers to edit it`() {
        var edits = 0
        compose.setContent { QueuedMessageItem("uno", failure = null, onCancel = {}, onEdit = { edits++ }) }

        compose.onNodeWithText("uno").performTouchInput { longClick() }
        compose.onNodeWithText(string(R.string.chat_edit)).performClick()

        compose.runOnIdle { assertEquals(1, edits) }
    }

    private val voiceNote = ApplicationProvider.getApplicationContext<Context>().getString(R.string.chat_voice_note)

    /** S16: a queued share shows the files that will go with it. */
    @Test
    fun `a queued share shows its files and text`() {
        val files = listOf(QueuedFile("IMG_2041.jpg", "image/jpeg"), QueuedFile("receta.pdf", "application/pdf"))
        compose.setContent { QueuedMessageItem("mirá esto", failure = null, onCancel = {}, files = files) }

        compose.onNodeWithText("IMG_2041.jpg").assertExists()
        compose.onNodeWithText("receta.pdf").assertExists()
        compose.onNodeWithText("mirá esto").assertExists()
    }

    /** S16: a queued voice note shows as a voice note, not as an empty bubble. */
    @Test
    fun `a queued voice note shows as one`() {
        compose.setContent {
            QueuedMessageItem("", failure = null, onCancel = {}, files = listOf(QueuedFile("voice.m4a", "audio/mp4", voice = true)))
        }

        compose.onNodeWithText(voiceNote).assertExists()
        compose.onNodeWithText("voice.m4a").assertDoesNotExist()
    }
}
