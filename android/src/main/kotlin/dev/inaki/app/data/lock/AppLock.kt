package dev.inaki.app.data.lock

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.IOException

/** The app lock (S13, D-22): off by default, turned on in Ajustes. */
data class LockSettings(
    val enabled: Boolean = false,
    /** Minutes in the background after which the app asks to unlock again. */
    val timeoutMinutes: Int = DEFAULT_TIMEOUT_MINUTES,
) {
    companion object {
        const val DEFAULT_TIMEOUT_MINUTES = 5
        val TIMEOUT_CHOICES = listOf(1, 5, 15, 30)
    }
}

/** Kept apart from the encrypted database: the lock must be known before that opens. */
class LockSettingsStore(private val store: DataStore<Preferences>) {
    val settings: Flow<LockSettings> = store.data
        .map { prefs ->
            LockSettings(
                enabled = prefs[ENABLED] ?: false,
                timeoutMinutes = prefs[TIMEOUT] ?: LockSettings.DEFAULT_TIMEOUT_MINUTES,
            )
        }
        // Any other read error keeps the app locked, but unlockable.
        .catch { if (it is IOException) emit(LockSettings(enabled = true)) else throw it }

    suspend fun setEnabled(enabled: Boolean) {
        store.edit { it[ENABLED] = enabled }
    }

    suspend fun setTimeout(minutes: Int) {
        store.edit { it[TIMEOUT] = minutes }
    }

    companion object {
        fun create(scope: CoroutineScope, produceFile: () -> File) = LockSettingsStore(
            PreferenceDataStoreFactory.create(
                // A file that cannot be read is replaced with the lock on: never left open, and
                // still writable, so the person can change it again.
                corruptionHandler = ReplaceFileCorruptionHandler { preferencesOf(ENABLED to true) },
                scope = scope,
                produceFile = produceFile,
            ),
        )

        private val ENABLED = booleanPreferencesKey("lock_enabled")
        private val TIMEOUT = intPreferencesKey("lock_timeout_minutes")
    }
}

/**
 * Whether the app must ask to unlock (S13): on open, and after [LockSettings.timeoutMinutes]
 * in the background. The background starts when no screen of the app is shown; one screen
 * giving way to another (the share sheet, a rotation) is not the background.
 *
 * @param clock a monotonic clock in milliseconds.
 */
class AppLock(private val clock: () -> Long) {
    // Locked until the settings are known: nothing is shown before then.
    private val state = MutableStateFlow(true)
    val locked: StateFlow<Boolean> = state.asStateFlow()

    private val settingsKnown = MutableStateFlow(false)

    /** The settings are known: before that the app is covered, but there is nothing to ask. */
    val known: StateFlow<Boolean> = settingsKnown.asStateFlow()

    private var settings: LockSettings? = null
    private var shown = 0
    private var backgroundSince: Long? = null

    @Synchronized
    fun configure(new: LockSettings) {
        val first = settings == null
        settings = new
        when {
            !new.enabled -> state.value = false
            // Turning it on while in the app does not lock it: only opening the app does.
            first -> state.value = true
        }
        // Last: whoever sees the settings known also sees whether the app is locked.
        settingsKnown.value = true
    }

    /** A screen of the app is shown. */
    @Synchronized
    fun started() {
        shown++
        if (shown != 1) return
        val since = backgroundSince ?: return
        backgroundSince = null
        val current = settings ?: return
        if (current.enabled && clock() - since >= current.timeoutMinutes * MINUTE) state.value = true
    }

    /** A screen of the app is no longer shown. */
    @Synchronized
    fun stopped() {
        shown = (shown - 1).coerceAtLeast(0)
        if (shown == 0) backgroundSince = clock()
    }

    fun unlocked() {
        state.value = false
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
