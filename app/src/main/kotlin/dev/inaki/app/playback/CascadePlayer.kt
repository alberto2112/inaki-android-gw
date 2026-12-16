package dev.inaki.app.playback

import dev.inaki.app.data.media.PinnedFile
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.FileKind
import dev.inaki.core.api.FilesPage
import dev.inaki.core.api.FilesQuery
import dev.inaki.core.api.LibraryFile
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.servers.LiveUpdate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Where a cascade finds the next audio and gets its file. */
interface CascadeSource {
    /** `GET /v1/files` of [serverId]. */
    suspend fun files(serverId: String, query: FilesQuery): ApiResult<FilesPage>

    /** [file] in the media cache, pinned; null when it cannot be downloaded. */
    suspend fun fetch(serverId: String, file: LibraryFile): PinnedFile?

    /** The live updates of every server: a new audio may join a cascade that reached its end. */
    val events: Flow<LiveUpdate>
}

/**
 * The app's [AudioPlayer] with the audio cascade (audio-cascade S2, S3, S6): when an audio is
 * played from a list and the switch is on, the next one of that list is downloaded while it plays
 * and queued behind it, so the player goes on by itself, with the screen off or the chat closed.
 * Only one is queued ahead: when it starts, the one after it is fetched.
 *
 * App-scoped, next to the player. Every call and collection runs on [scope], the main thread.
 */
class CascadePlayer(
    private val player: AudioPlayer,
    private val source: CascadeSource,
    /** The global switch (S1). */
    private val enabled: StateFlow<Boolean>,
    private val scope: CoroutineScope,
) : AudioPlayer {
    override val current = player.current

    /** One cascade: the list it walks and the tracks it queued, [last] being the last of them. */
    private class Run(val from: CascadeFrom, var last: String) {
        val ids = mutableSetOf(last)
        var fetching: Job? = null

        /** Nothing came after [last]: a new audio of the list may still join. */
        var exhausted = false

        /** The next audio could not be read or downloaded: the cascade ends after what is queued (S6). */
        var failed = false
    }

    private var run: Run? = null

    init {
        scope.launch { player.current.collect(::onCurrent) }
        scope.launch { enabled.collect { if (!it) end() } }
        scope.launch { source.events.collect(::onLive) }
    }

    override suspend fun play(track: AudioTrack): Boolean {
        end()
        return player.play(track)
    }

    override suspend fun play(track: AudioTrack, after: CascadeFrom?): Boolean {
        if (after == null || !enabled.value) return play(track)
        end()
        val started = player.play(track.inCascade())
        if (started) {
            run = Run(after, track.id)
            onCurrent(player.current.value)
        }
        return started
    }

    override suspend fun append(track: AudioTrack): Boolean = player.append(track)

    override fun resume() = player.resume()

    override fun pause() = player.pause()

    override fun seekTo(positionMs: Long) = player.seekTo(positionMs)

    override fun progress(): AudioProgress? = player.progress()

    override fun stop() {
        end()
        player.stop()
    }

    private fun end() {
        run?.fetching?.cancel()
        run = null
    }

    /** Playing the last one queued: fetch the one after it. Nothing, or a track of no cascade: it is over. */
    private fun onCurrent(playback: AudioPlayback?) {
        val run = run ?: return
        val id = playback?.trackId
        when {
            id == null || id !in run.ids -> end()
            id == run.last && !run.exhausted && !run.failed -> fetchNext(run)
        }
    }

    /** An audio that arrives in the list while its cascade is at its end joins it (S2). */
    private fun onLive(update: LiveUpdate) {
        val run = run ?: return
        if (!run.exhausted || run.failed || update.serverId != run.from.serverId) return
        val event = (update.update as? StreamUpdate.Event)?.event as? ServerEvent.MessageCreated ?: return
        val session = run.from.query.sessionId
        if (session != null && event.sessionId != session) return
        if (event.message.attachments.none { it.mime.startsWith("audio/") }) return
        run.exhausted = false
        fetchNext(run)
    }

    private fun fetchNext(run: Run) {
        if (run.fetching?.isActive == true) return
        val after = fileIdOfTrack(run.last) ?: return
        run.fetching = scope.launch {
            val query = run.from.query.copy(kind = FileKind.AUDIO, before = null, limit = 1, afterFile = after)
            val page = source.files(run.from.serverId, query)
            if (this@CascadePlayer.run !== run) return@launch
            if (page !is ApiResult.Ok) {
                run.failed = true
                return@launch
            }
            val file = page.value.files.firstOrNull()
            if (file == null) {
                run.exhausted = true
                return@launch
            }
            // Already in the cascade: a server that does not know `after_file` answers from the
            // top of the list. Going on would loop or play out of order: it ends here.
            if (audioTrackId(run.from.serverId, file.sessionId, file.fileId) in run.ids) {
                run.failed = true
                return@launch
            }
            val pinned = source.fetch(run.from.serverId, file)
            if (this@CascadePlayer.run !== run) {
                pinned?.pin?.close()
                return@launch
            }
            if (pinned == null) {
                run.failed = true
                return@launch
            }
            // The player owns the pin once append is called, also when it refuses.
            if (!player.append(trackOf(run.from, file, pinned))) {
                run.failed = true
                return@launch
            }
            val id = audioTrackId(run.from.serverId, file.sessionId, file.fileId)
            run.ids += id
            run.last = id
            // It already started (the one before was very short): fetch the one after it.
            if (player.current.value?.trackId == id) {
                run.fetching = null
                fetchNext(run)
            }
        }
    }

    private fun trackOf(from: CascadeFrom, file: LibraryFile, pinned: PinnedFile): AudioTrack {
        val label = from.chats[file.sessionId]
        return AudioTrack(
            id = audioTrackId(from.serverId, file.sessionId, file.fileId),
            file = pinned.file,
            title = file.name,
            subtitle = label?.subtitle ?: label?.title,
            chat = ChatTarget(from.serverId, file.sessionId, label?.title),
            pin = pinned.pin,
            speech = file.voice,
            cascade = true,
        )
    }
}
