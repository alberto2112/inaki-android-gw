package dev.inaki.app.ui.chat

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import kotlin.test.assertFalse
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import dev.inaki.app.R
import dev.inaki.app.data.media.MediaPin
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How the conversation list moves while the agent answers (one rule: nothing new rises past the top unseen). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConversationScrollTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private val actions = AttachmentActions(
        file = { null }, pin = { MediaPin {} }, playing = null, onAudio = {}, onSave = {},
        image = { MediaImage(it.fileId) { null } }, imageLoader = ImageLoader(context),
        onOpenImage = {}, onOpen = {}, opening = null,
    )

    private var state by mutableStateOf(ChatState("t"))

    private fun show() = compose.setContent {
        Conversation(
            state = state, agentName = "Inaki", onOlder = {}, onNewer = {}, onNewest = {}, onFocusHandled = {},
            onUnreadHandled = {}, onCancelQueued = {}, onRetryQueued = {}, onVoice = {}, actions = actions, onRewind = {}, onEdit = {},
        )
    }

    private fun bubble(key: String, role: ChatRole, text: String = key) = ChatBubble(key, role, text, id = null)

    private val tall = (1..80).joinToString("\n") { "line $it" }

    @Test
    fun `back at the end by the way down, what comes next keeps showing instead of jumping back to the sent message`() {
        state = ChatState("t", messages = listOf(bubble("a0", ChatRole.AGENT, "earlier")))
        show()
        compose.waitForIdle()

        // A message taller than the screen goes out and the agent starts working.
        state = state.copy(messages = state.messages + bubble("local-0", ChatRole.USER, tall))
        compose.waitForIdle()
        state = state.copy(turn = TurnActivity(System.currentTimeMillis()))
        compose.waitForIdle()

        // Down to the end by the button: everything on screen is read.
        compose.onNodeWithContentDescription(context.getString(R.string.chat_go_newest)).performClick()
        compose.waitForIdle()

        // The agent says something short: it must show, the list stays at the end.
        state = state.copy(turn = state.turn!!.copy(items = listOf(bubble("t-1", ChatRole.AGENT, "fin del turno"))))
        compose.waitForIdle()

        compose.onNodeWithText("fin del turno").assertIsDisplayed()
    }

    @Test
    fun `a reply taller than the screen stops the list with the sent message still in view`() {
        state = ChatState("t", messages = listOf(bubble("a0", ChatRole.AGENT, "earlier")))
        show()
        compose.waitForIdle()

        state = state.copy(messages = state.messages + bubble("local-0", ChatRole.USER, "my question"))
        compose.waitForIdle()
        state = state.copy(turn = TurnActivity(System.currentTimeMillis(), items = listOf(bubble("t-1", ChatRole.AGENT, tall))))
        compose.waitForIdle()

        compose.onNodeWithText("my question").assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_go_newest)).assertIsDisplayed()
    }

    @Test
    fun `at the end, what the agent says shows as it comes`() {
        state = ChatState("t", messages = (1..12).map { bubble("a$it", ChatRole.AGENT, "said $it") })
        show()
        compose.waitForIdle()

        state = state.copy(messages = state.messages + bubble("a13", ChatRole.AGENT, "fresh news"))
        compose.waitForIdle()

        compose.onNodeWithText("fresh news").assertIsDisplayed()
    }

    @Test
    fun `scrolled up by hand, what comes waits below and the list stays put`() {
        state = ChatState("t", messages = (1..30).map { bubble("a$it", ChatRole.AGENT, "said $it") })
        show()
        compose.waitForIdle()
        compose.onNode(hasScrollAction()).performTouchInput { swipeDown() }
        compose.waitForIdle()

        state = state.copy(messages = state.messages + bubble("a31", ChatRole.AGENT, "fresh news"))
        compose.waitForIdle()

        assertFalse(shown("fresh news"))
        compose.onNodeWithContentDescription(context.getString(R.string.chat_go_newest)).assertIsDisplayed()
    }

    private fun shown(text: String): Boolean {
        val nodes = compose.onAllNodesWithText(text)
        return (0 until nodes.fetchSemanticsNodes().size).any { nodes[it].isDisplayed() }
    }
}
