package dev.inaki.desktop.library

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class PaceTest {
    @Test
    fun `the first ones go at once and the rest as the time of those passes`() = runTest {
        val pace = Pace(many = 2, windowMs = 60_000, now = { currentTime })
        val went = mutableListOf<Pair<Int, Long>>()
        pace.turn("a").also { went += 1 to currentTime }
        advanceTimeBy(10_000)
        (2..5).forEach { n -> launch { pace.turn("a").also { went += n to currentTime } } }
        advanceTimeBy(200_000)

        assertEquals(listOf(1 to 0L, 2 to 10_000L, 3 to 60_000L, 4 to 70_000L, 5 to 120_000L), went)
    }

    @Test
    fun `each server has its own, and one that stops waiting takes no place`() = runTest {
        val pace = Pace(many = 1, windowMs = 60_000, now = { currentTime })
        pace.turn("a")
        pace.turn("b")
        assertEquals(0, currentTime)

        val left = launch { pace.turn("a") }
        var went = -1L
        launch { pace.turn("a").also { went = currentTime } }
        runCurrent()
        left.cancel()
        advanceTimeBy(60_001)
        assertEquals(60_000, went)
    }
}
