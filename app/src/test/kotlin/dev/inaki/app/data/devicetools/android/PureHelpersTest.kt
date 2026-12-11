package dev.inaki.app.data.devicetools.android

import android.app.Activity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PureHelpersTest {
    @Test
    fun `provider order is gps then network then fused`() {
        assertEquals("gps", LocationChoice.bestProvider(listOf("network", "gps", "fused")))
        assertEquals("network", LocationChoice.bestProvider(listOf("fused", "network")))
        assertEquals("fused", LocationChoice.bestProvider(listOf("fused", "passive")))
        assertNull(LocationChoice.bestProvider(listOf("passive")))
    }

    @Test
    fun `freshest last known fix ignores anything older than the limit`() {
        val now = 1_000_000L
        val entries = listOf((now - 200_000) to "stale", (now - 90_000) to "older", (now - 10_000) to "newest")
        assertEquals("newest", LocationChoice.freshest(entries, now, 120_000))
        assertEquals("older", LocationChoice.freshest(entries.dropLast(1), now, 120_000))
        assertNull(LocationChoice.freshest(listOf((now - 200_000) to "stale"), now, 120_000))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a multipart send is sent only when every part reports ok`() = runTest {
        val tracker = SmsPartTracker(3)
        tracker.onPartResult(0, Activity.RESULT_OK)
        tracker.onPartResult(2, Activity.RESULT_OK)
        assertNull(withTimeoutOrNull(1_000) { tracker.await() })
        tracker.onPartResult(1, Activity.RESULT_OK)
        assertTrue(tracker.await())
    }

    @Test
    fun `one failed part fails the send and later reports do not change it`() = runTest {
        val tracker = SmsPartTracker(2)
        tracker.onPartResult(0, Activity.RESULT_OK)
        tracker.onPartResult(1, 1 /* RESULT_ERROR_GENERIC_FAILURE */)
        tracker.onPartResult(1, Activity.RESULT_OK)
        assertEquals(false, tracker.await())
    }

    @Test
    fun `a repeated report of the same part does not count twice`() = runTest {
        val tracker = SmsPartTracker(2)
        tracker.onPartResult(0, Activity.RESULT_OK)
        tracker.onPartResult(0, Activity.RESULT_OK)
        assertNull(withTimeoutOrNull(1_000) { tracker.await() })
    }
}
