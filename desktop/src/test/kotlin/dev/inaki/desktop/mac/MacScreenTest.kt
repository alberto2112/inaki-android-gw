package dev.inaki.desktop.mac

import dev.inaki.desktop.mac.MacScreen.Bounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MacScreenTest {
    @Test
    fun `the picture holds every monitor, wherever it is`() {
        val main = Bounds(0.0, 0.0, 2240.0, 1260.0)

        assertEquals("0,0,2240,1260", MacScreen.desktop(listOf(main)))
        // One on the left and higher, another on the right.
        assertEquals("-1920,-200,5600,1460", MacScreen.desktop(listOf(main, Bounds(-1920.0, -200.0, 1920.0, 1080.0), Bounds(2240.0, 0.0, 1440.0, 900.0))))
        assertNull(MacScreen.desktop(emptyList()))
    }
}
