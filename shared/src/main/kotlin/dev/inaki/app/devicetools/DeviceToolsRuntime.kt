package dev.inaki.app.devicetools

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.AgentToolsAnswer
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.devicetools.AgentToolGrant
import dev.inaki.core.devicetools.DeviceTool
import dev.inaki.core.devicetools.DeviceToolCall
import dev.inaki.core.devicetools.DeviceToolErrors
import dev.inaki.core.devicetools.DeviceToolJournal
import dev.inaki.core.devicetools.DeviceToolOutcome
import dev.inaki.core.devicetools.DeviceToolset
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.journal.Journal
import dev.inaki.core.servers.LiveUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/** The calls of one server the device tools use (client-declared-tools S1, S2). */
interface DeviceToolsApi {
    /** Says how this device is called, the tools it has and what it grants each agent. */
    suspend fun announce(name: String, grants: Map<String, AgentToolGrant>): ApiResult<AgentToolsAnswer>

    /** Empties what a gateway older than declared tools kept from an earlier announce (S11). */
    suspend fun clearLegacy(): ApiResult<Unit>

    suspend fun answer(callId: String, outcome: DeviceToolOutcome): ApiResult<Unit>
}

/** [toolset] is what this device declares to every server. */
class InakiDeviceToolsApi(private val api: InakiApi, private val toolset: DeviceToolset) : DeviceToolsApi {
    override suspend fun announce(name: String, grants: Map<String, AgentToolGrant>) = api.announceToolset(toolset, name, grants)

    override suspend fun clearLegacy() = api.clearLegacyDeviceTools()

    override suspend fun answer(callId: String, outcome: DeviceToolOutcome) = api.answerDeviceToolCall(callId, outcome)
}

/**
 * Makes this device a tool provider for every paired server (S1-S3, S10). Follows the live
 * updates: each connect, each new name, each grant change and each change of a server's agents announces what
 * each agent of that server was granted (per-agent-device-tools S15); each `device.tool_call` is
 * run, journaled and answered. Calls run independently, so a slow SMS confirmation never holds
 * back another call or another server.
 *
 * A server older than declared tools (404 or 405 on the announce) gets what it kept from before
 * emptied once per connect and is listed in [outdated] (S11). When a server's agent list
 * changes, the grants of the agents it no longer lists are forgotten (S10).
 *
 * `device.tool_cancel` ends the call it names, if it still runs (desktop-tools S7).
 *
 * It only observes [updates]: starting and stopping the streams is [StreamHost]'s decision.
 */
