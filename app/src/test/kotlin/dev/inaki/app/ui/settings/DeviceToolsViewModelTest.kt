package dev.inaki.app.ui.settings

import dev.inaki.app.data.devicetools.DeviceToolSettingsStore
import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.core.devicetools.DeviceToolSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceToolsViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private class FakeStore : DeviceToolSettingsStore {
        val state = MutableStateFlow(DeviceToolSettings())
        override val settings: Flow<DeviceToolSettings> = state
        override suspend fun update(transform: (DeviceToolSettings) -> DeviceToolSettings) {
            state.value = transform(state.value)
        }
    }

    private val store = FakeStore()
    private val vm by lazy { DeviceToolsViewModel(store, DeviceToolPermissions(34)) }
    private val notif = "android.permission.POST_NOTIFICATIONS"
    private val bg = "android.permission.ACCESS_BACKGROUND_LOCATION"

    @Test fun `turning sharing on shows the risk notice and changes nothing yet`() {
        vm.toggleSharing(true)
        assertTrue(vm.shareNotice.value)
        assertFalse(store.state.value.shareWithOperators)
    }

    @Test fun `cancelling the notice leaves sharing off`() {
        vm.toggleSharing(true)
        vm.dismissShareNotice()
        assertFalse(vm.shareNotice.value)
        assertFalse(store.state.value.shareWithOperators)
    }

    @Test fun `accepting the notice hides it and waits for the device lock`() {
        vm.toggleSharing(true)
        vm.acceptShareNotice()
        assertFalse(vm.shareNotice.value)
        assertFalse(store.state.value.shareWithOperators)
        vm.shareConfirmed()
        assertTrue(store.state.value.shareWithOperators)
    }

    @Test fun `the notice shows every time sharing is turned on`() {
        vm.toggleSharing(true)
        vm.acceptShareNotice()
        vm.shareConfirmed()
        vm.toggleSharing(false)
        vm.toggleSharing(true)
        assertTrue(vm.shareNotice.value)
    }

    @Test fun `turning sharing off needs no notice and applies at once`() {
        store.state.value = DeviceToolSettings(shareWithOperators = true)
        vm.toggleSharing(false)
        assertFalse(vm.shareNotice.value)
        assertFalse(store.state.value.shareWithOperators)
    }

    @Test fun `turning a tool on returns its permission steps and changes nothing yet`() {
        val steps = vm.toggle(DeviceToolSwitch.SEND_SMS, true)
        assertEquals(listOf(listOf("android.permission.SEND_SMS", "android.permission.READ_CONTACTS")), steps)
        assertFalse(store.state.value.sendSms)
    }

    @Test fun `granted permissions turn the switch on`() {
        vm.toggle(DeviceToolSwitch.NOTIFY, true)
        vm.resolved(DeviceToolSwitch.NOTIFY, setOf(notif))
        assertTrue(store.state.value.notify)
    }

    @Test fun `refused permissions leave the switch off`() {
        vm.toggle(DeviceToolSwitch.NOTIFY, true)
        vm.resolved(DeviceToolSwitch.NOTIFY, emptySet())
        assertFalse(store.state.value.notify)
    }

    @Test fun `turning a tool off needs no permission and applies at once`() {
        store.state.value = DeviceToolSettings(notify = true)
        assertEquals(emptyList(), vm.toggle(DeviceToolSwitch.NOTIFY, false))
        assertFalse(store.state.value.notify)
    }

    @Test fun `turning off send_sms keeps the sub-switch values`() {
        store.state.value = DeviceToolSettings(sendSms = true, smsSilent = true, smsContactsOnly = false)
        vm.toggle(DeviceToolSwitch.SEND_SMS, false)
        assertEquals(DeviceToolSettings(sendSms = false, smsSilent = true, smsContactsOnly = false), store.state.value)
    }

    @Test fun `the sub-switches write their own values`() {
        vm.setSmsSilent(true)
        vm.setSmsContactsOnly(false)
        assertTrue(store.state.value.smsSilent)
        assertFalse(store.state.value.smsContactsOnly)
    }

    @Test fun `refused background location keeps background on and shows the note until it is turned off`() {
        store.state.value = DeviceToolSettings(getLocation = true)
        assertEquals(listOf(listOf(notif), listOf(bg)), vm.toggle(DeviceToolSwitch.BACKGROUND, true))
        vm.resolved(DeviceToolSwitch.BACKGROUND, setOf(notif))
        assertTrue(store.state.value.background)
        assertTrue(vm.locationNote.value)
        vm.toggle(DeviceToolSwitch.BACKGROUND, false)
        assertFalse(store.state.value.background)
        assertFalse(vm.locationNote.value)
    }

    @Test fun `the screen state follows the store`() {
        store.state.value = DeviceToolSettings(notify = true)
        assertTrue(vm.settings.value.notify)
    }

    @Test fun `find_contact has its own switch, independent of send_sms`() {
        store.state.value = DeviceToolSettings(sendSms = true)
        vm.toggle(DeviceToolSwitch.FIND_CONTACT, true)
        vm.resolved(DeviceToolSwitch.FIND_CONTACT, setOf("android.permission.READ_CONTACTS"))
        assertEquals(DeviceToolSettings(sendSms = true, findContact = true), store.state.value)

        vm.toggle(DeviceToolSwitch.FIND_CONTACT, false)
        assertEquals(DeviceToolSettings(sendSms = true), store.state.value)
    }
}
