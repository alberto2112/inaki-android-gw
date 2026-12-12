package dev.inaki.app.data.devicetools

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

    private fun TestScope.store(): DeviceToolSettingsStore {
        val file = folder.newFile("device-tools.preferences_pb").also { it.delete() }
        return DataStoreDeviceToolSettingsStore.create(
            scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
            produceFile = { file },
        )
    }

    @Test
    fun `missing keys read as the safe defaults`() = runTest {
        assertEquals(DeviceToolSettings(), store().settings.first())
    }

    @Test
    fun `an update round trips every switch`() = runTest {
        val store = store()
        val changed = DeviceToolSettings(
            notify = true, getLocation = true, sendSms = true,
            smsSilent = true, smsContactsOnly = false, background = true, findContact = true,
            shareWithOperators = true,
        )
        store.update { changed }
        assertEquals(changed, store.settings.first())
    }

    @Test
    fun `an update changes only what the transform changes`() = runTest {
        val store = store()
        store.update { it.copy(sendSms = true) }
        store.update { it.copy(smsSilent = true) }
        assertEquals(DeviceToolSettings(sendSms = true, smsSilent = true), store.settings.first())
    }
}
