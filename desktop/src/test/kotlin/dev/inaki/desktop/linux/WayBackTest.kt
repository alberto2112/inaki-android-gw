package dev.inaki.desktop.linux

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class WayBackTest {
    private fun answers(vararg said: Boolean?) = runBlocking {
        val left = said.toMutableList()
        val way = WayBack { left.removeAt(0) }
        said.map { way.isThere() }
    }

    @Test
    fun `it is asked each time`() = assertEquals(listOf(true, false, true), answers(true, false, true))

    @Test
    fun `a desktop that does not answer is as it was`() {
        assertEquals(listOf(true, true, true), answers(true, null, null))
        assertEquals(listOf(false, false), answers(false, null))
    }

    @Test
    fun `without ever knowing, there is none`() = assertEquals(listOf(false), answers(null))

    @Test
    fun `whoever draws does not wait for it`() = runBlocking {
        var asked: Thread? = null
        WayBack { true.also { asked = Thread.currentThread() } }.isThere()
        assertNotEquals(Thread.currentThread(), asked)
    }
}
