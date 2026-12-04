package dev.inaki.app.data.lock

import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppLockTest {
    private var now = 0L
    private val lock = AppLock { now }

    private fun minutes(n: Int) = n * 60_000L

    @Test
    fun `stays locked until the settings are known`() {
        lock.started()

        assertTrue(lock.locked.value)
    }

    @Test
    fun `never locks when the lock is off`() {
        lock.configure(LockSettings(enabled = false))
        lock.started()
        lock.stopped()
        now += minutes(60)
        lock.started()

        assertFalse(lock.locked.value)
    }

    @Test
    fun `asks to unlock on open when the lock is on`() {
        lock.configure(LockSettings(enabled = true))
        lock.started()

        assertTrue(lock.locked.value)
        lock.unlocked()
        assertFalse(lock.locked.value)
    }

    @Test
    fun `locks again only after the chosen minutes in the background`() {
        lock.configure(LockSettings(enabled = true, timeoutMinutes = 5))
        lock.started()
        lock.unlocked()

        lock.stopped()
        now += minutes(5) - 1
        lock.started()
        assertFalse(lock.locked.value, "back before the timeout")

        lock.stopped()
        now += minutes(5)
        lock.started()
        assertTrue(lock.locked.value, "back after the timeout")
    }

    @Test
    fun `one screen stopping while another is shown is not the background`() {
        lock.configure(LockSettings(enabled = true, timeoutMinutes = 1))
        lock.started()
        lock.unlocked()

        lock.started() // a second screen, the share sheet
        lock.stopped() // the first goes away
        now += minutes(10)
        lock.started()

        assertFalse(lock.locked.value)
    }

    @Test
    fun `turning the lock on while in the app does not lock it`() {
        lock.configure(LockSettings(enabled = false))
        lock.started()

        lock.configure(LockSettings(enabled = true))

        assertFalse(lock.locked.value)
    }

    @Test
    fun `turning the lock off unlocks the app`() {
        lock.configure(LockSettings(enabled = true))
        lock.started()

        lock.configure(LockSettings(enabled = false))

        assertFalse(lock.locked.value)
    }

    @Test
    fun `cannot ask to unlock until the settings are known`() {
        lock.started()
        assertFalse(lock.known.value, "covered, but nothing to ask yet")

        lock.configure(LockSettings(enabled = false))

        assertTrue(lock.known.value)
    }
}
