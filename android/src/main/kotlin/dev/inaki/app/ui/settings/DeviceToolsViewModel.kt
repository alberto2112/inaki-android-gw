package dev.inaki.app.ui.settings

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.app.data.devicetools.DeviceToolSettingsStore
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.devicetools.AgentToolGrant
import dev.inaki.core.devicetools.DeviceToolSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The phone-wide Device tools page (per-agent-device-tools S13): background mode only. Which
 * tools each agent may use is on that agent's screen.
 */
class DeviceToolsViewModel(
    private val store: DeviceToolSettingsStore,
    grants: Flow<Map<AgentKey, AgentToolGrant>>,
    private val permissions: DeviceToolPermissions = DeviceToolPermissions(Build.VERSION.SDK_INT),
) : ViewModel() {
    val settings: StateFlow<DeviceToolSettings> =
        store.settings.stateIn(viewModelScope, SharingStarted.Eagerly, DeviceToolSettings())

    /** What the background permissions depend on: background mode, and whether any agent uses location. */
    val state: StateFlow<PermissionState> = combine(store.settings, grants, PermissionState::of)
        .stateIn(viewModelScope, SharingStarted.Eagerly, PermissionState())

    private val _locationNote = MutableStateFlow(false)

    /** Background location was refused: the page says location works only while the app is open. */
    val locationNote: StateFlow<Boolean> = _locationNote

    /**
     * Background mode was flipped. Turning off applies at once; turning on returns the permission
     * groups to ask (the screen launches them, then calls [resolved]). Empty: already applied.
     */
    fun toggleBackground(on: Boolean): List<List<String>> {
        if (!on) {
            _locationNote.value = false
            setBackground(false)
            return emptyList()
        }
        val plan = permissions.plan(DeviceToolSwitch.BACKGROUND, state.value)
        if (plan.isEmpty()) resolved(emptySet())
        return plan
    }

    /** The permission rounds of background mode finished with [granted] permissions. */
    fun resolved(granted: Set<String>) {
        val outcome = permissions.outcome(DeviceToolSwitch.BACKGROUND, state.value, granted)
        if (!outcome.enable) return
        _locationNote.value = outcome.locationNote
        setBackground(true)
    }

    private fun setBackground(on: Boolean) {
        viewModelScope.launch { store.update { it.copy(background = on) } }
    }
}
