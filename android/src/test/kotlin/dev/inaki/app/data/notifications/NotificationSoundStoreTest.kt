package dev.inaki.app.data.notifications

import dev.inaki.app.notifications.NotificationSound
import dev.inaki.app.notifications.NotificationSounds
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

class NotificationSoundStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { folder.newFile("notifications.preferences_pb").also { it.delete() } }

    private fun TestScope.store(): DataStoreNotificationSoundStore = DataStoreNotificationSoundStore.create(
        scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        produceFile = { file },
    )

    private val bell = NotificationSound.Tone("content://media/internal/audio/media/12")
    private val dev = AgentKey("s1", "dev")
    private val ops = AgentKey("s1", "ops")
    private val other = AgentKey("s2", "dev")

    @Test
    fun `nothing stored reads as the system default for everyone`() = runTest {
        assertEquals(NotificationSounds(), store().sounds.first())
    }

    @Test
    fun `the global sound and each agent's round trip`() = runTest {
        val store = store()
        store.setGlobal(bell)
        store.setAgent(dev, NotificationSound.Silent)
        store.setAgent(other, NotificationSound.SystemDefault)

        assertEquals(
            NotificationSounds(bell, mapOf(dev to NotificationSound.Silent, other to NotificationSound.SystemDefault)),
            store.sounds.first(),
        )
    }

    @Test
    fun `clearing an agent's sound brings back the global one`() = runTest {
        val store = store()
        store.setGlobal(bell)
        store.setAgent(dev, NotificationSound.Silent)
        store.setAgent(dev, null)

        assertEquals(bell, store.sounds.first().soundFor("s1", "dev"))
        assertEquals(emptyMap(), store.sounds.first().agents)
    }

    @Test
    fun `prune forgets only the gone agents of that server`() = runTest {
        val store = store()
        store.setAgent(dev, bell)
        store.setAgent(ops, bell)
        store.setAgent(other, bell)
        store.prune("s1", keep = setOf("dev"))

        assertEquals(setOf(dev, other), store.sounds.first().agents.keys)
    }
}
