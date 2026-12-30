package dev.inaki.app.ui.sessions

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RenameSessionDialogTest {
    @Test
    fun `a new non-blank title within the limit can be saved`() {
        assertTrue(canRename("Viaje", "Compras"))
        assertTrue(canRename("Viaje", null))
        assertTrue(canRename("x".repeat(200), "Compras"))
    }

    @Test
    fun `a blank, unchanged or too long title cannot`() {
        assertFalse(canRename("   ", "Compras"))
        assertFalse(canRename(" Compras ", "Compras"))
        assertFalse(canRename("x".repeat(201), "Compras"))
    }
}
