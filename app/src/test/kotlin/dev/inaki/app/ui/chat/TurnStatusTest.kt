package dev.inaki.app.ui.chat

import android.content.Context
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TurnStatusTest {
    @get:Rule
    val compose = createComposeRule()

    private val words = ApplicationProvider.getApplicationContext<Context>()
        .resources.getStringArray(R.array.chat_working_words).toList()

    private fun shownWord(): String =
        compose.onNodeWithTag("turn-word").fetchSemanticsNode().config
            .let { it[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") }

    /** Moves the clock frame by frame, so every pending delay along the way gets to run. */
    private fun advance(ms: Long) {
        var left = ms
        while (left > 0) {
            compose.mainClock.advanceTimeBy(minOf(16L, left))
            left -= 16
        }
    }

    @Test
    fun `the first word is typed letter by letter`() {
        compose.mainClock.autoAdvance = false
        compose.setContent { TurnStatus(TurnActivity(startedAt = System.currentTimeMillis())) }

        advance(TYPE_MS)
        val partial = shownWord()
        assertTrue(partial.isNotEmpty() && words.first().startsWith(partial.removeSuffix("…")))
        assertTrue(partial.length < words.first().length)

        advance(TYPE_MS * 40)
        compose.onNodeWithTag("turn-word").assertTextEquals(words.first() + "…")
    }

    @Test
    fun `after a while another word from the list takes its place`() {
        compose.mainClock.autoAdvance = false
        compose.setContent { TurnStatus(TurnActivity(startedAt = System.currentTimeMillis())) }

        advance(TYPE_MS * 20)
        compose.onNodeWithTag("turn-word").assertTextEquals(words.first() + "…")
        advance(WORD_HOLD_MS)
        var next = ""
        repeat(40) {
            advance(TYPE_MS)
            val shown = shownWord().removeSuffix("…")
            if (shown != words.first() && shown in words) next = shown
        }
        assertTrue(next.isNotEmpty(), "no other word from the list was shown")
    }

    @Test
    fun `a turn asked to stop says so instead of the words`() {
        compose.mainClock.autoAdvance = false
        compose.setContent { TurnStatus(TurnActivity(startedAt = System.currentTimeMillis(), stopping = true)) }

        val stopping = ApplicationProvider.getApplicationContext<Context>().getString(R.string.chat_stopping)
        compose.onNodeWithTag("turn-word").assertTextEquals(stopping)
        advance(TYPE_MS * 5)
        compose.onNodeWithTag("turn-word").assertTextEquals(stopping)
    }

    @Test
    fun `the next word never repeats the current one`() {
        val random = Random(7)
        var previous = 0
        repeat(200) {
            val next = nextWordIndex(size = 3, previous = previous, random = random)
            assertNotEquals(previous, next)
            assertTrue(next in 0 until 3)
            previous = next
        }
        assertEquals(0, nextWordIndex(size = 1, previous = 0, random = random))
    }

    private companion object {
        const val TYPE_MS = 100L
    }
}
