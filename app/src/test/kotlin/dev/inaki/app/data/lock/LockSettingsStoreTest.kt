package dev.inaki.app.data.lock

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals

class LockSettingsStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun TestScope.store(contents: ByteArray? = null): LockSettingsStore {
        val file = folder.newFile("settings.preferences_pb").also { it.delete() }
        contents?.let(file::writeBytes)
        return LockSettingsStore.create(
            scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
            produceFile = { file },
        )
    }

    @Test
    fun `the lock is off by default`() = runTest {
        assertEquals(LockSettings(enabled = false, timeoutMinutes = 5), store().settings.first())
    }

    @Test
    fun `keeps the lock and its timeout`() = runTest {
        val store = store()

        store.setEnabled(true)
        store.setTimeout(15)

        assertEquals(LockSettings(enabled = true, timeoutMinutes = 15), store.settings.first())
    }

    @Test
    fun `settings that cannot be read keep the app locked`() = runTest {
        val settings = store(contents = byteArrayOf(0x7f, 0x01, 0x02, 0x03)).settings.first()

        assertEquals(true, settings.enabled)
    }

    @Test
    fun `a corrupt settings file is replaced with the lock on, and can still be changed`() = runTest {
        val store = store(contents = byteArrayOf(0x7f, 0x01, 0x02, 0x03))

        store.setTimeout(15)

        assertEquals(LockSettings(enabled = true, timeoutMinutes = 15), store.settings.first())
    }
}
