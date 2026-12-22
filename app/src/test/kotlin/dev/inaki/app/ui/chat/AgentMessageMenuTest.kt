package dev.inaki.app.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** message-menu S4: the menu on an agent's message. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AgentMessageMenuTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val formatted = context.getString(R.string.chat_copy_formatted)
    private val plain = context.getString(R.string.chat_copy_plain)
    private val select = context.getString(R.string.chat_select_text)
    private val clip: ClipData.Item? get() = context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)

    private fun show(text: String) = compose.setContent { AgentMessage(ChatBubble("k1", ChatRole.AGENT, text)) }

    private fun hold(text: String) = compose.onNodeWithText(text, substring = true).performTouchInput { longClick() }

    @Test
    fun `copying with formatting gives rich text, and Markdown to apps that take only text`() {
        show("Use **strong** flour")

        hold("strong")
        compose.onNodeWithText(formatted).performClick()

        compose.runOnIdle {
            assertEquals("<p>Use <b>strong</b> flour</p>", clip?.htmlText)
            assertEquals("Use **strong** flour", clip?.text?.toString())
        }
    }

    @Test
    fun `copying without formatting gives only the text`() {
        show("Use **strong** flour")

        hold("strong")
        compose.onNodeWithText(plain).performClick()

        compose.runOnIdle {
            assertEquals("Use strong flour", clip?.text?.toString())
            assertNull(clip?.htmlText)
        }
    }

    @Test
    fun `there is nothing to edit in it, and its text opens apart to select`() {
        show("Use **strong** flour")

        hold("strong")
        compose.onNodeWithText(context.getString(R.string.chat_edit_from_here)).assertDoesNotExist()
        compose.onNodeWithText(select).performClick()

        compose.onNode(hasText("Use strong flour") and hasAnyAncestor(hasTestTag("select-text")), useUnmergedTree = true).assertExists()
    }

    @Test
    fun `a code block keeps its own copy button`() {
        show("Run this:\n```\nls -la\n```")

        compose.onNodeWithText(context.getString(R.string.chat_copy)).performClick()

        compose.runOnIdle { assertEquals("ls -la", clip?.text?.toString()) }
        compose.onNodeWithText(formatted).assertDoesNotExist()
    }

    @Test
    fun `a link still opens with a tap`() {
        val opened = mutableListOf<String>()
        val handler = object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides handler) {
                AgentMessage(ChatBubble("k1", ChatRole.AGENT, "[recipe](https://a.b/c)"))
            }
        }

        compose.onNode(hasText("recipe"), useUnmergedTree = true).performTouchInput { down(center); up() }

        compose.runOnIdle { assertEquals(listOf("https://a.b/c"), opened) }
    }
}
