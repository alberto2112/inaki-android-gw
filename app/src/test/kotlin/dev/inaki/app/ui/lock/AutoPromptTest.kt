package dev.inaki.app.ui.lock

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutoPromptTest {
    @Test
    fun `asks by itself once per lock`() {
        val prompt = AutoPrompt()

        assertTrue(prompt.shouldAsk())
        assertFalse(prompt.shouldAsk(), "the lock screen shown again (a rotation) does not ask twice")
    }

    @Test
    fun `a recreated screen remembers it already asked`() {
        val before = AutoPrompt()
        before.shouldAsk()

        val after = AutoPrompt(asked = before.asked)

        assertFalse(after.shouldAsk())
    }

    @Test
    fun `the next lock asks again`() {
        val prompt = AutoPrompt()
        prompt.shouldAsk()

        prompt.unlocked()

        assertTrue(prompt.shouldAsk())
    }

    @Test
    fun `a success while locked unlocks`() {
        assertEquals(PromptOutcome.UNLOCK, promptSucceeded(locked = true, enableRequested = false))
    }

    @Test
    fun `a success turns the lock on only when Ajustes asked for it`() {
        assertEquals(PromptOutcome.ENABLE, promptSucceeded(locked = false, enableRequested = true))
        assertEquals(PromptOutcome.NONE, promptSucceeded(locked = false, enableRequested = false))
    }
}
