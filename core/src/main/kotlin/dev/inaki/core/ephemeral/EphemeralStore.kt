package dev.inaki.core.ephemeral

import dev.inaki.core.api.Message
import dev.inaki.core.api.TurnState
import kotlinx.coroutines.flow.Flow

/** An ephemeral session as kept on this device (S9): the server keeps nothing of it. */
data class Ephemeral(
    val serverId: String,
    val ephId: String,
    val agentId: String,
    /** The `titulo` of the first `final`; null until then. */
    val title: String?,
    /** The `estado` of the last `final`, sent back with the next turn; null before the first. */
    val state: TurnState?,
    val createdAt: Long,
    val updatedAt: Long,
    /** The devices chosen in it, besides this one. */
    val deviceIds: List<String> = emptyList(),
)

/** Where ephemeral sessions and their history live: only the encrypted database (S9, D-1). */
interface EphemeralStore {
    /** Every ephemeral on this device, most recently used first. */
    fun observe(): Flow<List<Ephemeral>>

    suspend fun get(serverId: String, ephId: String): Ephemeral?

    suspend fun create(ephemeral: Ephemeral)

    /** The conversation so far, oldest first, as the `final` events returned it. */
    suspend fun history(serverId: String, ephId: String): List<Message>

    /** Keeps what a `final` returned: its new messages after the history, its state and title. */
    suspend fun appendTurn(
        serverId: String,
        ephId: String,
        messages: List<Message>,
        state: TurnState,
        title: String?,
        now: Long,
    )

    /** Keeps the devices chosen in it. */
    suspend fun chooseDevices(serverId: String, ephId: String, deviceIds: List<String>)

    /** Forgets the ephemeral and its whole history. */
    suspend fun delete(serverId: String, ephId: String)
}
