package dev.inaki.app.ui.settings

import dev.inaki.app.data.devicetools.DeviceToolSettingsStore
import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.devicetools.AgentToolGrant
import dev.inaki.core.devicetools.DeviceTool
import dev.inaki.core.devicetools.DeviceToolSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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
    private val grants = MutableStateFlow<Map<AgentKey, AgentToolGrant>>(emptyMap())
    private val vm by lazy { DeviceToolsViewModel(store, grants, DeviceToolPermissions(34)) }
    private val notif = "android.permission.POST_NOTIFICATIONS"
    private val bg = "android.permission.ACCESS_BACKGROUND_LOCATION"

    @Test fun `background asks notifications only while no agent uses location`() {
        assertEquals(listOf(listOf(notif)), vm.toggleBackground(true))
        vm.resolved(setOf(notif))
        assertTrue(store.state.value.background)
    }

    @Test fun `background also asks background location once any agent of any server uses location`() {
        grants.value = mapOf(AgentKey("s2", "ops") to AgentToolGrant(setOf(DeviceTool.GET_LOCATION)))
        assertEquals(listOf(listOf(notif), listOf(bg)), vm.toggleBackground(true))
    }

    @Test fun `refused background location keeps background on and shows the note until it is turned off`() {
        grants.value = mapOf(AgentKey("s1", "dev") to AgentToolGrant(setOf(DeviceTool.GET_LOCATION)))
        vm.toggleBackground(true)
        vm.resolved(setOf(notif))
        assertTrue(store.state.value.background)
        assertTrue(vm.locationNote.value)
        assertEquals(emptyList(), vm.toggleBackground(false))
        assertFalse(store.state.value.background)
        assertFalse(vm.locationNote.value)
    }

    @Test fun `refused notifications leave background off`() {
        vm.toggleBackground(true)
        vm.resolved(emptySet())
        assertFalse(store.state.value.background)
    }

    @Test fun `the screen state follows the store`() {
        store.state.value = DeviceToolSettings(background = true)
        assertTrue(vm.settings.value.background)
    }
}
