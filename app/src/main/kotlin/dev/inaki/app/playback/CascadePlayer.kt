package dev.inaki.app.playback

import dev.inaki.app.data.media.PinnedFile
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.FileKind
import dev.inaki.core.api.FileOrigin
import dev.inaki.core.api.FilesOrder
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

        /** An audio arrived in the list while it was being asked: an empty answer is asked again. */
        var arrived = false

        val pending get() = fetching?.isActive == true
    }

    private var run: Run? = null

    init {
        scope.launch { player.current.collect(::onCurrent) }
        scope.launch { enabled.collect { if (!it) run?.let(::stopFetching) } }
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

    override fun follows(serverId: String, sessionId: String): Boolean {
        val run = run ?: return false
        val query = run.from.query
        // A chat's cascade, or that of a library on one chat, showing the agent's audio.
        return !run.failed && run.from.serverId == serverId && query.sessionId == sessionId &&
            query.order == FilesOrder.OLDEST && query.origin != FileOrigin.USER && query.q.isNullOrBlank()
    }

    override fun resume() = player.resume()

    override fun pause() = player.pause()

    override fun seekTo(positionMs: Long) = player.seekTo(positionMs)

    override fun progress(): AudioProgress? = player.progress()

    override fun stop() {
        end()
        player.stop()
    }

    /**
     * The cascade is over. With [unload], its last track, which ended and which the service keeps
     * loaded for the next one (see `PlaybackService`), is unloaded: the notification goes away.
     */
    private fun end(unload: Boolean = false) {
        val ended = run ?: return
        ended.fetching?.cancel()
        run = null
        if (unload) player.stop()
    }

    /**
     * Playing the last one queued: fetch the one after it. A track of no cascade: it is over. The
     * last one ended: if the next is on its way the cascade waits for it, which then plays; if not,
     * it is over (correction B1).
     */
    private fun onCurrent(playback: AudioPlayback?) {
        val run = run ?: return
        val id = playback?.trackId
        when {
            id == null -> if (!run.pending) end(unload = true)
            id !in run.ids -> end()
            id == run.last && !run.exhausted && !run.failed -> fetchNext(run)
        }
    }

    /**
     * An audio that arrives in the list while its cascade is at its end joins it (S2). One that
     * arrives while the next is being asked for is remembered, in case the answer missed it (N3).
     */
    private fun onLive(update: LiveUpdate) {
        val run = run ?: return
        if (run.failed || update.serverId != run.from.serverId) return
        val event = (update.update as? StreamUpdate.Event)?.event as? ServerEvent.MessageCreated ?: return
        val session = run.from.query.sessionId
        if (session != null && event.sessionId != session) return
        if (event.message.attachments.none { it.mime.startsWith("audio/") }) return
        when {
            run.pending -> run.arrived = true
            run.exhausted -> {
                run.exhausted = false
                fetchNext(run)
            }
        }
    }

    private fun fetchNext(run: Run) {
        if (run.pending) return
        val after = fileIdOfTrack(run.last) ?: return
        run.arrived = false
        run.fetching = scope.launch {
            val query = run.from.query.copy(kind = FileKind.AUDIO, before = null, limit = 1, afterFile = after)
            val page = source.files(run.from.serverId, query)
            if (this@CascadePlayer.run !== run) return@launch
            if (page !is ApiResult.Ok) return@launch fail(run)
            val file = page.value.files.firstOrNull()
            if (file == null) {
                if (run.arrived) return@launch again(run)
                run.exhausted = true
                return@launch settle(run)
            }
            val id = audioTrackId(run.from.serverId, file.sessionId, file.fileId)
            // Already in the cascade: a server that does not know `after_file` answers from the
            // top of the list. Going on would loop or play out of order: it ends here.
            if (id in run.ids) return@launch fail(run)
            val pinned = source.fetch(run.from.serverId, file)
            if (this@CascadePlayer.run !== run) {
                pinned?.pin?.close()
                return@launch
            }
            if (pinned == null) return@launch fail(run)
            // Part of the cascade before it is appended: appended to an ended player, it starts at once.
            val before = run.last
            run.ids += id
            run.last = id
            // The player owns the pin once append is called, also when it refuses.
            if (!player.append(trackOf(run.from, file, pinned))) {
                run.ids -= id
                run.last = before
                return@launch fail(run)
            }
            // It already started (the one before was very short, or had ended): fetch the one after it.
            if (player.current.value?.trackId == id) again(run)
        }
    }

    /**
     * The switch went off: nothing more is fetched, and what is queued plays to its end, where the
     * cascade ends and unloads it as when no next one comes.
     */
    private fun stopFetching(run: Run) {
        run.fetching?.cancel()
        fail(run)
    }

    /** The next one cannot come (S6): the cascade ends after what is queued, at once if that already ended. */
    private fun fail(run: Run) {
        run.failed = true
        settle(run)
    }

    /** The fetch is over without a next one: if the last one already ended, the cascade is over. */
    private fun settle(run: Run) {
        if (this.run === run && player.current.value == null) end(unload = true)
    }

    /** Fetch again, from inside the fetch that is ending. */
    private fun again(run: Run) {
        run.fetching = null
        fetchNext(run)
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
            messageId = file.messageId,
        )
    }
}
