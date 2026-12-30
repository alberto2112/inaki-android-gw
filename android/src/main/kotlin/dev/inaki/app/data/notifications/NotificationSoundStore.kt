package dev.inaki.app.data.notifications

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.inaki.app.notifications.NotificationSound
import dev.inaki.app.notifications.NotificationSounds
import dev.inaki.core.devicetools.AgentKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File

/** The message notification sounds of this phone: the global one and each agent's own. */
interface NotificationSoundStore {
    val sounds: Flow<NotificationSounds>

    suspend fun setGlobal(sound: NotificationSound)

    /** Null takes the agent back to the global sound. */
    suspend fun setAgent(key: AgentKey, sound: NotificationSound?)

    /** Forgets every agent of [serverId] not in [keep]. */
    suspend fun prune(serverId: String, keep: Set<String>)
}

/** DataStore Preferences; anything missing or unreadable reads as the system default. */
class DataStoreNotificationSoundStore(private val store: DataStore<Preferences>) : NotificationSoundStore {
    override val sounds: Flow<NotificationSounds> = store.data.map(::read).distinctUntilChanged()

    override suspend fun setGlobal(sound: NotificationSound) {
        store.edit { it[GLOBAL] = sound.encode() }
    }

    override suspend fun setAgent(key: AgentKey, sound: NotificationSound?) = editAgents { all ->
        if (sound == null) all - key else all + (key to sound)
    }

    override suspend fun prune(serverId: String, keep: Set<String>) = editAgents { all ->
        all.filterKeys { it.serverId != serverId || it.agentId in keep }
    }

    private suspend fun editAgents(transform: (Map<AgentKey, NotificationSound>) -> Map<AgentKey, NotificationSound>) {
        store.edit { prefs ->
            val current = decodeAgents(prefs[AGENTS])
            val next = transform(current)
            if (next != current) prefs[AGENTS] = encodeAgents(next)
        }
    }

    private fun read(prefs: Preferences) = NotificationSounds(
        global = prefs[GLOBAL]?.let(NotificationSound::decode) ?: NotificationSound.SystemDefault,
        agents = decodeAgents(prefs[AGENTS]),
    )

    @Serializable
    private data class StoredSound(
        @SerialName("server") val serverId: String,
        @SerialName("agent") val agentId: String,
        val sound: String,
    )

    private fun encodeAgents(agents: Map<AgentKey, NotificationSound>): String = JSON.encodeToString(
        agents.map { (key, sound) -> StoredSound(key.serverId, key.agentId, sound.encode()) }
            .sortedWith(compareBy({ it.serverId }, { it.agentId })),
    )

    private fun decodeAgents(raw: String?): Map<AgentKey, NotificationSound> {
        if (raw == null) return emptyMap()
        val stored = try {
            JSON.decodeFromString<List<StoredSound>>(raw)
        } catch (_: SerializationException) {
            return emptyMap()
        } catch (_: IllegalArgumentException) {
            return emptyMap()
        }
        return stored.mapNotNull { row -> NotificationSound.decode(row.sound)?.let { AgentKey(row.serverId, row.agentId) to it } }.toMap()
    }

    companion object {
        fun create(scope: CoroutineScope, produceFile: () -> File): DataStoreNotificationSoundStore =
            DataStoreNotificationSoundStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = produceFile))

        private val JSON = Json { ignoreUnknownKeys = true }
        private val GLOBAL = stringPreferencesKey("global_sound")
        private val AGENTS = stringPreferencesKey("agent_sounds")
    }
}
