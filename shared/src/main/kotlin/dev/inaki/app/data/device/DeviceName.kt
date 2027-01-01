package dev.inaki.app.data.device

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.File

/**
 * How this device is called on every server, for the person and for the agents that choose between
 * devices (client-declared-tools S12): the name given here or, without one, its [own], the model of
 * the phone or the name of the computer.
 */
class DeviceName(private val store: DataStore<Preferences>, own: String) {
    val own: String = own.trim().take(MAX)

    val name: Flow<String> = store.data.map { it[GIVEN] ?: this.own }.distinctUntilChanged()

    /** A blank [name] gives it back its [own], also when that one changes later. */
    suspend fun set(name: String) {
        val given = name.trim().take(MAX)
        store.edit { if (given.isEmpty() || given == own) it.remove(GIVEN) else it[GIVEN] = given }
    }

    companion object {
        /** What the servers take. */
        const val MAX = 100

        fun create(scope: CoroutineScope, own: String, produceFile: () -> File) =
            DeviceName(PreferenceDataStoreFactory.create(scope = scope, produceFile = produceFile), own)

        private val GIVEN = stringPreferencesKey("name")
    }
}
