package dev.inaki.app.data.view

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals

class ViewSettingsStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun TestScope.store(): ViewSettingsStore {
        val file = folder.newFile("view.preferences_pb").also { it.delete() }
        return DataStoreViewSettingsStore.create(
            scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
            produceFile = { file },
        )
    }

    @Test
    fun `no saved server order reads as empty`() = runTest {
        assertEquals(emptyList(), store().serverOrder.first())
    }

    @Test
    fun `the server order round trips`() = runTest {
        val store = store()
        store.setServerOrder(listOf("srv-3", "srv-1", "srv-2"))
        assertEquals(listOf("srv-3", "srv-1", "srv-2"), store.serverOrder.first())
    }
}
