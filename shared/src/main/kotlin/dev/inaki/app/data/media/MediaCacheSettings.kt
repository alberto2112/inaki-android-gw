package dev.inaki.app.data.media

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

/** How much the downloaded media may take on this device (S5): the choices Settings offers. */
enum class MediaCacheLimit(val wire: String, val bytes: Long?) {
    GB2("2gb", 2L * GIB),
    GB5("5gb", 5L * GIB),
    GB10("10gb", 10L * GIB),
    UNLIMITED("unlimited", null),
    ;

    companion object {
        /** Two gigabytes unless the person chose otherwise: room for a lot of photos and voice notes. */
        val DEFAULT = GB2

        fun fromWire(value: String?): MediaCacheLimit = entries.firstOrNull { it.wire == value } ?: DEFAULT
    }
}

private const val GIB = 1024L * 1024 * 1024

/** The media cache's settings; device only. */
interface MediaCacheSettings {
    val limit: Flow<MediaCacheLimit>

    suspend fun setLimit(limit: MediaCacheLimit)
}

class DataStoreMediaCacheSettings(private val store: DataStore<Preferences>) : MediaCacheSettings {
    override val limit: Flow<MediaCacheLimit> = store.data.map { MediaCacheLimit.fromWire(it[LIMIT]) }

    override suspend fun setLimit(limit: MediaCacheLimit) {
        store.edit { it[LIMIT] = limit.wire }
    }

    companion object {
        fun create(scope: CoroutineScope, produceFile: () -> File): MediaCacheSettings =
            DataStoreMediaCacheSettings(PreferenceDataStoreFactory.create(scope = scope, produceFile = produceFile))

        private val LIMIT = stringPreferencesKey("limit")
    }
}