class DeviceToolsRuntime(
    private val updates: Flow<LiveUpdate>,
    /** How this device is called. */
    private val name: Flow<String>,
    private val grants: Flow<Map<AgentKey, AgentToolGrant>>,
    /** The agents each paired server last listed for this user. */
    private val agents: Flow<Map<String, Set<String>>>,
    private val prune: suspend (serverId: String, keep: Set<String>) -> Unit,
    private val apiFor: suspend (serverId: String) -> DeviceToolsApi?,
    private val serverName: suspend (serverId: String) -> String?,
    /** Runs the call; says in which folder as soon as it knows, when it is a command. */
    private val dispatch: suspend (serverId: String, DeviceToolCall, onFolder: (String) -> Unit) -> DeviceToolOutcome,
    private val journal: Journal,
    private val clock: () -> Instant,
    private val log: (message: String, cause: Throwable?) -> Unit = { _, _ -> },
) {
    private val connected = ConcurrentHashMap.newKeySet<String>()
    private val announcing = ConcurrentHashMap<String, Mutex>()

    /** Servers connected this session whose last connect found them older than declared tools. */
    private val legacyCleared = ConcurrentHashMap.newKeySet<String>()
    private val _outdated = MutableStateFlow<Set<String>>(emptySet())

    /** Servers that need an update before this device can offer them its tools (S11). */
    val outdated: StateFlow<Set<String>> = _outdated

    private val _unknownTools = MutableStateFlow<Map<String, Set<DeviceTool>>>(emptyMap())

    /** The tools granted here that each server left out of its last answer: it needs an update for them (desktop-tools S10). */
    val unknownTools: StateFlow<Map<String, Set<DeviceTool>>> = _unknownTools

    /** The calls being run, by server and call id. */
    private val running = ConcurrentHashMap<Pair<String, String>, Job>()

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
        launch {
            // The first one goes with each connect.
            name.distinctUntilChanged().drop(1).collect { connected.forEach { id -> launch { announce(id) } } }
        }
        updates.collect { (serverId, update) ->
            when (update) {
                StreamUpdate.Connected -> {
                    connected += serverId
                    legacyCleared -= serverId
                    launch { announce(serverId) }
                }
                is StreamUpdate.Disconnected, is StreamUpdate.Unauthorized -> connected -= serverId
                is StreamUpdate.Event -> when (val event = update.event) {
                    is ServerEvent.DeviceToolCallRequested -> {
                        val key = serverId to event.call.callId
                        // Known before it starts: a cancel that comes right behind finds it.
                        val job = launch(start = CoroutineStart.LAZY) { handle(serverId, event.call) }
                        running[key] = job
                        job.invokeOnCompletion { running.remove(key, job) }
                        job.start()
                    }
                    is ServerEvent.DeviceToolCallCancelled -> running[serverId to event.callId]?.cancel(CalledOff())
                    else -> Unit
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
                when (val result = api.announce(name.first(), body)) {
                    is ApiResult.Ok -> {
                        _outdated.update { it - serverId }
                        val unknown = body.filterKeys { it !in result.value.ignoredAgents }.flatMap { (agent, grant) ->
                            grant.tools.filter { it.wire !in result.value.accepted[agent].orEmpty() }
                        }.toSet()
                        _unknownTools.update { if (unknown.isEmpty()) it - serverId else it + (serverId to unknown) }
                    }
                    is ApiResult.HttpError -> if (result.status == 404 || result.status == 405) {
                        _outdated.update { it + serverId }
                        // Once per connect: an older gateway keeps its last announce across disconnects.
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
        var folder: String? = null
        val outcome = try {
            dispatch(serverId, call) { folder = it }
        } catch (cancelled: CancellationException) {
            // It may have done something already, so it leaves its line too.
            val why = if (cancelled is CalledOff) "the server stopped waiting" else "the app was closed"
            record(serverId, call, DeviceToolOutcome.Error(DeviceToolErrors.CANCELLED, why), folder)
            throw cancelled
        } catch (error: Exception) {
            log("call ${call.callId} (${call.tool}) crashed", error)
            // Answered at once so the server does not wait out its timeout; only the class name leaves the device.
            DeviceToolOutcome.Error(INTERNAL_ERROR, error::class.java.simpleName)
        }
        record(serverId, call, outcome, folder)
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

    /** Also when the call is being cancelled: what was done is written down. */
    private suspend fun record(serverId: String, call: DeviceToolCall, outcome: DeviceToolOutcome, folder: String?) = withContext(NonCancellable) {
        try {
            journal.record(DeviceToolJournal.entry(call, outcome, serverName(serverId) ?: serverId, clock(), folder))
        } catch (error: Exception) {
            log("journal write of ${call.callId} failed", error)
        }
    }

    private class CalledOff : CancellationException("the server called it off")

    private companion object {
        const val INTERNAL_ERROR = "internal_error"

        /** What each server is to be told: its listed agents that have at least one tool on. */
        fun body(all: Map<AgentKey, AgentToolGrant>, lists: Map<String, Set<String>>): Map<String, Map<String, AgentToolGrant>> =
            all.entries
                .filter { (key, grant) -> grant.tools.isNotEmpty() && key.agentId in lists[key.serverId].orEmpty() }
                // Only what travels: the flags of each tool stay here, so changing them announces nothing.
                .groupBy({ it.key.serverId }, { it.key.agentId to AgentToolGrant(it.value.tools, sharedWithOperators = it.value.sharedWithOperators) })
                .mapValues { (_, rows) -> rows.toMap() }
    }
}
