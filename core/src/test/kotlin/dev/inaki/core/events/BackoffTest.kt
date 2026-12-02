package dev.inaki.core.events

import org.junit.Test
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BackoffTest {
    @Test
    fun `grows exponentially up to the cap without jitter`() {
        val backoff = Backoff(initialMillis = 1_000, maxMillis = 10_000, factor = 2.0, jitter = 0.0)

        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 10_000L, 10_000L), (0..5).map { backoff.delayFor(it) })
    }

    @Test
    fun `jitter stays within its band and under the cap`() {
        val backoff = Backoff(initialMillis = 1_000, maxMillis = 60_000, factor = 2.0, jitter = 0.2, random = Random(7))

        repeat(50) {
            val d = backoff.delayFor(2)
            assertTrue(d in 3_200L..4_800L, "delay $d out of band")
        }
        repeat(50) { assertTrue(backoff.delayFor(30) <= 60_000L) }
    }

    @Test
    fun `huge attempt counts do not overflow`() {
        assertEquals(60_000L, Backoff(jitter = 0.0).delayFor(Int.MAX_VALUE))
    }
}
