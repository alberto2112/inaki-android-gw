package dev.inaki.app.devicetools

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class StreamHostTest {
    @Test
    fun `streams follow the app being visible unless background mode keeps them`() {
        assertTrue(StreamPolicy.follow(visible = true, background = false))
        assertFalse(StreamPolicy.follow(visible = false, background = false))
        assertTrue(StreamPolicy.follow(visible = false, background = true))
        assertTrue(StreamPolicy.follow(visible = true, background = true))
    }

    private class Runs {
        var starts = 0
        var running = false

        suspend fun body() {
            starts++
            running = true
            try {
                awaitCancellation()
            } finally {
                running = false
            }
        }
    }

    @Test
    fun `with background off the streams run only while the app is visible`() = runTest(UnconfinedTestDispatcher()) {
        val visible = MutableStateFlow(false)
        val runs = Runs()
        backgroundScope.launch { StreamHost(visible, MutableStateFlow(false), runs::body).run() }
        assertFalse(runs.running)

        visible.value = true
        assertTrue(runs.running)

        visible.value = false
        assertFalse(runs.running)

        visible.value = true
        assertEquals(2, runs.starts)
    }

    @Test
    fun `with background on they survive the app leaving the screen without restarting`() = runTest(UnconfinedTestDispatcher()) {
        val visible = MutableStateFlow(true)
        val background = MutableStateFlow(true)
        val runs = Runs()
        backgroundScope.launch { StreamHost(visible, background, runs::body).run() }

        visible.value = false
        assertTrue(runs.running)
        assertEquals(1, runs.starts)

        background.value = false
        assertFalse(runs.running)
    }
}
