package dev.inaki.core.servers

import dev.inaki.core.api.Agent
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.ServerAddress
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

/** Use cases for the servers the user loads by hand (D-24, diseño §13.1). */
class ServerManager(
    private val repository: ServerRepository,
    private val vault: TokenVault,
    private val client: OkHttpClient,
    private val newId: () -> String,
) {
    /** Serialises the writes on one server, so edit, pair and remove never interleave. */
    private val locks = ConcurrentHashMap<String, Mutex>()

    private suspend fun <T> locked(id: String, block: suspend () -> T): T =
        locks.getOrPut(id) { Mutex() }.withLock { block() }

    suspend fun add(alias: String, url: String, port: Int?): ServerResult<Server> {
        val server = validated(newId(), alias, url, port, pairing = null) ?: return invalid(alias)
        repository.insert(server)
        return ServerResult.Ok(server)
    }

    /** Changes alias, URL or port. The pairing and the device token stay: the token still works. */
    suspend fun edit(id: String, alias: String, url: String, port: Int?): ServerResult<Server> = locked(id) {
        val current = repository.get(id) ?: return@locked ServerResult.Err(ServerError.NotFound)
        val server = validated(id, alias, url, port, current.pairing) ?: return@locked invalid(alias)
        repository.update(server)
        ServerResult.Ok(server)
    }

    /**
     * Redeems a registration token (pasted or read from the QR, which carries only the token)
     * and keeps the device token in the [vault], apart from the server row. Nothing is
     * stored when the server refuses it, or when the server was removed during the call.
     * Pairing as a different user drops what the previous user had cached here.
     */
    suspend fun pair(id: String, registrationToken: String, deviceName: String): ServerResult<Server> {
        val server = repository.get(id) ?: return ServerResult.Err(ServerError.NotFound)
        val token = registrationToken.trim()
        if (token.isEmpty()) return ServerResult.Err(ServerError.BlankToken)
        val api = apiFor(server) { null } ?: return ServerResult.Err(ServerError.InvalidAddress)
        return when (val result = api.pair(token, deviceName.trim().ifEmpty { "Android" })) {
            is ApiResult.Ok -> locked(id) {
                // Re-read: the row may have been edited or removed while the call was out.
                val current = repository.get(id) ?: return@locked ServerResult.Err(ServerError.NotFound)
                val pairing = ServerPairing(result.value.deviceId, result.value.user)
                vault.put(id, result.value.deviceToken)
                val previousUser = current.pairing?.user?.id
                if (previousUser != null && previousUser != pairing.user.id) repository.clearAccountData(id)
                val paired = current.copy(pairing = pairing)
                repository.update(paired)
                repository.replaceAgents(id, result.value.agents)
                // A new device starts its event stream from scratch.
                repository.setLastEventId(id, null)
                ServerResult.Ok(paired)
            }
            is ApiResult.HttpError -> ServerResult.Err(ServerError.Api(result))
            is ApiResult.NetworkError -> ServerResult.Err(ServerError.Api(result))
        }
    }

    /** Reloads the agents this user can reach on the server (`GET /v1/me`). */
    suspend fun refreshAgents(id: String): ServerResult<List<Agent>> {
        val server = repository.get(id) ?: return ServerResult.Err(ServerError.NotFound)
        val api = api(server) ?: return ServerResult.Err(ServerError.NotPaired)
        return when (val result = api.me()) {
            is ApiResult.Ok -> {
                repository.replaceAgents(id, result.value.agents)
                ServerResult.Ok(result.value.agents)
            }
            is ApiResult.HttpError -> ServerResult.Err(ServerError.Api(result))
            is ApiResult.NetworkError -> ServerResult.Err(ServerError.Api(result))
        }
    }

    /** Forgets the server on this device: its token and every local trace (diseño §13.1). */
    suspend fun remove(id: String) = locked(id) {
        vault.remove(id)
        repository.delete(id)
    }

    /** Client for a paired server, authenticated with its own device token. */
    fun api(server: Server): InakiApi? =
        if (server.pairing == null) null else apiFor(server) { vault.get(server.id) }

    private fun apiFor(server: Server, token: suspend () -> String?): InakiApi? =
        ServerAddress.baseUrl(server.url, server.port)?.let { InakiApi(it, client, token) }

    private fun validated(id: String, alias: String, url: String, port: Int?, pairing: ServerPairing?): Server? {
        val cleanAlias = alias.trim()
        val cleanUrl = url.trim()
        if (cleanAlias.isEmpty() || ServerAddress.baseUrl(cleanUrl, port) == null) return null
        return Server(id, cleanAlias, cleanUrl, port, pairing)
    }

    private fun invalid(alias: String): ServerResult.Err =
        ServerResult.Err(if (alias.isBlank()) ServerError.BlankAlias else ServerError.InvalidAddress)
}
