package dev.inaki.desktop.net

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

/** In real time: it looks every three seconds. */
class InterruptionsTest {
    @Volatile private var asleep = 0L
    @Volatile private var late = 0L
    @Volatile private var network = setOf("192.168.1.20")

    private val told = interruptions(clock = { asleep + late + 1_000 }, ticking = { late }, network = { network })

    private fun tells(change: () -> Unit) = runBlocking {
        val next = async { withTimeout(10_000) { told.first() } }
        delay(500)
        change()
        next.await()
    }

    @Test
    fun `waking up is told`() = tells { asleep += 60_000 }

    @Test
    fun `another network is told`() = tells { network = setOf("10.0.0.7") }

    @Test
    fun `losing the network is told`() = tells { network = emptySet() }

    @Test
    fun `a late timer is not a sleep, nor is a clock set right`() = runBlocking {
        val times = AtomicInteger()
        val watching = told.onEach { times.incrementAndGet() }.launchIn(this)
        delay(500)
        late += 60_000
        asleep += 2_000
        delay(4_000)
        watching.cancel()
        assertEquals(0, times.get())
    }
}
