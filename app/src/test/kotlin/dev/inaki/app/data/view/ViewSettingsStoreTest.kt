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

    /** chat-list-cards S7: off until turned on, and it stays as set. */
    @Test
    fun `the last message preview is off by default and round trips`() = runTest {
        val store = store()
        assertEquals(false, store.lastMessagePreview.first())
        store.setLastMessagePreview(true)
        assertEquals(true, store.lastMessagePreview.first())
    }

    /** list-styles: cards until another style is chosen, and it stays as set. */
    @Test
    fun `the list style is cards by default and round trips`() = runTest {
        val store = store()
        assertEquals(ListStyle.CARDS, store.listStyle.first())
        store.setListStyle(ListStyle.AIR)
        assertEquals(ListStyle.AIR, store.listStyle.first())
    }

    @Test
    fun `the server order round trips`() = runTest {
        val store = store()
        store.setServerOrder(listOf("srv-3", "srv-1", "srv-2"))
        assertEquals(listOf("srv-3", "srv-1", "srv-2"), store.serverOrder.first())
    }

    /** media-library S5: the library remembers the server it was last used on. */
    @Test
    fun `the library server is unset by default and round trips`() = runTest {
        val store = store()
        assertEquals(null, store.libraryServer.first())
        store.setLibraryServer("srv-2")
        assertEquals("srv-2", store.libraryServer.first())
    }
}
