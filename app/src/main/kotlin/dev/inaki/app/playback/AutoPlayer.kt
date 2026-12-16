package dev.inaki.app.playback

import dev.inaki.app.data.media.MediaCache
import dev.inaki.app.data.media.MediaKey
import dev.inaki.app.data.media.PinnedFile
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Attachment
import dev.inaki.core.api.FileOrigin
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.servers.LiveUpdate
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerRepository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What auto-play needs of the app around it. */
interface AutoPlaySource {
    /** The live updates of every server: where the agent's replies arrive. */
    val events: Flow<LiveUpdate>

    /** When the session's listening window opened; null while its auto-play is off (S1, S3). */
    suspend fun opened(serverId: String, sessionId: String): Long?

    /** [file] in the media cache, pinned; null when it cannot be downloaded. */
    suspend fun fetch(serverId: String, file: Attachment): PinnedFile?

    /** The session's title, for the notification. */
    suspend fun title(serverId: String, sessionId: String): String?
}

/**
 * Plays the agent's audio replies by themselves (audio-autoplay S4): each audio of an agent
 * message that arrives in a session whose auto-play is on, while its listening window is open.
 * One already playing is not cut: they are queued behind it, in the order they arrived. While
 * discreet auto-play holds them back (S6) they do not play at all.
 *
 * App-scoped, next to the player; [run] on the main thread, where the player lives. The stream is
 * never held up by a download: arrivals wait in a queue of their own.
 */
class AutoPlayer(
    private val source: AutoPlaySource,
    private val player: AudioPlayer,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Discreet auto-play (S6): false while it holds the reply back; the message keeps its usual notification. */
    private val mayPlay: suspend () -> Boolean = { true },
) {
    private class Arrival(val serverId: String, val sessionId: String, val audios: List<Attachment>)

    suspend fun run() = coroutineScope {
        val arrivals = Channel<Arrival>(Channel.UNLIMITED)
        launch { for (arrival in arrivals) play(arrival) }
        source.events.collect { update -> arrivalOf(update)?.let { arrivals.send(it) } }
    }

    /** An agent message with audio, in a session that is listening now; null for anything else. */
    private suspend fun arrivalOf(update: LiveUpdate): Arrival? {
        val event = (update.update as? StreamUpdate.Event)?.event as? ServerEvent.MessageCreated ?: return null
        if (event.message.role != AGENT_ROLE) return null
        // What the person sent, even when the agent passes it on, is not the agent's reply.
        val audios = event.message.attachments.filter { it.mime.startsWith("audio/") && it.fileOrigin != FileOrigin.USER }
        if (audios.isEmpty()) return null
        val opened = source.opened(update.serverId, event.sessionId) ?: return null
        if (listeningMinutesLeft(opened, clock()) == 0) return null
        return Arrival(update.serverId, event.sessionId, audios)
    }

    private suspend fun play(arrival: Arrival) {
        // A cascade of that chat plays its new audios already: queuing them too would play them twice.
        if (player.follows(arrival.serverId, arrival.sessionId)) return
        if (!mayPlay()) return
        val title = source.title(arrival.serverId, arrival.sessionId)
        for (audio in arrival.audios) {
            // Behind what is loaded (S4: an audio playing is not cut); alone when nothing is.
            if (player.current.value != null) {
                val pinned = source.fetch(arrival.serverId, audio) ?: continue
                if (player.append(trackOf(arrival, audio, pinned, title))) continue
                // It went while this one downloaded; the refused pin is closed, the file is still cached.
            }
            val pinned = source.fetch(arrival.serverId, audio) ?: continue
            player.play(trackOf(arrival, audio, pinned, title))
        }
    }

    private fun trackOf(arrival: Arrival, audio: Attachment, pinned: PinnedFile, title: String?) = AudioTrack(
        id = audioTrackId(arrival.serverId, arrival.sessionId, audio.fileId),
        file = pinned.file,
        title = audio.name,
        subtitle = title,
        chat = ChatTarget(arrival.serverId, arrival.sessionId, title),
        pin = pinned.pin,
    )

    private companion object {
        const val AGENT_ROLE = "assistant"
    }
}

/** [AutoPlaySource] over each server's API, the auto-play switches and the media cache. */
class LiveAutoPlaySource(
    private val servers: ServerRepository,
    private val manager: ServerManager,
    private val media: MediaCache,
    private val store: AutoPlayStore,
    private val titles: suspend (serverId: String, sessionId: String) -> String?,
    override val events: Flow<LiveUpdate>,
) : AutoPlaySource {
    override suspend fun opened(serverId: String, sessionId: String): Long? = store.opened(serverId, sessionId).first()

    override suspend fun fetch(serverId: String, file: Attachment): PinnedFile? {
        val api = servers.get(serverId)?.let(manager::api) ?: return null
        return media.obtainPinned(MediaKey(serverId, file.fileId), file.name) { target ->
            api.downloadFileTo(file.fileId, target) is ApiResult.Ok
        }
    }

    override suspend fun title(serverId: String, sessionId: String): String? = titles(serverId, sessionId)
}
