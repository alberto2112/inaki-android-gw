package dev.inaki.app.devicetools

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.InakiApi
import dev.inaki.core.devicetools.DeviceTool
import dev.inaki.core.devicetools.DeviceToolCall
import dev.inaki.core.devicetools.DeviceToolJournal
import dev.inaki.core.devicetools.DeviceToolOutcome
import dev.inaki.core.devicetools.DeviceToolSettings
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.journal.Journal
import dev.inaki.core.servers.LiveUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/** The two calls of one server the device tools use (S1, S3). */
interface DeviceToolsApi {
    suspend fun announce(tools: Set<DeviceTool>, sharedWithOperators: Boolean): ApiResult<Set<String>>

    suspend fun answer(callId: String, outcome: DeviceToolOutcome): ApiResult<Unit>
}

class InakiDeviceToolsApi(private val api: InakiApi) : DeviceToolsApi {
    override suspend fun announce(tools: Set<DeviceTool>, sharedWithOperators: Boolean) =
        api.announceDeviceTools(tools, sharedWithOperators)

    override suspend fun answer(callId: String, outcome: DeviceToolOutcome) = api.answerDeviceToolCall(callId, outcome)
}

/**
 * Makes this device a tool provider for every paired server (S1-S3, S10). Follows the live
 * updates: each connect, and each switch change while connected, announces the full enabled
 * set; each `device.tool_call` is run, journaled and answered. Calls run independently, so a
 * slow SMS confirmation never holds back another call or another server.
 *
 * It only observes [updates]: starting and stopping the streams is [StreamHost]'s decision.
 */
class DeviceToolsRuntime(
    private val updates: Flow<LiveUpdate>,
    private val settings: Flow<DeviceToolSettings>,
    private val apiFor: suspend (serverId: String) -> DeviceToolsApi?,
    private val serverName: suspend (serverId: String) -> String?,
    private val dispatch: suspend (DeviceToolCall) -> DeviceToolOutcome,
    private val journal: Journal,
    private val clock: () -> Instant,
    private val log: (message: String, cause: Throwable?) -> Unit = { _, _ -> },
) {
    private val connected = ConcurrentHashMap.newKeySet<String>()
    private val announcing = ConcurrentHashMap<String, Mutex>()

    suspend fun run() = coroutineScope {
        launch {
            settings.map { it.enabledTools() to it.shareWithOperators }.distinctUntilChanged().collect {
                connected.toList().forEach { id -> launch { announce(id) } }
            }
        }
        updates.collect { (serverId, update) ->
            when (update) {
                StreamUpdate.Connected -> {
                    connected += serverId
                    launch { announce(serverId) }
                }
                is StreamUpdate.Disconnected, is StreamUpdate.Unauthorized -> connected -= serverId
                is StreamUpdate.Event -> (update.event as? ServerEvent.DeviceToolCallRequested)?.let {
                    launch { handle(serverId, it.call) }
                }
            }
        }
    }

    /** Reads the switches at send time, one announce at a time per server, so the last PUT is the newest state. */
    private suspend fun announce(serverId: String) {
        announcing.getOrPut(serverId) { Mutex() }.withLock {
            try {
                val api = apiFor(serverId) ?: return
                val current = settings.first()
                val result = api.announce(current.enabledTools(), current.shareWithOperators)
                if (result !is ApiResult.Ok) log("announce to $serverId failed: $result", null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                log("announce to $serverId failed", error)
            }
        }
    }

    private suspend fun handle(serverId: String, call: DeviceToolCall) {
        val outcome = try {
            dispatch(call)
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
    }
}
