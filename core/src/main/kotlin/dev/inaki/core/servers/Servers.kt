package dev.inaki.core.servers

import dev.inaki.core.api.Agent
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.User
import dev.inaki.core.tls.Fingerprint
import kotlinx.coroutines.flow.Flow

/**
 * A harness the user loaded by hand (D-24, diseño §13.1). [id] is local to this device:
 * session ids from two harnesses are not coordinated, so local data is keyed by it.
 */
data class Server(
    val id: String,
    val alias: String,
    val url: String,
    val port: Int?,
    /** Null until a registration token is redeemed on this server. */
    val pairing: ServerPairing?,
)

/**
 * Who this device is on that server. The device token itself lives in a [TokenVault].
 * [certPin] is the server key this device is pinned to (S15), null for a CA-valid server.
 */
data class ServerPairing(val deviceId: String, val user: User, val certPin: String? = null)

/** Local persistence of servers and their per-server cache. */
interface ServerRepository {
    fun observe(): Flow<List<Server>>
    suspend fun all(): List<Server>
    suspend fun get(id: String): Server?
    suspend fun insert(server: Server)
    suspend fun update(server: Server)

    /** Deletes the server and everything cached for it: agents, sessions, ephemerals. */
    suspend fun delete(id: String)

    /**
     * Drops what belonged to the user this device was paired as: cached sessions and, once
     * they exist, ephemerals. The server row, its agents and its token are untouched.
     */
    suspend fun clearAccountData(serverId: String)

    suspend fun agents(serverId: String): List<Agent>
    suspend fun replaceAgents(serverId: String, agents: List<Agent>)

    /** The `Last-Event-ID` of this server's event stream. */
    suspend fun lastEventId(serverId: String): Long?
    suspend fun setLastEventId(serverId: String, seq: Long?)
}

/** Device tokens, one per server, encrypted at rest (diseño §13.2). */
interface TokenVault {
    suspend fun get(serverId: String): String?
    suspend fun put(serverId: String, token: String)
    suspend fun remove(serverId: String)
}

sealed interface ServerError {
    data object BlankAlias : ServerError
    data object InvalidAddress : ServerError
    data object BlankToken : ServerError

    /** A session title with nothing but spaces: the server refuses it, so it is not sent. */
    data object BlankTitle : ServerError

    /** Session instructions longer than the server takes: refused here, not sent. */
    data object InstructionsTooLong : ServerError

    /** A scanned or pasted code that looks like a QR but is not a valid one. */
    data object InvalidCode : ServerError

    /** The server's key is not the one the QR or the person confirmed: nothing was sent. */
    data object CertificateMismatch : ServerError

    /** The server has its own certificate and the code had no pin: show it, then pair again with it. */
    data class ConfirmFingerprint(val fingerprint: Fingerprint) : ServerError
    data object NotFound : ServerError
    data object NotPaired : ServerError
    data class Api(val cause: ApiResult<Nothing>) : ServerError
}

sealed interface ServerResult<out T> {
    data class Ok<T>(val value: T) : ServerResult<T>
    data class Err(val error: ServerError) : ServerResult<Nothing>
}
