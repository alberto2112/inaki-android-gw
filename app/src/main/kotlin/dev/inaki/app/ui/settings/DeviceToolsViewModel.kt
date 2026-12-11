package dev.inaki.app.ui.settings

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.app.data.devicetools.DeviceToolSettingsStore
import dev.inaki.core.devicetools.DeviceToolSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class DeviceToolsViewModel(
    private val store: DeviceToolSettingsStore,
    private val permissions: DeviceToolPermissions = DeviceToolPermissions(Build.VERSION.SDK_INT),
) : ViewModel() {
    val settings: StateFlow<DeviceToolSettings> =
        store.settings.stateIn(viewModelScope, SharingStarted.Eagerly, DeviceToolSettings())

    private val _locationNote = MutableStateFlow(false)

    /** Background location was refused: the page says location works only while the app is open. */
    val locationNote: StateFlow<Boolean> = _locationNote

    /**
     * The switch was flipped. Turning off applies at once; turning on returns the permission
     * groups to ask (the screen launches them, then calls [resolved]). Empty: already applied.
     */
    fun toggle(switch: DeviceToolSwitch, on: Boolean): List<List<String>> {
        if (!on) {
            apply(switch, false)
            return emptyList()
        }
        val plan = permissions.plan(switch, settings.value)
        if (plan.isEmpty()) resolved(switch, emptySet())
        return plan
    }

    /** The permission rounds of [switch] finished with [granted] permissions. */
    fun resolved(switch: DeviceToolSwitch, granted: Set<String>) {
        val outcome = permissions.outcome(switch, settings.value, granted)
        if (!outcome.enable) return
        _locationNote.value = outcome.locationNote
        apply(switch, true)
    }

    fun setSmsSilent(value: Boolean) = update { it.copy(smsSilent = value) }

    fun setSmsContactsOnly(value: Boolean) = update { it.copy(smsContactsOnly = value) }

    private fun apply(switch: DeviceToolSwitch, on: Boolean) {
        if (switch == DeviceToolSwitch.BACKGROUND && !on) _locationNote.value = false
        update {
            when (switch) {
                DeviceToolSwitch.NOTIFY -> it.copy(notify = on)
                DeviceToolSwitch.GET_LOCATION -> it.copy(getLocation = on)
                DeviceToolSwitch.SEND_SMS -> it.copy(sendSms = on)
                DeviceToolSwitch.FIND_CONTACT -> it.copy(findContact = on)
                DeviceToolSwitch.BACKGROUND -> it.copy(background = on)
            }
        }
    }

    private fun update(transform: (DeviceToolSettings) -> DeviceToolSettings) {
        viewModelScope.launch { store.update(transform) }
    }
}
