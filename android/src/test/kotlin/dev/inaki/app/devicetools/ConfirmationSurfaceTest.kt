package dev.inaki.app.devicetools

import kotlin.test.Test
import kotlin.test.assertEquals

class ConfirmationSurfaceTest {
    @Test
    fun `the sheet asks only when the app is started and unlocked, otherwise a notification does`() {
        assertEquals(ConfirmationSurface.SHEET, ConfirmationSurface.choose(started = true, locked = false))
        assertEquals(ConfirmationSurface.NOTIFICATION, ConfirmationSurface.choose(started = true, locked = true))
        assertEquals(ConfirmationSurface.NOTIFICATION, ConfirmationSurface.choose(started = false, locked = false))
        assertEquals(ConfirmationSurface.NOTIFICATION, ConfirmationSurface.choose(started = false, locked = true))
    }
}
