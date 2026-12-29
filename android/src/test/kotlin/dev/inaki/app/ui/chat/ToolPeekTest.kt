package dev.inaki.app.ui.chat

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import dev.inaki.app.data.media.MediaPin
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Looking at a tool call while the turn ends: nothing closes, folds or scrolls away. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ToolPeekTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private val actions = AttachmentActions(
        file = { null }, pin = { MediaPin {} }, playing = null, onAudio = {}, onSave = {},
        image = { MediaImage(it.fileId) { null } }, imageLoader = ImageLoader(context),
        onOpenImage = {}, onOpen = {}, opening = null,
    )

    private val asked = ChatBubble("m1", ChatRole.USER, "question")
    private val group = ChatBubble("live-0", ChatRole.TOOLS, "", tools = listOf(ToolRun("shell", false, listOf(ToolArg("command", "\"ls\"")), "no such file")))
    private val tall = (1..80).joinToString("\n") { "line $it" }

    private var state by mutableStateOf(
        ChatState("t", messages = listOf(asked), turn = TurnActivity(System.currentTimeMillis(), items = listOf(group))),
    )

    private fun show() {
        compose.setContent {
            Conversation(
                state = state, agentName = "Inaki", onOlder = {}, onNewer = {}, onNewest = {}, onFocusHandled = {},
                onUnreadHandled = {}, onCancelQueued = {}, onRetryQueued = {}, onVoice = {}, actions = actions, onRewind = {}, onEdit = {},
            )
        }
        compose.waitForIdle()
    }

    /** As the view model tells it: the turn ends, then the answer comes with the copy. */
    private fun endTurn() {
        state = state.copy(messages = listOf(asked, group), turn = null)
        compose.waitForIdle()
        state = state.copy(messages = listOf(asked, group, ChatBubble("m9", ChatRole.AGENT, tall)))
        compose.waitForIdle()
    }

    @Test
    fun `the detail stays open when the turn ends`() {
        show()
        compose.onNodeWithTag("tool-line").performTouchInput { longClick() }
        compose.onNodeWithTag("tool-sheet").assertIsDisplayed()

        endTurn()

        compose.onNodeWithTag("tool-sheet").assertIsDisplayed()
    }

    @Test
    fun `an expanded call stays expanded and in view when the turn ends with a long answer`() {
        show()
        compose.onNodeWithTag("tool-line").performClick()
        compose.onNodeWithTag("tool-call-line", useUnmergedTree = true).assertIsDisplayed()

        endTurn()

        compose.onNodeWithTag("tool-call-line", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `an expanded call stays in view when the answer comes together with the end`() {
        show()
        compose.onNodeWithTag("tool-line").performClick()
        compose.waitForIdle()

        state = state.copy(messages = listOf(asked, group, ChatBubble("m9", ChatRole.AGENT, tall)), turn = null)
        compose.waitForIdle()

        compose.onNodeWithTag("tool-call-line", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `a group nobody looked at folds when the turn ends`() {
        show()
        endTurn()

        compose.onNodeWithTag("tool-line").assertDoesNotExist()
    }

    @Test
    fun `the detail follows its call, and keeps what was seen when the call is gone`() {
        val running = ToolRun("shell", null)
        val detail = ToolPeek.Detail("live-0", 0, running)

        assertEquals(group.tools[0], detail.among(listOf(group)))
        assertEquals(running, detail.among(emptyList()))
        assertEquals(running, detail.among(listOf(group.copy(tools = listOf(ToolRun("web", true))))))
    }
}
