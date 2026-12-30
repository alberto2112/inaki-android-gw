package dev.inaki.app.data.audio

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

/** How the app plays audio; device only. */
interface AudioSettingsStore {
    /** When an audio ends, the next one of its chat or of the library starts (audio-cascade S1); off by default. */
    val cascade: Flow<Boolean>

    suspend fun setCascade(on: Boolean)

    /**
     * Auto-play only sounds with headphones connected and the ringer in normal mode
     * (audio-autoplay S6); on by default.
     */
    val discreetAutoPlay: Flow<Boolean>

    suspend fun setDiscreetAutoPlay(on: Boolean)

    /** The mini player is a tab on the side instead of a strip under the top bar; off by default. */
    val sidePlayer: Flow<Boolean>

    suspend fun setSidePlayer(on: Boolean)

    /** Where the person left the side tab: 0 is the top of the screen, 1 the bottom; never outside them. */
    val sidePlayerHeight: Flow<Float>

    suspend fun setSidePlayerHeight(height: Float)
}

/** A little below the middle: where the thumb rests. */
const val DEFAULT_SIDE_PLAYER_HEIGHT = 0.55f

class DataStoreAudioSettingsStore(private val store: DataStore<Preferences>) : AudioSettingsStore {
    override val cascade: Flow<Boolean> = store.data.map { it[CASCADE] ?: false }

    override suspend fun setCascade(on: Boolean) {
        store.edit { it[CASCADE] = on }
    }

    override val discreetAutoPlay: Flow<Boolean> = store.data.map { it[DISCREET_AUTO_PLAY] ?: true }

    override suspend fun setDiscreetAutoPlay(on: Boolean) {
        store.edit { it[DISCREET_AUTO_PLAY] = on }
    }

    override val sidePlayer: Flow<Boolean> = store.data.map { it[SIDE_PLAYER] ?: false }

    override suspend fun setSidePlayer(on: Boolean) {
        store.edit { it[SIDE_PLAYER] = on }
    }

    override val sidePlayerHeight: Flow<Float> = store.data.map { prefs ->
        prefs[SIDE_PLAYER_HEIGHT]?.takeUnless { it.isNaN() }?.coerceIn(0f, 1f) ?: DEFAULT_SIDE_PLAYER_HEIGHT
    }

    override suspend fun setSidePlayerHeight(height: Float) {
        store.edit { it[SIDE_PLAYER_HEIGHT] = height }
    }

    companion object {
        fun create(scope: CoroutineScope, produceFile: () -> File): AudioSettingsStore =
            DataStoreAudioSettingsStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = produceFile))

        private val CASCADE = booleanPreferencesKey("cascade")
        private val DISCREET_AUTO_PLAY = booleanPreferencesKey("discreet_auto_play")
        private val SIDE_PLAYER = booleanPreferencesKey("side_player")
        private val SIDE_PLAYER_HEIGHT = floatPreferencesKey("side_player_height")
    }
}
