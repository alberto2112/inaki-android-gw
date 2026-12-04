package dev.inaki.app.ui.lock

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PromptRequestsTest {
    private var locked = false
    private var unlocks = 0
    private var enables = 0

    private fun requests(enableRequested: Boolean = false) =
        PromptRequests(enableRequested, isLocked = { locked }, unlock = { unlocks++ }, enable = { enables++ })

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
        after.succeeded()

        assertTrue(before.enableRequested)
        assertEquals(1, enables)
    }
}
