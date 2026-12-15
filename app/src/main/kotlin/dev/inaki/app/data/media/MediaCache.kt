package dev.inaki.app.data.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** A downloaded file's identity: a file id alone is not unique across servers. */
data class MediaKey(val serverId: String, val fileId: String)

/** Keeps a file from being evicted while it is playing or open; release it with [close]. */
class MediaPin internal constructor(private val release: () -> Unit) : AutoCloseable {
    private val closed = AtomicBoolean(false)

    override fun close() {
        if (closed.compareAndSet(false, true)) release()
    }
}

/** A file of the cache with the pin that keeps it there: close [pin] when done with it. */
class PinnedFile(val file: File, val pin: MediaPin)

/**
 * Media downloaded from the servers, kept on disk under [root] (S5). Files are streamed in by
 * the caller's `fetch`, never held in memory, and stored in the clear: the person chose that
 * (cache S8 relaxed), as Telegram's cache does. Layout: `<server>/<file id>/<name>`, the name
 * kept so another app opening the file sees a real file name and extension.
 *
 * Least recently used first out when the total passes the limit (its last use is the file's
 * modification time, so the order survives restarts). A pinned file, and the one just
 * obtained, are never evicted: the cache may go over the limit by them, "as far as possible".
 */
class MediaCache(
    private val root: File,
    private val scope: CoroutineScope,
    /** The size limit in bytes; null is unlimited. A change trims the cache at once. */
    private val limitBytes: Flow<Long?>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private data class Slot(val server: String, val id: String)

    private class Entry(val slot: Slot, val dir: File, val file: File) {
        val size: Long = file.length()
        val lastUse: Long = file.lastModified()
    }

    private val lock = Any()
    private val fs = Mutex()
    private val inFlight = HashMap<Slot, Deferred<File?>>()
    private val pins = HashMap<Slot, Int>()

    /** Partial downloads live here until they are whole; each run has its own, the old ones are swept. */
    private val partial = File(root, "$PARTIAL/${UUID.randomUUID()}")

    private val mutableUsage = MutableStateFlow(0L)

    /** Bytes on disk now. */
    val usage: StateFlow<Long> = mutableUsage.asStateFlow()

    init {
        scope.launch(io) {
            fs.withLock {
                File(root, PARTIAL).listFiles()?.forEach { if (it != partial) it.deleteRecursively() }
                refreshUsage()
            }
        }
        scope.launch { limitBytes.collect { trim(protect = null) } }
    }

    /** The file if it is on disk, counted as used now. */
    suspend fun cached(key: MediaKey): File? = withContext(io) { find(key.slot())?.also(::touch) }

    /**
     * The file if it is on disk, without counting it as used: for looking at it (its length), not
     * for using it, so it keeps its place in the least-recently-used order.
     */
    suspend fun peek(key: MediaKey): File? = withContext(io) { find(key.slot()) }

    /**
     * The file for [key]: from disk, or fetched into a partial file by [fetch] (true when it is
     * whole) and moved in. Requests for the same file while it is being fetched share that fetch.
     * Null when [fetch] fails. [name] is the file name shown to other apps.
     */
    suspend fun obtain(key: MediaKey, name: String, fetch: suspend (File) -> Boolean): File? {
        val slot = key.slot()
        cached(key)?.let { return it }
        val job = synchronized(lock) {
            // Lazy: the entry must be in the map before the fetch can finish and remove itself.
            inFlight.getOrPut(slot) {
                scope.async(io, start = CoroutineStart.LAZY) {
                    try {
                        download(slot, name, fetch)
                    } finally {
                        synchronized(lock) { inFlight.remove(slot) }
                    }
                }
            }
        }
        return job.await()
    }

    /**
     * [obtain], with the file already pinned: nothing can evict it between being returned and being
     * used (opened, handed to the player). Pinned before it is fetched, so not even a concurrent
     * download finishing meanwhile can. The caller closes the pin; null (nothing held) when it fails.
     */
    suspend fun obtainPinned(key: MediaKey, name: String, fetch: suspend (File) -> Boolean): PinnedFile? {
        val pin = pin(key)
        val file = try {
            obtain(key, name, fetch)
        } catch (e: Throwable) {
            pin.close()
            throw e
        }
        if (file == null) {
            pin.close()
            return null
        }
        return PinnedFile(file, pin)
    }

    /** Marks [key] as in use until the pin is closed: it is not evicted meanwhile. */
    fun pin(key: MediaKey): MediaPin {
        val slot = key.slot()
        synchronized(lock) { pins[slot] = (pins[slot] ?: 0) + 1 }
        return MediaPin {
            synchronized(lock) {
                val left = (pins[slot] ?: 1) - 1
                if (left <= 0) pins.remove(slot) else pins[slot] = left
            }
            // What the pin was holding over the limit can go now.
            scope.launch { trim(protect = null) }
        }
    }

    /** Deletes every file that is not in use. */
    suspend fun clear() = withContext(io) {
        fs.withLock {
            entries().filterNot { pinned(it.slot) }.forEach { it.dir.deleteRecursively() }
            prune()
            refreshUsage()
        }
    }

    private suspend fun download(slot: Slot, name: String, fetch: suspend (File) -> Boolean): File? {
        find(slot)?.let { return it.also(::touch) }
        partial.mkdirs()
        val part = File(partial, "${UUID.randomUUID()}.part")
        val whole = try {
            fetch(part)
        } catch (e: CancellationException) {
            part.delete()
            throw e
        } catch (_: Exception) {
            false
        }
        if (!whole) {
            part.delete()
            return null
        }
        return withContext(io) {
            fs.withLock {
                val dir = slot.dir()
                dir.deleteRecursively()
                dir.mkdirs()
                val target = File(dir, leaf(name))
                if (!part.renameTo(target)) {
                    part.delete()
                    return@withLock null
                }
                touch(target)
                trimLocked(protect = slot)
                refreshUsage()
                target
            }
        }
    }

    private suspend fun trim(protect: Slot?) = withContext(io) {
        fs.withLock {
            trimLocked(protect)
            refreshUsage()
        }
    }

    private suspend fun trimLocked(protect: Slot?) {
        val limit = limitBytes.first() ?: return
        val all = entries().sortedWith(compareBy({ it.lastUse }, { it.file.path }))
        var total = all.sumOf { it.size }
        for (entry in all) {
            if (total <= limit) break
            if (entry.slot == protect || pinned(entry.slot)) continue
            entry.dir.deleteRecursively()
            total -= entry.size
        }
        prune()
    }

    private fun pinned(slot: Slot) = synchronized(lock) { pins.containsKey(slot) }

    private fun refreshUsage() {
        mutableUsage.value = entries().sumOf { it.size }
    }

    private fun entries(): List<Entry> =
        root.listFiles { f -> f.isDirectory && f.name != PARTIAL }.orEmpty().flatMap { server ->
            server.listFiles { f -> f.isDirectory }.orEmpty().mapNotNull { dir ->
                dir.listFiles { f -> f.isFile }?.firstOrNull()?.let { Entry(Slot(server.name, dir.name), dir, it) }
            }
        }

    /** Folders left empty by an eviction. */
    private fun prune() {
        root.listFiles { f -> f.isDirectory && f.name != PARTIAL }.orEmpty().forEach { server ->
            server.listFiles { f -> f.isDirectory }.orEmpty().forEach { if (it.list().isNullOrEmpty()) it.delete() }
            if (server.list().isNullOrEmpty()) server.delete()
        }
    }

    private fun find(slot: Slot): File? = slot.dir().listFiles { f -> f.isFile }?.firstOrNull()

    private fun touch(file: File) {
        file.setLastModified(clock())
    }

    private fun Slot.dir() = File(File(root, server), id)

    private fun MediaKey.slot() = Slot(safe(serverId), safe(fileId))

    private companion object {
        const val PARTIAL = ".partial"
        const val MAX_NAME = 120

        /** Ids are `[A-Za-z0-9_-]` already; anything else cannot become a path segment. */
        fun safe(id: String): String =
            id.map { if (it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_') it else '_' }
                .joinToString("").ifEmpty { "_" }

        /** The last path segment of [name], with nothing a file system dislikes; "file" if nothing is left. */
        fun leaf(name: String): String {
            val base = name.substringAfterLast('/').substringAfterLast('\\')
                .filterNot { it.isISOControl() || it in "\"*:<>?|" }.trim().trimStart('.')
            val shortened = if (base.length <= MAX_NAME) base else {
                val ext = base.substringAfterLast('.', "").take(10).let { if (it.isEmpty()) "" else ".$it" }
                base.take(MAX_NAME - ext.length) + ext
            }
            return shortened.ifEmpty { "file" }
        }
    }
}
