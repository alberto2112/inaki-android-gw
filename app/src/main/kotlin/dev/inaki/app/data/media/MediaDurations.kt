package dev.inaki.app.data.media

import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * The length of audio and video files, learned on the device (media-library S10): the server sends
 * none. A file already in the media cache is probed once, off the main thread, and remembered in
 * memory by (server, file id); one that is not cached has no length yet and is not probed, so
 * looking at the library never downloads anything.
 */
class MediaDurations(
    private val cache: MediaCache,
    /** The length of [File] in milliseconds, or null when it cannot be read. Runs off the main thread. */
    private val probe: suspend (File) -> Long?,
) {
    private val known = ConcurrentHashMap<MediaKey, Long>()
    private val lock = Mutex()

    /** What is already known about [key], without looking at the disk. */
    fun known(key: MediaKey): Long? = known[key]?.takeIf { it != UNREADABLE }

    /** The length of [key]'s cached file, probing it the first time; null when it is not cached or unreadable. */
    suspend fun of(key: MediaKey): Long? {
        if (known.containsKey(key)) return known(key)
        return lock.withLock {
            if (known.containsKey(key)) return@withLock known(key)
            // Not cached: nothing is remembered, it may be by the time it is asked again.
            val file = cache.peek(key) ?: return@withLock null
            val length = probe(file)
            known[key] = length ?: UNREADABLE
            length
        }
    }

    private companion object {
        /** Remembered for a file that could not be read, so it is not probed again. */
        const val UNREADABLE = -1L
    }
}

/** [MediaMetadataRetriever]'s duration of [file], or null if it is not media it can read. */
suspend fun probeDuration(file: File): Long? = withContext(Dispatchers.IO) {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.path)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
    } catch (_: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}
