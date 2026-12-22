package dev.inaki.app.playback

import dev.inaki.app.data.media.MediaCache
import dev.inaki.app.data.media.MediaKey
import dev.inaki.app.data.media.PinnedFile
import dev.inaki.app.ui.chat.parseServerTime
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Attachment
import dev.inaki.core.api.FileOrigin
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.servers.LiveUpdate
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerRepository
import kotlinx.coroutines.CancellationException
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
 * never held up by a download: arrivals wait in a queue of their own. One arrival that fails does
 * not end auto-play: it is reported to [onError] and the next one is handled.
 */
class AutoPlayer(
    private val source: AutoPlaySource,
    private val player: AudioPlayer,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Discreet auto-play (S6): false while it holds the reply back; the message keeps its usual notification. */
    private val mayPlay: suspend () -> Boolean = { true },
    private val onError: (Throwable) -> Unit = {},
) {
    private class Arrival(val serverId: String, val sessionId: String, val messageId: Long?, val audios: List<Attachment>)

    /** The audios already taken, newest last: a message that arrives again is not played twice. */
    private val taken = LinkedHashSet<String>()

    suspend fun run() = coroutineScope {
        val arrivals = Channel<Arrival>(Channel.UNLIMITED)
        launch { for (arrival in arrivals) guarded { play(arrival) } }
        source.events.collect { update -> guarded { arrivalOf(update)?.let { arrivals.send(it) } } }
    }

    private inline fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e)
        }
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
        // Sent before the window opened: replayed on reconnect, it did not arrive now. The server's
        // clock may lag the phone's by a little, so a reply right after the person's message still counts.
        val sent = parseServerTime(event.message.timestamp)
        if (sent != null && sent < opened - CLOCK_SKEW_MS) return null
        val fresh = audios.filter { take(audioTrackId(update.serverId, event.sessionId, it.fileId)) }
        if (fresh.isEmpty()) return null
        return Arrival(update.serverId, event.sessionId, event.message.id, fresh)
    }

    private fun take(id: String): Boolean {
        if (!taken.add(id)) return false
        if (taken.size > TAKEN_KEPT) taken.remove(taken.first())
        return true
    }

    /** Auto-play is still on in that session, its window open, and discreet auto-play lets it play. */
    private suspend fun stillListening(arrival: Arrival): Boolean {
        val opened = source.opened(arrival.serverId, arrival.sessionId) ?: return false
        return listeningMinutesLeft(opened, clock()) > 0 && mayPlay()
    }

    private suspend fun play(arrival: Arrival) {
        // A cascade of that chat plays its new audios already: queuing them too would play them twice.
        if (player.follows(arrival.serverId, arrival.sessionId)) return
        if (!mayPlay()) return
        val title = source.title(arrival.serverId, arrival.sessionId)
        for (audio in arrival.audios) {
            val pinned = source.fetch(arrival.serverId, audio) ?: continue
            // Turned off, or the window closed, while it downloaded (S1).
            if (!stillListening(arrival)) return pinned.pin.close()
            // Behind what is loaded now, also what the person started while it downloaded (S4: not cut).
            val loaded = player.current.value != null
            if (loaded && player.append(trackOf(arrival, audio, pinned, title))) continue
            // Alone when nothing is loaded. When what was loaded went meanwhile, the refused append
            // let its pin go: the file is still cached.
            val playing = if (loaded) source.fetch(arrival.serverId, audio) ?: continue else pinned
            player.play(trackOf(arrival, audio, playing, title))
        }
    }

    private fun trackOf(arrival: Arrival, audio: Attachment, pinned: PinnedFile, title: String?) = AudioTrack(
        id = audioTrackId(arrival.serverId, arrival.sessionId, audio.fileId),
        file = pinned.file,
        title = audio.name,
        subtitle = title,
        chat = ChatTarget(arrival.serverId, arrival.sessionId, title),
        pin = pinned.pin,
        messageId = arrival.messageId,
    )

    private companion object {
        const val AGENT_ROLE = "assistant"
        const val CLOCK_SKEW_MS = 60_000L
        const val TAKEN_KEPT = 256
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
