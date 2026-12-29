package dev.inaki.app.ui.chat

import android.content.Context
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.R
import dev.inaki.core.api.Message
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** message-queue S2: how far each of the person's messages got, inside its bubble. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MessageTickTest {
    @get:Rule
    val compose = createComposeRule()

    private fun string(id: Int) = ApplicationProvider.getApplicationContext<Context>().getString(id)
    private val bubble = ChatBubble("m1", ChatRole.USER, "hola")

    @Test
    fun `each state has its tick`() {
        assertEquals(MessageTick.WAITING, bubble.copy(pending = true).tick())
        assertEquals(MessageTick.RECEIVED, bubble.copy(pending = true, sent = true).tick())
        assertEquals(MessageTick.RECEIVED, bubble.copy(delivery = Message.QUEUED).tick())
        assertEquals(MessageTick.RECEIVED, bubble.copy(delivery = Message.DEPOSITED).tick())
        assertEquals(MessageTick.READ, bubble.tick())
        assertEquals(MessageTick.RECEIVED, bubble.tick(tellsRead = false))
        assertEquals(null, bubble.copy(role = ChatRole.AGENT).tick())
    }

    @Test
    fun `a read message says so to a screen reader`() {
        compose.setContent { UserMessage(bubble) }

        compose.onNodeWithContentDescription(string(R.string.chat_tick_read)).assertExists()
    }

    /** A photo or a voice note has no text to sit beside. */
    @Test
    fun `a message without text has its tick too`() {
        compose.setContent { UserMessage(ChatBubble("m1", ChatRole.USER, "", voice = true, delivery = Message.QUEUED)) }

        compose.onNodeWithContentDescription(string(R.string.chat_tick_received)).assertExists()
    }

    private fun marked(text: String) {
        compose.setContent { Surface(Modifier.width(200.dp)) { MarkedText(text) { TickMark(MessageTick.READ) } } }
    }

    private val tick get() = compose.onNodeWithContentDescription(string(R.string.chat_tick_read)).getUnclippedBoundsInRoot()

    @Test
    fun `the tick sits beside a short text`() {
        marked("hola")
        val text = compose.onNodeWithText("hola").getUnclippedBoundsInRoot()

        assertTrue(tick.left >= text.right, "$tick is right of $text")
        assertTrue(tick.bottom <= text.bottom + 1.dp, "$tick is on the line of $text")
    }

    @Test
    fun `the tick goes under a last line that leaves no room`() {
        val full = "m".repeat(200)
        marked(full)
        val text = compose.onNodeWithText(full).getUnclippedBoundsInRoot()

        assertTrue(tick.top >= text.bottom || tick.left >= text.left, "$tick does not cover $text")
        assertTrue(tick.right <= 200.dp)
    }
}
