package dev.inaki.app.data.voice

import org.junit.Test
import kotlin.test.assertEquals

/** The time a voice note holds: paused spans are left out, as MediaRecorder leaves them out of the file. */
class RecordingClockTest {
    private var now = 1_000L
    private val clock = RecordingClock { now }

    @Test
    fun `counts the time since start`() {
        clock.start()
        now += 2_500

        assertEquals(2_500L, clock.recorded())
    }

    @Test
    fun `leaves paused spans out`() {
        clock.start()
        now += 1_000
        clock.pause()
        now += 5_000
        assertEquals(1_000L, clock.recorded(), "frozen while paused")

        clock.resume()
        now += 700
        assertEquals(1_700L, clock.recorded())
    }

    @Test
    fun `pausing or resuming twice changes nothing`() {
        clock.start()
        now += 400
        clock.pause()
        clock.pause()
        now += 300
        clock.resume()
        clock.resume()
        now += 100

        assertEquals(500L, clock.recorded())
    }
}
