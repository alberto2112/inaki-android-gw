package dev.inaki.app.devicetools

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.AgentToolsAnswer
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.devicetools.AgentToolGrant
import dev.inaki.core.devicetools.DeviceToolCall
import dev.inaki.core.devicetools.DeviceToolJournal
import dev.inaki.core.devicetools.DeviceToolOutcome
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.journal.Journal
import dev.inaki.core.servers.LiveUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/** The calls of one server the device tools use (per-agent-device-tools S3, S11). */
interface DeviceToolsApi {
    suspend fun announce(grants: Map<String, AgentToolGrant>): ApiResult<AgentToolsAnswer>

    /** Empties what a gateway older than per-agent grants kept from an earlier announce (S11). */
    suspend fun clearLegacy(): ApiResult<Unit>

    suspend fun answer(callId: String, outcome: DeviceToolOutcome): ApiResult<Unit>
}

class InakiDeviceToolsApi(private val api: InakiApi) : DeviceToolsApi {
    override suspend fun announce(grants: Map<String, AgentToolGrant>) = api.announceAgentTools(grants)

    override suspend fun clearLegacy() = api.clearLegacyDeviceTools()

    override suspend fun answer(callId: String, outcome: DeviceToolOutcome) = api.answerDeviceToolCall(callId, outcome)
}

/**
 * Makes this device a tool provider for every paired server (S1-S3, S10). Follows the live
 * updates: each connect, each grant change and each change of a server's agents announces what
 * each agent of that server was granted (per-agent-device-tools S15); each `device.tool_call` is
 * run, journaled and answered. Calls run independently, so a slow SMS confirmation never holds
 * back another call or another server.
 *
 * A server older than per-agent grants (404 or 405 on the announce) gets its old flat set
 * emptied once per connect and is listed in [outdated] (S11). When a server's agent list
 * changes, the grants of the agents it no longer lists are forgotten (S10).
 *
 * It only observes [updates]: starting and stopping the streams is [StreamHost]'s decision.
 */
class DeviceToolsRuntime(
    private val updates: Flow<LiveUpdate>,
    private val grants: Flow<Map<AgentKey, AgentToolGrant>>,
    /** The agents each paired server last listed for this user. */
    private val agents: Flow<Map<String, Set<String>>>,
    private val prune: suspend (serverId: String, keep: Set<String>) -> Unit,
    private val apiFor: suspend (serverId: String) -> DeviceToolsApi?,
    private val serverName: suspend (serverId: String) -> String?,
    private val dispatch: suspend (serverId: String, DeviceToolCall) -> DeviceToolOutcome,
    private val journal: Journal,
    private val clock: () -> Instant,
    private val log: (message: String, cause: Throwable?) -> Unit = { _, _ -> },
) {
    private val connected = ConcurrentHashMap.newKeySet<String>()
    private val announcing = ConcurrentHashMap<String, Mutex>()

    /** Servers connected this session whose last connect found them older than per-agent grants. */
    private val legacyCleared = ConcurrentHashMap.newKeySet<String>()
    private val _outdated = MutableStateFlow<Set<String>>(emptySet())

    /** Servers that need an update before this phone can offer them its tools (S11). */
    val outdated: StateFlow<Set<String>> = _outdated

    suspend fun run() = coroutineScope {
        launch {
            agents.distinctUntilChanged().collect { lists ->
                lists.forEach { (serverId, keep) -> forget(serverId, keep) }
            }
        }
        launch {
            var last = emptyMap<String, Map<String, AgentToolGrant>>()
            combine(grants, agents) { all, lists -> body(all, lists) }.distinctUntilChanged().collect { bodies ->
                // Only the servers whose own announce changed: a grant of one agent says nothing new to another server.
                val changed = (bodies.keys + last.keys).filter { bodies[it] != last[it] }
                last = bodies
                changed.filter { it in connected }.forEach { id -> launch { announce(id) } }
            }
        }
        updates.collect { (serverId, update) ->
            when (update) {
                StreamUpdate.Connected -> {
                    connected += serverId
                    legacyCleared -= serverId
                    launch { announce(serverId) }
                }
                is StreamUpdate.Disconnected, is StreamUpdate.Unauthorized -> connected -= serverId
                is StreamUpdate.Event -> (update.event as? ServerEvent.DeviceToolCallRequested)?.let {
                    launch { handle(serverId, it.call) }
                }
            }
        }
    }

    private suspend fun forget(serverId: String, keep: Set<String>) {
        try {
            prune(serverId, keep)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log("prune of $serverId failed", error)
        }
    }

    /**
     * Reads the grants at send time, one announce at a time per server, so the last PUT is the
     * newest state. Only agents the server lists, with at least one tool on, are sent.
     */
    private suspend fun announce(serverId: String) {
        announcing.getOrPut(serverId) { Mutex() }.withLock {
            try {
                val api = apiFor(serverId) ?: return
                val body = body(grants.first(), agents.first())[serverId].orEmpty()
                when (val result = api.announce(body)) {
                    is ApiResult.Ok -> _outdated.update { it - serverId }
                    is ApiResult.HttpError -> if (result.status == 404 || result.status == 405) {
                        _outdated.update { it + serverId }
                        // Once per connect: an older gateway keeps its last flat set across disconnects.
                        if (legacyCleared.add(serverId)) {
                            val cleared = api.clearLegacy()
                            if (cleared !is ApiResult.Ok) {
                                legacyCleared -= serverId
                                log("legacy clear of $serverId failed: $cleared", null)
                            }
                        }
                    } else {
                        log("announce to $serverId failed: $result", null)
                    }
                    else -> log("announce to $serverId failed: $result", null)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                log("announce to $serverId failed", error)
            }
        }
    }

    private suspend fun handle(serverId: String, call: DeviceToolCall) {
        val outcome = try {
            dispatch(serverId, call)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log("call ${call.callId} (${call.tool}) crashed", error)
            // Answered at once so the server does not wait out its timeout; only the class name leaves the device.
            DeviceToolOutcome.Error(INTERNAL_ERROR, error::class.java.simpleName)
        }
        record(serverId, call, outcome)
        try {
            val result = apiFor(serverId)?.answer(call.callId, outcome)
            // 404 (expired) and 409 (already answered) mean the server stopped waiting: nothing to redo.
            if (result != null && result !is ApiResult.Ok) log("answer to ${call.callId} refused: $result", null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log("answer to ${call.callId} failed", error)
        }
    }

    private suspend fun record(serverId: String, call: DeviceToolCall, outcome: DeviceToolOutcome) {
        try {
            journal.record(DeviceToolJournal.entry(call, outcome, serverName(serverId) ?: serverId, clock()))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log("journal write of ${call.callId} failed", error)
        }
    }

    private companion object {
        const val INTERNAL_ERROR = "internal_error"

        /** What each server is to be told: its listed agents that have at least one tool on. */
        fun body(all: Map<AgentKey, AgentToolGrant>, lists: Map<String, Set<String>>): Map<String, Map<String, AgentToolGrant>> =
            all.entries
                .filter { (key, grant) -> grant.tools.isNotEmpty() && key.agentId in lists[key.serverId].orEmpty() }
                // Only what travels: the SMS flags stay on the phone, so changing them announces nothing.
                .groupBy({ it.key.serverId }, { it.key.agentId to AgentToolGrant(it.value.tools, sharedWithOperators = it.value.sharedWithOperators) })
                .mapValues { (_, rows) -> rows.toMap() }
    }
}
