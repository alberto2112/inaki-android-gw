package dev.inaki.app.data.view

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import dev.inaki.core.devicetools.AgentKey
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
    fun `the read folders are shown by default and hiding them round trips`() = runTest {
        val store = store()
        assertEquals(false, store.readFoldersHidden.first())
        store.setReadFoldersHidden(true)
        assertEquals(true, store.readFoldersHidden.first())
    }

    /** session-folders S7: a thread until another look is chosen, and it stays as set. */
    @Test
    fun `the folder style is a thread by default and round trips`() = runTest {
        val store = store()
        assertEquals(FolderStyle.THREAD, store.folderStyle.first())
        store.setFolderStyle(FolderStyle.CARD)
        assertEquals(FolderStyle.CARD, store.folderStyle.first())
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

    @Test
    fun `sessions are ungrouped by default and the grouping round trips`() = runTest {
        val store = store()
        assertEquals(SessionGrouping.NONE, store.sessionGrouping.first())
        store.setSessionGrouping(SessionGrouping.AGENT)
        assertEquals(SessionGrouping.AGENT, store.sessionGrouping.first())
    }

    /** The old "Servers in tabs" switch, turned on, carries over as grouping by server. */
    @Test
    fun `the old servers in tabs switch reads as grouping by server`() = runTest {
        val file = folder.newFile("legacy.preferences_pb").also { it.delete() }
        val prefs = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
            produceFile = { file },
        )
        prefs.edit { it[booleanPreferencesKey("servers_in_tabs")] = true }
        val store = DataStoreViewSettingsStore(prefs)

        assertEquals(SessionGrouping.SERVER, store.sessionGrouping.first())
        store.setSessionGrouping(SessionGrouping.NONE)
        assertEquals(SessionGrouping.NONE, store.sessionGrouping.first())
    }

    @Test
    fun `the agent order round trips`() = runTest {
        val store = store()
        assertEquals(emptyList(), store.agentOrder.first())
        val order = listOf(AgentKey("srv-3", "inaki"), AgentKey("srv-1", "nora"))
        store.setAgentOrder(order)
        assertEquals(order, store.agentOrder.first())
    }
}
