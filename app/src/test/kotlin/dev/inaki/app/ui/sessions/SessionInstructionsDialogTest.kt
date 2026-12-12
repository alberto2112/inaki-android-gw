package dev.inaki.app.ui.sessions

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SessionInstructionsDialogTest {
    @Test
    fun `changed instructions within the limit can be saved, an empty text included`() {
        assertTrue(canSaveInstructions("Sé breve.", ""))
        assertTrue(canSaveInstructions("", "Sé breve."))
        assertTrue(canSaveInstructions("x".repeat(4000), "Sé breve."))
    }

    @Test
    fun `unchanged or too long instructions cannot`() {
        assertFalse(canSaveInstructions(" Sé breve. ", "Sé breve."))
        assertFalse(canSaveInstructions("   ", ""))
        assertFalse(canSaveInstructions("x".repeat(4001), ""))
    }
}
