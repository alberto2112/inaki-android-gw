package dev.inaki.app.ui.lock

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PromptRequestsTest {
    private var locked = false
    private var unlocks = 0
    private var enables = 0
    private var shares = 0

    private fun requests(enableRequested: Boolean = false, shareRequested: Boolean = false) =
        PromptRequests(
            enableRequested,
            isLocked = { locked },
            unlock = { unlocks++ },
            enable = { enables++ },
            shareRequested = shareRequested,
            share = { shares++ },
        )

    @Test
    fun `a success after the device tools page asked turns sharing on once and nothing else`() {
        val requests = requests()
        requests.requestShare()

        requests.succeeded()
        requests.succeeded()

        assertEquals(1, shares)
        assertEquals(0, enables)
        assertFalse(requests.shareRequested)
    }

    @Test
    fun `a failed prompt drops the share request`() {
        val requests = requests()
        requests.requestShare()

        requests.failed()
        requests.succeeded()

        assertEquals(0, shares)
    }

    @Test
    fun `a plain unlock never turns sharing on`() {
        locked = true
        val requests = requests()
        requests.requestShare()

        requests.succeeded()

        assertEquals(1, unlocks)
        assertEquals(0, shares)
        assertFalse(requests.shareRequested)
    }

    @Test
    fun `a recreated screen keeps the share request`() {
        val before = requests()
        before.requestShare()

        assertTrue(requests(shareRequested = before.shareRequested).shareRequested)
    }

    @Test
    fun `a success after Ajustes asked turns the lock on once`() {
        val requests = requests()
        requests.requestEnable()

        requests.succeeded()
        requests.succeeded()

        assertEquals(1, enables, "a second success with no new request does not turn it on again")
        assertFalse(requests.enableRequested)
    }

    @Test
    fun `a failed prompt drops the request, so a later success does not turn the lock on`() {
        val requests = requests()
        requests.requestEnable()

        requests.failed()
        requests.succeeded()

        assertEquals(0, enables)
        assertFalse(requests.enableRequested)
    }

    @Test
    fun `a success while locked unlocks and drops a pending request`() {
        locked = true
        val requests = requests()
        requests.requestEnable()

        requests.succeeded()

        assertEquals(1, unlocks)
        assertEquals(0, enables)
        assertFalse(requests.enableRequested)
    }

    @Test
    fun `a recreated screen keeps the request Ajustes made`() {
        val before = requests()
        before.requestEnable()

        val after = requests(enableRequested = before.enableRequested)
        assertTrue(after.enableRequested)

        after.succeeded()
        assertEquals(1, enables)
    }
}
