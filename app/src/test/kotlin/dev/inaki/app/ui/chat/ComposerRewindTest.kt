package dev.inaki.app.ui.chat

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** message-menu S1: editing a sent message in the composer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ComposerRewindTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var draft by mutableStateOf("half typed")
    private var rewindCount by mutableStateOf<Int?>(null)

    @androidx.compose.runtime.Composable
    private fun Content() = Composer(
        draft = draft,
        working = false,
        onDraft = { draft = it },
        onSend = {},
        onStop = {},
        onVoice = {},
        rewindCount = rewindCount,
        onCancelRewind = {
            rewindCount = null
            draft = "half typed"
        },
    )

    private fun startEditing() = compose.runOnIdle {
        draft = "buy bread"
        rewindCount = 2
    }

    private val field get() = compose.onNode(hasSetTextAction())
    private fun selection() = field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]

    @Test
    fun `cancel is at the left, away from send`() {
        compose.setContent { Content() }
        startEditing()

        val cancel = compose.onNodeWithText(context.getString(R.string.cancel)).getUnclippedBoundsInRoot()
        val send = compose.onNodeWithContentDescription(context.getString(R.string.chat_send)).getUnclippedBoundsInRoot()
        val count = compose.onNodeWithText(context.resources.getQuantityString(R.plurals.chat_rewind_erases, 2, 2)).getUnclippedBoundsInRoot()

        assertTrue(cancel.right < send.left)
        assertTrue(cancel.right <= count.left)
    }

    @Test
    fun `editing starts focused with all the text selected, so typing replaces it`() {
        compose.setContent { Content() }
        startEditing()

        field.assertIsFocused()
        assertEquals(TextRange(0, 9), selection())
        field.performTextInput("milk")
        compose.runOnIdle { assertEquals("milk", draft) }
    }

    @Test
    fun `cancelling gives the draft back without a selection`() {
        compose.setContent { Content() }
        startEditing()
        compose.waitForIdle()

        compose.onNodeWithText(context.getString(R.string.cancel)).performClick()

        compose.runOnIdle { assertEquals("half typed", draft) }
        assertEquals(TextRange(10), selection())
    }

    @Test
    fun `the text is not selected again when the screen is rebuilt`() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { Content() }
        startEditing()
        compose.waitForIdle()
        field.performTextInputSelection(TextRange(3))

        restoration.emulateSavedInstanceStateRestore()

        assertEquals(TextRange(3), selection())
    }

    @Test
    fun `an ordinary draft is typed where the cursor is`() {
        compose.setContent { Content() }

        field.performTextInputSelection(TextRange(4))
        field.performTextInput("-")

        compose.runOnIdle { assertEquals("half- typed", draft) }
        assertEquals(TextRange(5), selection())
    }

    /** message-queue: editing what is queued uses the same bar, and says what it is. */
    @Test
    fun `editing a queued message shows the bar and its cancel`() {
        var cancelled = 0
        compose.setContent {
            Composer(draft = "uno", working = true, onDraft = {}, onSend = {}, onStop = {}, onVoice = {}, editingQueued = true, onCancelEdit = { cancelled++ })
        }

        compose.onNodeWithText(context.getString(R.string.chat_editing_queued)).assertExists()
        compose.onNodeWithText(context.getString(R.string.cancel)).performClick()

        compose.runOnIdle { assertEquals(1, cancelled) }
    }
}
