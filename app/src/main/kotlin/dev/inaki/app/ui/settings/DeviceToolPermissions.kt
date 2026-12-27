package dev.inaki.app.ui.settings

import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.devicetools.AgentToolGrant
import dev.inaki.core.devicetools.DeviceTool
import dev.inaki.core.devicetools.DeviceToolSettings

/** The switches that may need an Android permission (S12): an agent's tools, and background mode. */
enum class DeviceToolSwitch { NOTIFY, GET_LOCATION, SEND_SMS, LISTEN_SMS, FIND_CONTACT, TAKE_PHOTO, TAKE_SCREENSHOT, BACKGROUND }

/**
 * What the permission plan depends on, for the whole phone: background mode, and whether any
 * agent of any server uses location (background location is asked once for the phone).
 */
data class PermissionState(val background: Boolean = false, val locationUsed: Boolean = false) {
    companion object {
        fun of(settings: DeviceToolSettings, grants: Map<AgentKey, AgentToolGrant>) =
            PermissionState(settings.background, grants.values.any { it.isEnabled(DeviceTool.GET_LOCATION) })
    }
}

/** What a permission round decided: whether the switch goes on, and whether to show the location note. */
data class PermissionOutcome(val enable: Boolean, val locationNote: Boolean = false)

/**
 * Which runtime permissions a switch needs and what a refusal means (S11, S12). Pure: the
 * screen only launches the requests it plans and reports back what was granted.
 */
class DeviceToolPermissions(private val sdk: Int) {
    /** Permission groups to ask in order; each group is one system request. Empty: nothing to ask. */
    fun plan(switch: DeviceToolSwitch, settings: PermissionState): List<List<String>> = when (switch) {
        DeviceToolSwitch.NOTIFY -> listOfNotNull(notifications())
        DeviceToolSwitch.GET_LOCATION ->
            listOfNotNull(listOf(FINE, COARSE), if (settings.background) listOf(BACKGROUND_LOCATION) else null)
        DeviceToolSwitch.SEND_SMS -> listOf(listOf(SMS, CONTACTS))
        DeviceToolSwitch.LISTEN_SMS -> listOf(listOf(RECEIVE_SMS, CONTACTS))
        DeviceToolSwitch.FIND_CONTACT -> listOf(listOf(CONTACTS))
        DeviceToolSwitch.TAKE_PHOTO -> listOf(listOf(CAMERA))
        // Not a permission: the user turns the service on in the system settings (capture-tools S2).
        DeviceToolSwitch.TAKE_SCREENSHOT -> emptyList()
        // Android wants background location asked on its own, after the foreground one.
        DeviceToolSwitch.BACKGROUND -> listOfNotNull(notifications(), if (settings.locationUsed) listOf(BACKGROUND_LOCATION) else null)
    }

    fun outcome(switch: DeviceToolSwitch, settings: PermissionState, granted: Set<String>): PermissionOutcome =
        when (switch) {
            DeviceToolSwitch.NOTIFY -> PermissionOutcome(notificationsOk(granted))
            DeviceToolSwitch.GET_LOCATION -> {
                val enable = FINE in granted || COARSE in granted
                PermissionOutcome(enable, locationNote = enable && settings.background && BACKGROUND_LOCATION !in granted)
            }
            DeviceToolSwitch.SEND_SMS -> PermissionOutcome(SMS in granted && CONTACTS in granted)
            DeviceToolSwitch.LISTEN_SMS -> PermissionOutcome(RECEIVE_SMS in granted && CONTACTS in granted)
            DeviceToolSwitch.FIND_CONTACT -> PermissionOutcome(CONTACTS in granted)
            DeviceToolSwitch.TAKE_PHOTO -> PermissionOutcome(CAMERA in granted)
            DeviceToolSwitch.TAKE_SCREENSHOT -> PermissionOutcome(true)
            DeviceToolSwitch.BACKGROUND -> PermissionOutcome(
                enable = notificationsOk(granted),
                locationNote = notificationsOk(granted) && settings.locationUsed && BACKGROUND_LOCATION !in granted,
            )
        }

    private fun notifications(): List<String>? = if (sdk >= 33) listOf(NOTIFICATIONS) else null

    private fun notificationsOk(granted: Set<String>) = sdk < 33 || NOTIFICATIONS in granted

    private companion object {
        const val NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
        const val FINE = "android.permission.ACCESS_FINE_LOCATION"
        const val COARSE = "android.permission.ACCESS_COARSE_LOCATION"
        const val BACKGROUND_LOCATION = "android.permission.ACCESS_BACKGROUND_LOCATION"
        const val SMS = "android.permission.SEND_SMS"
        const val RECEIVE_SMS = "android.permission.RECEIVE_SMS"
        const val CAMERA = "android.permission.CAMERA"
        const val CONTACTS = "android.permission.READ_CONTACTS"
    }
}
