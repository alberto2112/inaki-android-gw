package dev.inaki.app.ui.chat

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.R
import dev.inaki.app.data.media.MediaPin
import dev.inaki.core.api.Attachment
import kotlinx.coroutines.awaitCancellation
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** message-menu S2: the menu a long press opens on a message. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MessageMenuTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val edit = context.getString(R.string.chat_edit_from_here)
    private val copy = context.getString(R.string.chat_copy)
    private val select = context.getString(R.string.chat_select_text)
    private val clipboard get() = context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    private val bubble = ChatBubble("k1", ChatRole.USER, "buy bread")
    private var edits = 0

    private fun hold(text: String) = compose.onNodeWithText(text).performTouchInput { longClick() }

    @Test
    fun `holding a message offers to edit, copy and select it`() {
        compose.setContent { UserMessage(bubble, "Inaki", onRewind = { edits++ }) }

        hold("buy bread")
        compose.onNodeWithText(copy).assertExists()
        compose.onNodeWithText(select).assertExists()
        compose.onNodeWithText(edit).performClick()

        compose.runOnIdle { assertEquals(1, edits) }
        compose.onNodeWithText(copy).assertDoesNotExist()
    }

    @Test
    fun `without a rewind on offer the message can still be copied`() {
        compose.setContent { UserMessage(bubble, "Inaki") }

        hold("buy bread")
        compose.onNodeWithText(edit).assertDoesNotExist()
        compose.onNodeWithText(copy).performClick()

        compose.runOnIdle { assertEquals("buy bread", clipboard) }
    }

    @Test
    fun `a voice note copies its transcription`() {
        val note = ChatBubble("k1", ChatRole.USER, "", voice = true, transcription = "call mum")
        compose.setContent { UserMessage(note, "Inaki") }

        compose.onNodeWithText("call mum", substring = true).performTouchInput { longClick() }
        compose.onNodeWithText(copy).performClick()

        compose.runOnIdle { assertEquals("call mum", clipboard) }
    }

    @Test
    fun `selecting opens the text apart`() {
        compose.setContent { UserMessage(bubble, "Inaki") }

        hold("buy bread")
        compose.onNodeWithText(select).performClick()

        compose.onNodeWithTag("select-text").assertExists()
    }

    @Test
    fun `neither a tap nor the menu moves the messages above`() {
        compose.setContent {
            Column {
                UserMessage(bubble, "Inaki", onRewind = {})
                Text("next")
            }
        }
        val before = compose.onNodeWithText("next").getUnclippedBoundsInRoot()

        compose.onNodeWithText("buy bread").performTouchInput { down(center); up() }
        assertEquals(before, compose.onNodeWithText("next").getUnclippedBoundsInRoot())
        hold("buy bread")
        assertEquals(before, compose.onNodeWithText("next").getUnclippedBoundsInRoot())
    }

    @Test
    fun `a screen reader can open the menu`() {
        compose.setContent { UserMessage(bubble, "Inaki", onRewind = {}) }

        compose.onNodeWithText("buy bread").performSemanticsAction(SemanticsActions.OnLongClick)

        compose.onNodeWithText(edit).assertExists()
    }

    @Test
    fun `a photo still opens with a tap, and holding it opens the menu`() {
        val photo = Attachment("p1", "cat.jpg", "image/jpeg", 10)
        val opened = mutableListOf<String>()
        val actions = AttachmentActions(
            file = { null },
            pin = { MediaPin {} },
            playing = null,
            onAudio = {},
            onSave = {},
            image = { MediaImage(it.fileId) { awaitCancellation() } },
            imageLoader = MediaImageLoader.create(context),
            onOpenImage = { opened += it.fileId },
            onOpen = {},
            opening = null,
        )
        compose.setContent { UserMessage(ChatBubble("k1", ChatRole.USER, "", listOf(photo)), "Inaki", actions = actions, onRewind = { edits++ }) }
        val image = compose.onNode(hasTestTag("image:p1"), useUnmergedTree = true)

        image.performTouchInput { down(center); up() }
        compose.runOnIdle { assertEquals(listOf("p1"), opened) }
        image.performTouchInput { longClick() }
        compose.onNodeWithText(copy).assertDoesNotExist()
        compose.onNodeWithText(edit).assertExists()
        assertEquals(listOf("p1"), opened)
    }
}
