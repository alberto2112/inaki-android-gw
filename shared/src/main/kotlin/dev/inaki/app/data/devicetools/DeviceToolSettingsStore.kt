package dev.inaki.app.data.devicetools

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.devicetools.AgentToolGrant
import dev.inaki.core.devicetools.DeviceTool
import dev.inaki.core.devicetools.DeviceToolSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File

/** The per-phone device tool settings: background mode (per-agent-device-tools S2). */
interface DeviceToolSettingsStore {
    val settings: Flow<DeviceToolSettings>

    suspend fun update(transform: (DeviceToolSettings) -> DeviceToolSettings)
}

/** What the user granted each agent of each server (per-agent-device-tools S1, S2, S10). */
interface AgentToolGrantStore {
    /** Only agents with something stored; any other agent has the all-off [AgentToolGrant]. */
    val grants: Flow<Map<AgentKey, AgentToolGrant>>

    suspend fun update(key: AgentKey, transform: (AgentToolGrant) -> AgentToolGrant)

    /** Forgets every agent of [serverId] not in [keep]: a returning agent starts all off (S10). */
    suspend fun prune(serverId: String, keep: Set<String>)
}

/**
 * DataStore Preferences store for both; a missing key reads as the safe defaults. The grants are
 * one JSON value, so an update of one agent is a single atomic edit. The global switches of the
 * earlier design are not read: they are dropped without migration (S12).
 */
class DataStoreDeviceToolSettingsStore(private val store: DataStore<Preferences>) : DeviceToolSettingsStore, AgentToolGrantStore {
    override val settings: Flow<DeviceToolSettings> =
        store.data.map { DeviceToolSettings(background = it[BACKGROUND] ?: false) }.distinctUntilChanged()

    override suspend fun update(transform: (DeviceToolSettings) -> DeviceToolSettings) {
        store.edit { prefs ->
            prefs[BACKGROUND] = transform(DeviceToolSettings(background = prefs[BACKGROUND] ?: false)).background
        }
    }

    override val grants: Flow<Map<AgentKey, AgentToolGrant>> = store.data.map { decode(it[GRANTS]) }.distinctUntilChanged()

    override suspend fun update(key: AgentKey, transform: (AgentToolGrant) -> AgentToolGrant) = edit { all ->
        val next = transform(all[key] ?: AgentToolGrant())
        if (next == AgentToolGrant()) all - key else all + (key to next)
    }

    override suspend fun prune(serverId: String, keep: Set<String>) = edit { all ->
        all.filterKeys { it.serverId != serverId || it.agentId in keep }
    }

    private suspend fun edit(transform: (Map<AgentKey, AgentToolGrant>) -> Map<AgentKey, AgentToolGrant>) {
        store.edit { prefs ->
            val current = decode(prefs[GRANTS])
            val next = transform(current)
            if (next != current) prefs[GRANTS] = encode(next)
        }
    }

    @Serializable
    private data class StoredGrant(
        @SerialName("server") val serverId: String,
        @SerialName("agent") val agentId: String,
        val tools: List<String> = emptyList(),
        @SerialName("sms_silent") val smsSilent: Boolean = false,
        @SerialName("sms_contacts_only") val smsContactsOnly: Boolean = true,
        @SerialName("shared_with_operators") val sharedWithOperators: Boolean = false,
        @SerialName("photo_silent") val photoSilent: Boolean = false,
        @SerialName("screenshot_silent") val screenshotSilent: Boolean = false,
        @SerialName("sms_auto_reply") val smsAutoReply: Boolean = false,
        @SerialName("command_silent") val commandSilent: Boolean = false,
    )

    private fun encode(grants: Map<AgentKey, AgentToolGrant>): String = JSON.encodeToString(
        grants.map { (key, grant) ->
            StoredGrant(
                key.serverId, key.agentId, grant.tools.map { it.wire }.sorted(),
                grant.smsSilent, grant.smsContactsOnly, grant.sharedWithOperators, grant.photoSilent, grant.screenshotSilent,
                grant.smsAutoReply, grant.commandSilent,
            )
        }.sortedWith(compareBy({ it.serverId }, { it.agentId })),
    )

    /** Unreadable data reads as nothing granted: failing closed, never open. */
    private fun decode(raw: String?): Map<AgentKey, AgentToolGrant> {
        if (raw == null) return emptyMap()
        val stored = try {
            JSON.decodeFromString<List<StoredGrant>>(raw)
        } catch (_: SerializationException) {
            return emptyMap()
        } catch (_: IllegalArgumentException) {
            return emptyMap()
        }
        return stored.associate { row ->
            AgentKey(row.serverId, row.agentId) to AgentToolGrant(
                tools = row.tools.mapNotNull(DeviceTool::fromWire).toSet(),
                smsSilent = row.smsSilent,
                smsContactsOnly = row.smsContactsOnly,
                sharedWithOperators = row.sharedWithOperators,
                photoSilent = row.photoSilent,
                screenshotSilent = row.screenshotSilent,
                smsAutoReply = row.smsAutoReply,
                commandSilent = row.commandSilent,
            )
        }
    }

    companion object {
        fun create(scope: CoroutineScope, produceFile: () -> File): DataStoreDeviceToolSettingsStore =
            DataStoreDeviceToolSettingsStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = produceFile))

        private val JSON = Json { ignoreUnknownKeys = true }
        private val BACKGROUND = booleanPreferencesKey("background")
        private val GRANTS = stringPreferencesKey("agent_grants")
    }
}
