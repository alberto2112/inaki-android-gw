package dev.inaki.core.servers

import dev.inaki.core.api.Agent
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.Me
import dev.inaki.core.api.AvatarDownload
import dev.inaki.core.api.ServerAddress
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.ephemeral.EphemeralTurns
import dev.inaki.core.events.EventStream
import dev.inaki.core.tls.Fingerprint
import dev.inaki.core.tls.PairingCode
import dev.inaki.core.tls.Probe
import dev.inaki.core.tls.Tls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.IOException
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/** Use cases for the servers the user loads by hand (D-24, diseño §13.1). */
class ServerManager(
    private val repository: ServerRepository,
    private val vault: TokenVault,
    client: OkHttpClient,
    /** Device copy of the agents' avatars, kept in step with `GET /v1/me`; null skips avatars. */
    private val avatars: AgentAvatarStore? = null,
    private val newId: () -> String,
) {
    /** Every connection this manager makes refuses redirects (see [Tls.noRedirects]). */
    private val client: OkHttpClient = Tls.noRedirects(client)

    /** One pinned client per key, so its connections are pooled and reused. */
    private val pinnedClients = ConcurrentHashMap<Fingerprint, OkHttpClient>()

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
     * Redeems a registration token, pasted or scanned (the QR may carry the server's key pin,
     * S15), and keeps the device token in the [vault], apart from the server row.
     *
     * The server's TLS is looked at first, sending nothing. A CA-valid server pairs over plain
     * TLS. Any other server needs its key confirmed: by the QR's pin, or by [confirmed] after
     * [ServerError.ConfirmFingerprint] showed it to the person. The token is then sent only
     * over a connection pinned to that key, and the pin is kept for every later connection.
     *
     * Nothing is stored when the server refuses, or when it was removed during the call.
     * Pairing as a different user drops what the previous user had cached here.
     *
     * Pairing again leaves the device this app was before without use: it is unlinked there, as
     * the user it belonged to. Only that one, by the id and the token kept from that pairing.
     */
    suspend fun pair(
        id: String,
        registrationToken: String,
        deviceName: String,
        confirmed: Fingerprint? = null,
    ): ServerResult<Server> {
        val server = repository.get(id) ?: return ServerResult.Err(ServerError.NotFound)
        if (registrationToken.isBlank()) return ServerResult.Err(ServerError.BlankToken)
        val code = PairingCode.parse(registrationToken) ?: return ServerResult.Err(ServerError.InvalidCode)
        val baseUrl = ServerAddress.baseUrl(server.url, server.port)
            ?: return ServerResult.Err(ServerError.InvalidAddress)
        val pin = when (val probe = Tls.probe(client, baseUrl)) {
            Probe.CaTrusted -> null
            is Probe.SelfSigned -> {
                val expected = code.pin ?: confirmed
                    ?: return ServerResult.Err(ServerError.ConfirmFingerprint(probe.fingerprint))
                if (expected != probe.fingerprint) return ServerResult.Err(ServerError.CertificateMismatch)
                expected
            }
            is Probe.Unreachable -> return ServerResult.Err(ServerError.Api(probe.error))
        }
        val api = InakiApi(baseUrl, clientFor(pin), token = { null })
        var previous: Pair<String, String?>? = null
        return when (val result = api.pair(code.token, deviceName.trim().ifEmpty { "Android" })) {
            is ApiResult.Ok -> locked(id) {
                // Re-read: the row may have been edited or removed while the call was out.
                val current = repository.get(id) ?: return@locked ServerResult.Err(ServerError.NotFound)
                val pairing = ServerPairing(result.value.deviceId, result.value.user, pin?.pin)
                previous = current.pairing?.deviceId?.takeIf { it != pairing.deviceId }?.let { it to vault.get(id) }
                vault.put(id, result.value.deviceToken)
                val previousUser = current.pairing?.user?.id
                if (previousUser != null && previousUser != pairing.user.id) repository.clearAccountData(id)
                val paired = current.copy(pairing = pairing)
                // A new device starts its event stream from scratch: cleared before the new
                // pairing is visible, so a stream restarted by it never sees the old seq.
                repository.setLastEventId(id, null)
                repository.update(paired)
                repository.replaceAgents(id, result.value.agents)
                ServerResult.Ok(paired)
            }.also { paired ->
                val (deviceId, token) = previous ?: return@also
                if (paired is ServerResult.Ok) withContext(NonCancellable) { unlink(paired.value, deviceId, token) }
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
                applyMe(id, api, result.value)
                ServerResult.Ok(result.value.agents)
            }
            is ApiResult.HttpError -> ServerResult.Err(ServerError.Api(result))
            is ApiResult.NetworkError -> ServerResult.Err(ServerError.Api(result))
        }
    }

    /** What each server said it can do, by the address that said it: another address may be another version. */
    private val capabilities = MutableStateFlow<Map<Triple<String, String, Int?>, Set<String>>>(emptyMap())

    private fun Server.where() = Triple(id, url, port)

    /** The version each server announced, by address like [capabilities]. */
    private val announced = MutableStateFlow<Map<Triple<String, String, Int?>, String>>(emptyMap())

    /** Tells the version of a server, as its last `GET /v1/me` said; null if it said none yet. */
    fun versions(): Flow<(Server) -> String?> = announced.map { known -> { server: Server -> known[server.where()] } }

    /** Tells whether a server said it has a capability of [Me.capabilities]; false while it is not known. */
    fun having(capability: String): Flow<(Server) -> Boolean> =
        capabilities.map { known -> { server: Server -> capability in known[server.where()].orEmpty() } }

    /**
     * Whether [server] has a capability of [Me.capabilities]. Known from its last `GET /v1/me`;
     * asked now if there was none since the app started.
     */
    suspend fun can(server: Server, api: InakiApi, capability: String): ApiResult<Boolean> {
        val known = capabilities.value[server.where()] ?: when (val me = api.me()) {
            is ApiResult.Ok -> me.value.capabilities.toSet().also { said -> capabilities.update { it + (server.where() to said) } }
            is ApiResult.HttpError -> return me
            is ApiResult.NetworkError -> return me
        }
        return ApiResult.Ok(capability in known)
    }

    /**
     * Stores what a `GET /v1/me` answer says: the agents, the avatars (see [syncAvatars]) and who this
     * user is. The role is kept on the pairing because the avatar editor depends on it and must not
     * wait for the network to know it; the same user changing role (promoted to operator) is picked up
     * here, a different user is not (that is a new pairing, not a refresh).
     */
    suspend fun applyMe(serverId: String, api: InakiApi, me: Me) {
        repository.get(serverId)?.let { server ->
            capabilities.update { it + (server.where() to me.capabilities.toSet()) }
            announced.update { known ->
                me.version?.let { known + (server.where() to it) } ?: (known - server.where())
            }
        }
        repository.replaceAgents(serverId, me.agents)
        locked(serverId) {
            val current = repository.get(serverId)
            val pairing = current?.pairing
            if (current != null && pairing != null && pairing.user.id == me.user.id && pairing.user != me.user) {
                repository.update(current.copy(pairing = pairing.copy(user = me.user)))
            }
        }
        syncAvatars(serverId, api, me.agents)
    }

    /**
     * Sets the agent's avatar on the server ([bytes], an image the server can decode) or removes it
     * ([bytes] null), then re-syncs so the device copy follows: the server is the source of truth,
     * nothing is cached ahead of its answer. Operators only; the server's `403`/`400`/`413` come back
     * as [ServerError.Api] (see [dev.inaki.core.api.AvatarProblem]).
     */
    suspend fun changeAgentAvatar(serverId: String, agentId: String, bytes: ByteArray?, mime: String = "image/jpeg"): ServerResult<Unit> {
        val server = repository.get(serverId) ?: return ServerResult.Err(ServerError.NotFound)
        val api = api(server) ?: return ServerResult.Err(ServerError.NotPaired)
        val changed: ApiResult<Unit> =
            if (bytes == null) api.deleteAgentAvatar(agentId)
            else when (val put = api.uploadAgentAvatar(agentId, bytes, mime)) {
                is ApiResult.Ok -> ApiResult.Ok(Unit)
                is ApiResult.HttpError -> put
                is ApiResult.NetworkError -> put
            }
        return when (changed) {
            is ApiResult.Ok -> {
                // The change is on the server; a failed re-sync only delays the repaint to the next refresh.
                refreshAgents(serverId)
                ServerResult.Ok(Unit)
            }
            is ApiResult.HttpError -> ServerResult.Err(ServerError.Api(changed))
            is ApiResult.NetworkError -> ServerResult.Err(ServerError.Api(changed))
        }
    }

    /**
     * Brings the avatar files in line with the versions `me()` announced: a different version is
     * downloaded (conditionally, with what is kept as `If-None-Match`), none deletes the file, and
     * agents that are gone lose theirs. A failed download is logged and the old file stays; it never
     * fails the refresh.
     */
    private suspend fun syncAvatars(serverId: String, api: InakiApi, agents: List<Agent>) {
        val store = avatars ?: return
        withContext(Dispatchers.IO) {
            try {
                store.retain(serverId, agents.map { it.id }.toSet())
                for (agent in agents) {
                    val key = AgentKey(serverId, agent.id)
                    val announced = agent.avatar
                    if (announced == null) {
                        store.delete(key)
                        continue
                    }
                    val kept = store.version(key)
                    if (kept == announced) continue
                    val scratch = store.scratch(key)
                    try {
                        when (val got = api.downloadAgentAvatarTo(agent.id, scratch, kept)) {
                            is ApiResult.Ok -> when (val download = got.value) {
                                is AvatarDownload.Fresh -> store.keep(key, download.version, scratch)
                                AvatarDownload.NotModified -> Unit
                                null -> store.delete(key) // the server has none after all
                            }
                            is ApiResult.HttpError ->
                                log.warning("Avatar of ${agent.id}: HTTP ${got.status} ${got.error}")
                            is ApiResult.NetworkError ->
                                log.warning("Avatar of ${agent.id}: ${got.cause.javaClass.simpleName}")
                        }
                    } catch (e: IOException) {
                        log.warning("Avatar of ${agent.id}: ${e.javaClass.simpleName}")
                    } catch (e: IllegalStateException) { // store.keep could not rename the file
                        log.warning("Avatar of ${agent.id}: ${e.javaClass.simpleName}")
                    } finally {
                        scratch.delete()
                    }
                }
            } catch (e: IOException) {
                log.warning("Avatars of $serverId: ${e.javaClass.simpleName}")
            }
        }
    }

    /**
     * Forgets the server on this device, its token and every local trace (diseño §13.1), and then
     * unlinks this device there (remove-devices S5). A server that cannot be told, or too old to
     * know how, keeps it in its list, where the person can remove it. Leaving the screen does not
     * stop it halfway.
     */
    suspend fun remove(id: String) = withContext(NonCancellable) {
        val server = repository.get(id)
        val token = vault.get(id)
        locked(id) {
            avatars?.deleteServer(id)
            vault.remove(id)
            repository.delete(id)
        }
        val deviceId = server?.pairing?.deviceId ?: return@withContext
        unlink(server, deviceId, token)
    }

    /** Tells [server] that this app is no longer [deviceId], with the [token] it had. */
    private suspend fun unlink(server: Server, deviceId: String, token: String?) {
        val baseUrl = ServerAddress.baseUrl(server.url, server.port) ?: return
        val told = InakiApi(baseUrl, farewellClient(server)) { token }.removeDevice(deviceId)
        if (told !is ApiResult.Ok) log.info("The server could not be told that this app left a device of its own.")
    }

    /** The client behind the last call of a device: the person is waiting, so not for long. */
    internal fun farewellClient(server: Server): OkHttpClient =
        httpClient(server).newBuilder().callTimeout(FAREWELL_TIMEOUT).build()

    /** Client for a paired server, authenticated with its own device token. */
    fun api(server: Server): InakiApi? {
        val pairing = server.pairing ?: return null
        val baseUrl = ServerAddress.baseUrl(server.url, server.port) ?: return null
        return InakiApi(baseUrl, httpClient(server)) { vault.get(server.id) }
    }

    /**
     * The server's event stream (`GET /v1/events`), on its own client. Its read timeout is
     * raised above the server's 20 s heartbeat, so a quiet stream is not taken for a dead one.
     */
    fun events(server: Server): EventStream? {
        server.pairing ?: return null
        val baseUrl = ServerAddress.baseUrl(server.url, server.port) ?: return null
        val client = httpClient(server).newBuilder().readTimeout(STREAM_READ_TIMEOUT).build()
        return EventStream(baseUrl, client, token = { vault.get(server.id) })
    }

    /**
     * Ephemeral turns against the server, on its own client. The turn's stream has no
     * heartbeat and a model can think for a while, so it waits longer between events.
     */
    fun ephemeral(server: Server): EphemeralTurns? {
        server.pairing ?: return null
        val baseUrl = ServerAddress.baseUrl(server.url, server.port) ?: return null
        val client = httpClient(server).newBuilder().readTimeout(TURN_READ_TIMEOUT).build()
        return EphemeralTurns(baseUrl, client) { vault.get(server.id) }
    }

    /**
     * Client for slash commands that do their work inside the request, such as
     * `/backup export`: the server can hold the answer about a minute while it makes the copy.
     */
    fun commands(server: Server): InakiApi? {
        server.pairing ?: return null
        val baseUrl = ServerAddress.baseUrl(server.url, server.port) ?: return null
        return InakiApi(baseUrl, commandClient(server)) { vault.get(server.id) }
    }

    /** The client behind [commands]: the server's own, waiting [COMMAND_READ_TIMEOUT] for the answer. */
    internal fun commandClient(server: Server): OkHttpClient =
        httpClient(server).newBuilder().readTimeout(COMMAND_READ_TIMEOUT).build()

    /**
     * The HTTP client every connection to [server] must use (API, event stream, ephemeral
     * turns): pinned to its key when it was paired with one. A stored pin that no longer
     * parses trusts nothing, rather than falling back to plain CA trust.
     */
    fun httpClient(server: Server): OkHttpClient {
        val stored = server.pairing?.certPin ?: return client
        return clientFor(Fingerprint.fromPin(stored) ?: UNUSABLE_PIN)
    }

    private fun clientFor(pin: Fingerprint?): OkHttpClient =
        if (pin == null) client else pinnedClients.getOrPut(pin) { Tls.pinned(client, pin) }

    private fun validated(id: String, alias: String, url: String, port: Int?, pairing: ServerPairing?): Server? {
        val cleanAlias = alias.trim()
        val cleanUrl = url.trim()
        if (cleanAlias.isEmpty() || ServerAddress.baseUrl(cleanUrl, port) == null) return null
        return Server(id, cleanAlias, cleanUrl, port, pairing)
    }

    private fun invalid(alias: String): ServerResult.Err =
        ServerResult.Err(if (alias.isBlank()) ServerError.BlankAlias else ServerError.InvalidAddress)

    private val log = java.util.logging.Logger.getLogger(ServerManager::class.java.name)

    private companion object {
        /** All zeros: no real key hashes to it, so a corrupt stored pin connects to nothing. */
        val UNUSABLE_PIN: Fingerprint = Fingerprint.fromPin("A".repeat(43))!!

        val FAREWELL_TIMEOUT: Duration = Duration.ofSeconds(5)
        val STREAM_READ_TIMEOUT: Duration = Duration.ofSeconds(60)
        val TURN_READ_TIMEOUT: Duration = Duration.ofMinutes(10)

        /** Above the server's one-minute wait for a backup, with room for the copy into its store. */
        val COMMAND_READ_TIMEOUT: Duration = Duration.ofMinutes(3)
    }
}
