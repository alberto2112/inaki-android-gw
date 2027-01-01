package dev.inaki.app.data.devicetools

import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.devicetools.AgentToolGrant
import dev.inaki.core.devicetools.DeviceTool
import dev.inaki.core.devicetools.DeviceToolSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals

class DeviceToolSettingsStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { folder.newFile("device-tools.preferences_pb").also { it.delete() } }

    private fun TestScope.store(): DataStoreDeviceToolSettingsStore = DataStoreDeviceToolSettingsStore.create(
        scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        produceFile = { file },
    )

    private val dev = AgentKey("s1", "dev")
    private val ops = AgentKey("s1", "ops")
    private val other = AgentKey("s2", "dev")

    @Test
    fun `missing keys read as the safe defaults`() = runTest {
        val store = store()
        assertEquals(DeviceToolSettings(), store.settings.first())
        assertEquals(emptyMap(), store.grants.first())
    }

    @Test
    fun `background round trips`() = runTest {
        val store = store()
        store.update { it.copy(background = true) }
        assertEquals(DeviceToolSettings(background = true), store.settings.first())
    }

    @Test
    fun `a grant round trips every field, per agent of each server`() = runTest {
        val store = store()
        val full = AgentToolGrant(DeviceTool.entries.toSet(), smsSilent = true, smsContactsOnly = false, sharedWithOperators = true, photoSilent = true, screenshotSilent = true, smsAutoReply = true, commandSilent = true)
        store.update(dev) { full }
        store.update(other) { it.with(DeviceTool.NOTIFY, true) }

        assertEquals(mapOf(dev to full, other to AgentToolGrant(setOf(DeviceTool.NOTIFY))), store.grants.first())
    }

    @Test
    fun `an update starts from the safe defaults and changes only that agent`() = runTest {
        val store = store()
        store.update(dev) { it.with(DeviceTool.SEND_SMS, true) }
        store.update(ops) { it.copy(smsSilent = true) }
        store.update(dev) { it.copy(sharedWithOperators = true) }

        assertEquals(
            mapOf(
                dev to AgentToolGrant(setOf(DeviceTool.SEND_SMS), sharedWithOperators = true),
                ops to AgentToolGrant(smsSilent = true),
            ),
            store.grants.first(),
        )
    }

    @Test
    fun `an agent back to all defaults is not stored`() = runTest {
        val store = store()
        store.update(dev) { it.with(DeviceTool.NOTIFY, true) }
        store.update(dev) { it.with(DeviceTool.NOTIFY, false) }

        assertEquals(emptyMap(), store.grants.first())
    }

    @Test
    fun `prune forgets the agents of that server not kept, and nothing of other servers`() = runTest {
        val store = store()
        listOf(dev, ops, other).forEach { key -> store.update(key) { it.with(DeviceTool.NOTIFY, true) } }

        store.prune("s1", setOf("dev"))

        assertEquals(setOf(dev, other), store.grants.first().keys)

        // A returning agent starts all off.
        store.prune("s1", emptySet())
        assertEquals(setOf(other), store.grants.first().keys)
    }

}
