package dev.inaki.app.data.audio

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

/** How the app plays audio; device only. */
interface AudioSettingsStore {
    /** When an audio ends, the next one of its chat or of the library starts (audio-cascade S1); off by default. */
    val cascade: Flow<Boolean>

    suspend fun setCascade(on: Boolean)
}

class DataStoreAudioSettingsStore(private val store: DataStore<Preferences>) : AudioSettingsStore {
    override val cascade: Flow<Boolean> = store.data.map { it[CASCADE] ?: false }

    override suspend fun setCascade(on: Boolean) {
        store.edit { it[CASCADE] = on }
    }

    companion object {
        fun create(scope: CoroutineScope, produceFile: () -> File): AudioSettingsStore =
            DataStoreAudioSettingsStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = produceFile))

        private val CASCADE = booleanPreferencesKey("cascade")
    }
}
