package dev.inaki.core.servers

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.Me
import dev.inaki.core.api.RemoteFolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** What was done to a folder on this device and [serverId] has still to hear; one per folder. */
data class PendingFolder(
    val serverId: String,
    /** The folder's id on that server; a new one brings the id made here. */
    val id: String,
    val action: Action,
    /** Null when it does not change; a [Action.CREATE] always has both. */
    val name: String? = null,
    val position: Int? = null,
    /** A new folder renamed or moved before the server was heard: an earlier try may have reached it. */
    val edited: Boolean = false,
) {
    enum class Action { CREATE, CHANGE, DELETE }
}

/** The folder a session was put in, still to send; one per session. Null [folderId]: in none. */
data class PendingFiling(
    val serverId: String,
    val sessionId: String,
    /** The folder's id on that server. */
    val folderId: String?,
    /** The folder on this device, which stays the same when the server answers with another id. */
    val localFolder: Long?,
)

/** The folders on this device: what waits to be sent, and where what each server says is kept. */
interface FolderCopies {
    suspend fun pendingFolders(serverId: String): List<PendingFolder>

    suspend fun pendingFilings(serverId: String): List<PendingFiling>

    /**
     * The server took [sent] or refused it for good: dropped, unless it changed meanwhile. For a
     * new folder, [created] is the one the server has, perhaps an older one with that name.
     */
    suspend fun settle(sent: PendingFolder, created: RemoteFolder?)

    suspend fun settle(sent: PendingFiling)

    /** Makes [folders] all the server has, with what still waits on top. */
    suspend fun take(serverId: String, folders: List<RemoteFolder>)
}

/**
 * Keeps the folders of this device and those of each server the same (folder-sync). Each run sends
 * what waits and then reads all the folders of the server, one run at a time per server: whatever
 * the order the notices come in, the last reading is the one that stays.
 */
