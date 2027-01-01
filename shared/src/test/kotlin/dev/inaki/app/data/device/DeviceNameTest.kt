package dev.inaki.app.data.device

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals

class DeviceNameTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val TestScope.store
        get() = PreferenceDataStoreFactory.create(scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))) {
            folder.root.resolve("device.preferences_pb")
        }

    @Test
    fun `it has its own name until it is given one, and again when that one is taken away`() = runTest {
        val kept = store
        val device = DeviceName(kept, "Pixel 8")
        assertEquals("Pixel 8", device.name.first())

        device.set("  Ana's phone ")
        assertEquals("Ana's phone", device.name.first())
        assertEquals("Ana's phone", DeviceName(kept, "Pixel 8").name.first())

        device.set("  ")
        assertEquals("Pixel 8", device.name.first())
    }

    @Test
    fun `given its own name it goes on following it`() = runTest {
        val kept = store
        DeviceName(kept, "Studio").set("Studio")

        assertEquals("Mac mini", DeviceName(kept, "Mac mini").name.first())
    }

    @Test
    fun `no name is longer than what the servers take`() = runTest {
        val device = DeviceName(store, "x".repeat(150))
        assertEquals(100, device.name.first().length)

        device.set("y".repeat(150))
        assertEquals("y".repeat(100), device.name.first())
    }
}
