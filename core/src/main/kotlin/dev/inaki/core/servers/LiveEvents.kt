package dev.inaki.core.servers

import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.outbox.Outbox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** One update of one server's event stream. */
data class LiveUpdate(val serverId: String, val update: StreamUpdate)

/**
 * Follows the event stream of every paired server (S5, S7: one connection and one
 * `Last-Event-ID` per server). Session events keep the cached list current, created messages
 * go to the device copy of their session (missed ones arrive replayed on reconnect), a `resync`
 * reloads that server's sessions, and every update is passed on in [updates] for the
 * screens that show it live, such as an open chat.
 *
 * [open] starts a server's stream from the given `Last-Event-ID`; the stream itself
 * reconnects. Every connection after a server's first one (the stream came back, or the
 * streams were started again) also runs `resync`, so the list is right even if an event the
 * cached list depends on was missed; the first one is covered by the refresh at start. A server that is removed, paired again or moved to another address gets its
 * stream restarted; a rename does not touch it. A new pairing is a new device, so its stream
 * starts from scratch whatever `Last-Event-ID` is still stored.
 *
 * A server whose event cannot be applied is reported as disconnected and followed again after
 * [RETRY_AFTER_FAILURE_MILLIS] from the last applied seq, so that event is replayed; the other
 * servers carry on.
 */
class LiveEvents(
    private val servers: ServerRepository,
    private val store: SessionStore,
    /** Every `message.created` is kept here, open chat or not, so it can be read offline. */
    private val messages: MessageCache,
    private val resync: suspend (serverId: String) -> Unit,
    /** Where the messages sent from here wait, also the ones on the server the agent has not read. */
    private val outbox: Outbox,
    /** Some of those have to be sent again. */
    private val resend: () -> Unit,
    /** The folders of that server changed: they are read apart, without holding its stream. */
    private val folders: (serverId: String) -> Unit,
    private val open: (Server, lastEventId: Long?) -> Flow<StreamUpdate>?,
) {
    private val updatesFlow = MutableSharedFlow<LiveUpdate>(extraBufferCapacity = 64)

    val updates: SharedFlow<LiveUpdate> = updatesFlow.asSharedFlow()

    /** Servers whose stream connected at least once since this object was made. */
    private val connectedBefore: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Follows the servers until cancelled, typically while the app is in the foreground. */
    suspend fun run() = coroutineScope {
        val following = mutableMapOf<String, Pair<Server, Job>>()
        servers.observe().collect { all ->
            val wanted = all.filter { it.pairing != null }.associateBy { it.id }
            val repaired = mutableSetOf<String>()
            following.entries.removeAll { (id, entry) ->
                val now = wanted[id]
                val stale = now?.let { sameConnection(it, entry.first) } != true
                if (stale) entry.second.cancel()
                if (now != null && now.pairing != entry.first.pairing) repaired += id
                stale
            }
            wanted.values.filter { it.id !in following }.forEach { server ->
                following[server.id] = server to launch { follow(server, fromStart = server.id in repaired) }
            }
        }
    }

    private suspend fun follow(server: Server, fromStart: Boolean) {
        var fresh = fromStart
        while (true) {
            try {
                val lastEventId = if (fresh) null else servers.lastEventId(server.id)
                fresh = false
                val stream = open(server, lastEventId) ?: return
                stream.collect { update ->
                    if (update is StreamUpdate.Event) apply(server.id, update.event)
                    if (update == StreamUpdate.Connected && !connectedBefore.add(server.id)) resync(server.id)
                    updatesFlow.emit(LiveUpdate(server.id, update))
                }
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                updatesFlow.emit(LiveUpdate(server.id, StreamUpdate.Disconnected(RETRY_AFTER_FAILURE_MILLIS, null)))
                delay(RETRY_AFTER_FAILURE_MILLIS)
            }
        }
    }

    private suspend fun apply(serverId: String, event: ServerEvent) {
        when (event) {
            is ServerEvent.MessageCreated -> messages.keep(serverId, event.sessionId, listOf(event.message))
            is ServerEvent.SessionCreated -> store.upsert(serverId, event.session)
            is ServerEvent.SessionUpdated -> store.upsert(serverId, event.session)
            is ServerEvent.SessionDeleted -> {
                store.remove(serverId, event.sessionId)
                outbox.forget(serverId, event.sessionId)
            }
            is ServerEvent.MessagesTruncated -> {
                messages.dropFrom(serverId, event.sessionId, event.fromId)
                // What waited there was erased with the rest: a resync must not send it again.
                outbox.forget(serverId, event.sessionId)
            }
            is ServerEvent.MessagesTaken -> {
                messages.taken(serverId, event.sessionId, event.ids)
                outbox.confirm(serverId, event.sessionId, event.clientMessageIds)
            }
            is ServerEvent.MessagesWithdrawn -> {
                messages.withdrawn(serverId, event.sessionId, event.ids)
                // Ours when this device asked and did not hear the answer: they are only here now.
                if (outbox.returned(serverId, event.sessionId, event.clientMessageIds)) resend()
            }
            is ServerEvent.UnreadChanged -> store.setUnread(serverId, event.sessionId, event.unread)
            is ServerEvent.FoldersChanged -> folders(serverId)
            is ServerEvent.TurnStarted -> store.setWorking(serverId, event.sessionId, true)
            is ServerEvent.TurnFinished -> store.setWorking(serverId, event.sessionId, false)
            is ServerEvent.TurnFailed -> store.setWorking(serverId, event.sessionId, false)
            ServerEvent.Resync -> {
                messages.startOver(serverId)
                // What happened to them may be among the lost events. Sent again, the server
                // recognises them and says whether they were read.
                if (outbox.returnAll(serverId)) resend()
                resync(serverId)
            }
            else -> Unit
        }
        // Only once applied, so a crash in between replays the event instead of losing it.
        event.seq?.let { servers.setLastEventId(serverId, it) }
    }

    /** Same address and same pairing: the open stream still points at the right place. */
    private fun sameConnection(a: Server, b: Server) =
        a.url == b.url && a.port == b.port && a.pairing == b.pairing

    companion object {
        /** How long a server whose event could not be applied waits before it is followed again. */
        const val RETRY_AFTER_FAILURE_MILLIS = 30_000L
    }
}
