package dev.inaki.app.ui.chat

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Me
import dev.inaki.core.api.UserDevice
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Where a chat finds the user's devices, and keeps the ones chosen in it (client-declared-tools S5). */
interface ChatDevicesSource {
    /** The user's devices with what each grants this chat's agent: none on a server that does not tell them, null when it cannot be asked now. */
    suspend fun devices(): List<UserDevice>? = emptyList()

    /** The ids chosen in this chat, or null when they cannot be known now. */
    suspend fun chosenDevices(): Set<String>? = emptySet()

    /** Replaces them: the ones kept, or null when they could not be. */
    suspend fun chooseDevices(ids: Set<String>): Set<String>? = ids
}

/**
 * The devices of a chat. The one it is written from is always in use; [chosen] adds others. Choosing
 * grants nothing: each device gives the agent only what is turned on in it.
 */
data class ChatDevices(val all: List<UserDevice> = emptyList(), val chosen: Set<String> = emptySet()) {
    val others: List<UserDevice> get() = all.filterNot { it.current }

    /** The user's own, besides this one. */
    val own: List<UserDevice> get() = others.filter { it.owner == null }

    /** What other operators share with the agent of this chat (share-devices S1). */
    val shared: List<UserDevice> get() = others.filter { it.owner != null }

    /** The others in use. One that gives the agent nothing any more is not. */
    val using: List<UserDevice> get() = others.filter { it.id in chosen && it.tools.isNotEmpty() }

    /** One that gives nothing can only be taken out. */
    fun canChange(device: UserDevice): Boolean = !device.current && (device.tools.isNotEmpty() || device.id in chosen)
}

/** Its system as people call it; null when it never said it. */
val UserDevice.system: String?
    get() = when (platform) {
        "android" -> "Android"
        "macos" -> "macOS"
        "ios" -> "iOS"
        else -> platform?.replaceFirstChar(Char::uppercase)
    }

/**
 * Chooses the devices of one chat. What is ticked shows at once; it is sent one change after another
 * and, when it cannot be kept, goes back to what was.
 */
internal class DeviceChoice(
    private val source: ChatDevicesSource,
    private val scope: CoroutineScope,
    private val onFailed: () -> Unit,
) {
    private data class Known(
        val all: List<UserDevice> = emptyList(),
        /** The choice as it is kept; null until it is known. */
        val kept: Set<String>? = null,
        /** Ticked (true) or not since, and still to be kept. */
        val changes: Map<String, Boolean> = emptyMap(),
    ) {
        val chosen: Set<String> get() = kept.orEmpty() + changes.filterValues { it }.keys - changes.filterValues { !it }.keys
    }

    private val known = MutableStateFlow(Known())
    private val keeping = Mutex()

    val devices: Flow<ChatDevices> = known.map { ChatDevices(it.all, it.chosen) }

    val chosen: Set<String> get() = known.value.chosen

    /** What was chosen in an earlier visit, when it is on this device. */
    fun restore(ids: Set<String>) = known.update { it.copy(kept = ids) }

    /** Asks again: a device came or went, or something was turned on in it. */
    fun refresh() {
        scope.launch {
            val all = source.devices() ?: return@launch
            known.update { it.copy(all = all) }
            if (all.all { it.current }) return@launch
            keeping.withLock {
                val kept = source.chosenDevices() ?: return@withLock
                known.update { it.copy(kept = kept) }
            }
        }
    }

    fun choose(id: String, use: Boolean) {
        known.update { it.copy(changes = it.changes + (id to use)) }
        scope.launch {
            keeping.withLock {
                val sent = known.value.changes.ifEmpty { return@withLock }
                // Leaving the chat right after does not lose it.
                val kept = withContext(NonCancellable) { keep() }
                known.update { now -> now.copy(kept = kept ?: now.kept, changes = now.changes.filterNot { (id, use) -> sent[id] == use }) }
                if (kept == null) onFailed()
            }
        }
    }

    private suspend fun keep(): Set<String>? {
        // Not known yet: sending only what was ticked here would drop the rest.
        if (known.value.kept == null) {
            val kept = source.chosenDevices() ?: return null
            known.update { it.copy(kept = kept) }
        }
        return source.chooseDevices(known.value.chosen)
    }
}

/** [ChatDevicesSource.devices] of [server], for [agentId]. */
internal suspend fun ServerManager.devicesOf(server: Server?, agentId: String): List<UserDevice>? {
    val api = server?.let(::api) ?: return null
    return when (val can = can(server, api, Me.DEVICE_TOOLSETS)) {
        is ApiResult.Ok -> if (can.value) (api.devices(agentId) as? ApiResult.Ok)?.value else emptyList()
        else -> null
    }
}
