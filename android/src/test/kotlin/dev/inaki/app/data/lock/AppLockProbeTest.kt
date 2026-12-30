package dev.inaki.app.data.lock

import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppLockProbeTest {
    private var now = 0L
    private val lock = AppLock { now }
    private fun minutes(n: Int) = n * 60_000L

    @Test fun `unlocking before the settings arrive does not skip the lock on open`() {
        lock.started(); lock.unlocked()
        lock.configure(LockSettings(enabled = true))
        assertTrue(lock.locked.value)
    }

    @Test fun `settings off at open leaves it unlocked`() {
        lock.started(); lock.configure(LockSettings(enabled = false))
        assertFalse(lock.locked.value)
    }

    @Test fun `a changed timeout applies to the next background`() {
        lock.configure(LockSettings(enabled = true, timeoutMinutes = 30)); lock.started(); lock.unlocked()
        lock.configure(LockSettings(enabled = true, timeoutMinutes = 1))
        lock.stopped(); now += minutes(1); lock.started()
        assertTrue(lock.locked.value)
    }

    @Test fun `an unbalanced stop does not break later counting`() {
        lock.configure(LockSettings(enabled = true, timeoutMinutes = 1))
        lock.stopped(); lock.started(); lock.unlocked()
        lock.stopped(); now += minutes(1); lock.started()
        assertTrue(lock.locked.value)
    }

    @Test fun `staying locked while backgrounded and returning early stays locked`() {
        lock.configure(LockSettings(enabled = true)); lock.started()
        lock.stopped(); now += 1000; lock.started()
        assertTrue(lock.locked.value)
    }

    @Test fun `turning it off then on again does not lock but a later timeout does`() {
        lock.configure(LockSettings(enabled = true, timeoutMinutes = 1)); lock.started(); lock.unlocked()
        lock.configure(LockSettings(enabled = false)); lock.configure(LockSettings(enabled = true, timeoutMinutes = 1))
        assertFalse(lock.locked.value)
        lock.stopped(); now += minutes(1); lock.started()
        assertTrue(lock.locked.value)
    }
}