class FolderSync(
    private val servers: ServerRepository,
    private val manager: ServerManager,
    private val copies: FolderCopies,
    private val scope: CoroutineScope,
    private val retryAfterMillis: Long = RETRY_AFTER_MILLIS,
) {
    private class Line {
        val turn = Mutex()
        val asked = AtomicLong()
        val retrying = AtomicBoolean()

        /** The last asking covered by a run that started after it, and how that run ended. */
        var covered = 0L
        var settled = true
    }

    private val lines = ConcurrentHashMap<String, Line>()

    private fun line(serverId: String) = lines.getOrPut(serverId) { Line() }

    /**
     * [sync] without waiting for it, for a change made here or a notice of the server. A failure is
     * tried again a few times; after that, the next refresh or connection does.
     */
    fun ask(serverId: String) {
        scope.launch {
            if (sync(serverId)) return@launch
            val retrying = line(serverId).retrying
            if (!retrying.compareAndSet(false, true)) return@launch
            try {
                repeat(RETRIES) {
                    delay(retryAfterMillis)
                    if (sync(serverId)) return@launch
                }
            } finally {
                retrying.set(false)
            }
        }
    }

    /**
     * Brings the folders of [serverId] in line; false when it is worth trying again later. Askings
     * that wait while a run is under way are all served by the next one.
     */
    suspend fun sync(serverId: String): Boolean {
        val line = line(serverId)
        val ticket = line.asked.incrementAndGet()
        return line.turn.withLock {
            if (line.covered >= ticket) return@withLock line.settled
            val upTo = line.asked.get()
            val settled = try {
                run(serverId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                // The device's database: the folders stay as they were.
                log.warning("Folders of $serverId: ${e.javaClass.simpleName}")
                false
            }
            line.covered = upTo
            line.settled = settled
            settled
        }
    }

    private suspend fun run(serverId: String): Boolean {
        val server = servers.get(serverId) ?: return true
        val api = manager.api(server) ?: return true
        when (val can = manager.can(server, api, Me.FOLDERS)) {
            is ApiResult.Ok -> if (!can.value) return true
            else -> return !SessionDirectory.isTransient(can)
        }
        val sent = send(serverId, api)
        return when (val folders = api.folders()) {
            is ApiResult.Ok -> {
                copies.take(serverId, folders.value)
                sent
            }
            else -> !SessionDirectory.isTransient(folders)
        }
    }

    /**
     * Sends what waits; false if something has to wait more. It stops at the first change the
     * server cannot take now, because the next ones may depend on it. Deletions and renames go
     * before each new folder: they free names, and one just made may already have another.
     */
    private suspend fun send(serverId: String, api: InakiApi): Boolean {
        if (!findMade(serverId, api)) return false
        while (true) {
            for (gone in pending(serverId, PendingFolder.Action.DELETE)) {
                if (waits(api.deleteFolder(gone.id))) return false
                copies.settle(gone, null)
            }
            if (!sendChanges(serverId, api)) return false
            val new = pending(serverId, PendingFolder.Action.CREATE).firstOrNull() ?: break
            val result = api.createFolder(new.id, new.name.orEmpty(), new.position ?: 0)
            if (waits(result)) return false
            copies.settle(new, (result as? ApiResult.Ok)?.value)
        }
        for (filing in copies.pendingFilings(serverId)) {
            if (waits(api.fileSession(filing.sessionId, filing.folderId))) return false
            copies.settle(filing)
        }
        return true
    }

    private suspend fun pending(serverId: String, action: PendingFolder.Action) =
        copies.pendingFolders(serverId).filter { it.action == action }

    /** An earlier try may have made a folder without its answer coming back: it is not new any more. */
    private suspend fun findMade(serverId: String, api: InakiApi): Boolean {
        val new = pending(serverId, PendingFolder.Action.CREATE)
        if (new.isEmpty()) return true
        val there = api.folders()
        if (waits(there)) return false
        val made = (there as? ApiResult.Ok)?.value.orEmpty().associateBy { it.id }
        new.forEach { folder -> made[folder.id]?.let { copies.settle(folder, it) } }
        return true
    }

    private suspend fun sendChanges(serverId: String, api: InakiApi): Boolean {
        var left = pending(serverId, PendingFolder.Action.CHANGE)
        val setAside = mutableSetOf<String>()
        while (left.isNotEmpty()) {
            // A name still in use may be freed by another of these renames.
            val blocked = left.filter { change ->
                val result = api.changeFolder(change.id, change.name, change.position)
                if (waits(result)) return false
                val taken = result is ApiResult.HttpError && result.error == NAME_TAKEN
                if (!taken) copies.settle(change, null)
                taken
            }
            if (blocked.size < left.size) {
                left = blocked
                continue
            }
            val there = api.folders()
            if (waits(there)) return false
            val holders = (there as? ApiResult.Ok)?.value.orEmpty().associate { it.name to it.id }
            val byId = blocked.associateBy { it.id }
            // Of a folder that keeps its name: that name cannot be.
            val refused = blocked.filter { holders[it.name] !in byId }.ifEmpty {
                // They go round, each waiting for the next: one of them lets go of its name meanwhile.
                val one = blocked.fold(blocked.first()) { change, _ -> byId.getValue(holders.getValue(change.name.orEmpty())) }
                if (setAside.add(one.id)) {
                    if (waits(api.changeFolder(one.id, aside(one), null))) return false
                    emptyList()
                } else {
                    listOf(one)
                }
            }
            refused.forEach { copies.settle(it, null) }
            left = blocked - refused.toSet()
        }
        return true
    }

    /** A name nobody has, which a person still knows: another device may see it for a moment. */
    private fun aside(change: PendingFolder) =
        "${change.name.orEmpty().take(SessionDirectory.MAX_TITLE - ASIDE - 3)} (${change.id.take(ASIDE)})"

    /** Only the server's own no to that change drops it; anything else waits. */
    private fun waits(result: ApiResult<*>): Boolean = when (result) {
        is ApiResult.Ok -> false
        is ApiResult.NetworkError -> true
        is ApiResult.HttpError -> result.error !in REFUSALS
    }

    private val log = java.util.logging.Logger.getLogger(FolderSync::class.java.name)

    private companion object {
        const val RETRY_AFTER_MILLIS = 30_000L
        const val RETRIES = 5

        /** How much of its id tells a folder set aside from the others. */
        const val ASIDE = 4

        const val NAME_TAKEN = "carpeta_existente"
        val REFUSALS = setOf(
            NAME_TAKEN, "carpeta_no_encontrada", "sesion_no_encontrada", "bandeja_sin_carpeta", ApiResult.INVALID_REQUEST,
        )
    }
}
