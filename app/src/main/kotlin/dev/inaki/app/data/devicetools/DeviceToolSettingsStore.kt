package dev.inaki.app.data.devicetools

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import dev.inaki.core.devicetools.DeviceToolSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

/** The user's device tool switches (S7). */
interface DeviceToolSettingsStore {
    val settings: Flow<DeviceToolSettings>

    suspend fun update(transform: (DeviceToolSettings) -> DeviceToolSettings)
}

/** DataStore Preferences store; a missing key reads as the safe default of [DeviceToolSettings]. */
class DataStoreDeviceToolSettingsStore(private val store: DataStore<Preferences>) : DeviceToolSettingsStore {
    override val settings: Flow<DeviceToolSettings> = store.data.map { it.toSettings() }

    override suspend fun update(transform: (DeviceToolSettings) -> DeviceToolSettings) {
        store.edit { prefs ->
            val next = transform(prefs.toSettings())
            prefs[NOTIFY] = next.notify
            prefs[GET_LOCATION] = next.getLocation
            prefs[SEND_SMS] = next.sendSms
            prefs[SMS_SILENT] = next.smsSilent
            prefs[SMS_CONTACTS_ONLY] = next.smsContactsOnly
            prefs[BACKGROUND] = next.background
            prefs[FIND_CONTACT] = next.findContact
            prefs[SHARE_WITH_OPERATORS] = next.shareWithOperators
        }
    }

    private fun Preferences.toSettings(): DeviceToolSettings {
        val defaults = DeviceToolSettings()
        return DeviceToolSettings(
            notify = this[NOTIFY] ?: defaults.notify,
            getLocation = this[GET_LOCATION] ?: defaults.getLocation,
            sendSms = this[SEND_SMS] ?: defaults.sendSms,
            smsSilent = this[SMS_SILENT] ?: defaults.smsSilent,
            smsContactsOnly = this[SMS_CONTACTS_ONLY] ?: defaults.smsContactsOnly,
            background = this[BACKGROUND] ?: defaults.background,
            findContact = this[FIND_CONTACT] ?: defaults.findContact,
            shareWithOperators = this[SHARE_WITH_OPERATORS] ?: defaults.shareWithOperators,
        )
    }

    companion object {
        fun create(scope: CoroutineScope, produceFile: () -> File): DeviceToolSettingsStore =
            DataStoreDeviceToolSettingsStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = produceFile))

        private val NOTIFY = booleanPreferencesKey("tool_notify")
        private val GET_LOCATION = booleanPreferencesKey("tool_get_location")
        private val SEND_SMS = booleanPreferencesKey("tool_send_sms")
        private val SMS_SILENT = booleanPreferencesKey("sms_silent")
        private val SMS_CONTACTS_ONLY = booleanPreferencesKey("sms_contacts_only")
        private val BACKGROUND = booleanPreferencesKey("background")
        private val FIND_CONTACT = booleanPreferencesKey("tool_find_contact")
        private val SHARE_WITH_OPERATORS = booleanPreferencesKey("share_with_operators")
    }
}
