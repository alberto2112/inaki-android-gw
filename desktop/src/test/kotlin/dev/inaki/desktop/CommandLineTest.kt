package dev.inaki.desktop

import org.junit.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CommandLineTest {
    @Test
    fun `it tells what it can be asked for`() {
        val help = answerTo(arrayOf("--help"), version = "1.2.3")!!
        assertContains(help, "Usage: inaki-desktop")
        assertContains(help, "--version")
        assertEquals(help, answerTo(arrayOf("-h"), version = "1.2.3"))
    }

    @Test
    fun `it tells its version`() {
        assertEquals("Iñaki 1.2.3", answerTo(arrayOf("--version"), version = "1.2.3"))
        assertEquals("Iñaki, not installed", answerTo(arrayOf("--version"), version = null))
    }

    @Test
    fun `anything else opens the app`() {
        assertNull(answerTo(emptyArray(), version = "1.2.3"))
        // What a desktop may pass to any app.
        assertNull(answerTo(arrayOf("file:///home/marta/plan.pdf"), version = "1.2.3"))
    }
}
