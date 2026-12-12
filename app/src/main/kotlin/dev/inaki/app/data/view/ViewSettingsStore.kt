package dev.inaki.app.data.view

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

/** How the app lays out its screens; device only. */
interface ViewSettingsStore {
    /** The sessions screen shows one tab per server (server-tabs S1); off by default. */
    val serversInTabs: Flow<Boolean>

    suspend fun setServersInTabs(on: Boolean)
}

class DataStoreViewSettingsStore(private val store: DataStore<Preferences>) : ViewSettingsStore {
    override val serversInTabs: Flow<Boolean> = store.data.map { it[SERVERS_IN_TABS] ?: false }

    override suspend fun setServersInTabs(on: Boolean) {
        store.edit { it[SERVERS_IN_TABS] = on }
    }

    companion object {
        fun create(scope: CoroutineScope, produceFile: () -> File): ViewSettingsStore =
            DataStoreViewSettingsStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = produceFile))

        private val SERVERS_IN_TABS = booleanPreferencesKey("servers_in_tabs")
    }
}
