package dev.inaki.app.ui.chat

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.DownloadedFile
import dev.inaki.core.api.HttpErrors
import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.Message
import dev.inaki.core.api.MessagePage
import dev.inaki.core.api.SendResult
import dev.inaki.core.api.Session
import dev.inaki.core.api.Upload
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.outbox.Outbox
import dev.inaki.core.outbox.QueuedMessage
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.LiveUpdate
import dev.inaki.core.servers.MessageCache
import dev.inaki.core.servers.PendingUnread
import dev.inaki.core.servers.ServerError
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerRepository
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.SessionInstructions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull

/**
 * [ChatSource] over the server's API and its live event stream. The server row is read on
 * every call, so an address edited while the chat is open is used at once.
 */
class LiveChatSource(
    private val serverId: String,
    override val sessionId: String,
    private val servers: ServerRepository,
    private val manager: ServerManager,
    private val cached: Flow<List<CachedSession>>,
    updates: Flow<LiveUpdate>,
    private val outbox: Outbox,
    /** The device copy of the session's newest messages (offline history). */
    private val messages: MessageCache,
    /** Asks for the offline queue to be sent as soon as the network allows. */
    private val scheduleOutbox: () -> Unit,
    /** Renames a session and updates the cached list (`SessionDirectory.rename`). */
    private val renameSession: suspend (serverId: String, sessionId: String, title: String) -> ServerResult<CachedSession>,
    /** Marks a session read or unread and updates the cached list (`SessionDirectory.setUnread`). */
    private val setUnread: suspend (serverId: String, sessionId: String, unread: Boolean) -> ServerResult<Unit>,
    /** Unread marks waiting for network (`SessionDirectory.observePendingUnreads`). */
    private val pendingUnreads: Flow<List<PendingUnread>> = flowOf(emptyList()),
    /** Reads a session's instructions (`SessionDirectory.instructions`). */
    private val readInstructions: suspend (serverId: String, sessionId: String) -> ServerResult<SessionInstructions> =
        { _, _ -> ServerResult.Err(ServerError.NotFound) },
    /** Sets a session's instructions, kept to send later without network (`SessionDirectory.setInstructions`). */
    private val saveInstructions: suspend (serverId: String, sessionId: String, text: String) -> ServerResult<SessionInstructions> =
        { _, _, _ -> ServerResult.Err(ServerError.NotFound) },
    private val clock: () -> Long = System::currentTimeMillis,
) : ChatSource {
    override val events: Flow<ServerEvent> = updates
        .filter { it.serverId == serverId }
        .mapNotNull { (it.update as? StreamUpdate.Event)?.event }

    override val reconnected: Flow<Unit> = updates
        .filter { it.serverId == serverId && it.update == StreamUpdate.Connected }
        .map { }

    override suspend fun session(): Session? =
        cached.first().firstOrNull { it.serverId == serverId && it.session.id == sessionId }?.session

    override suspend fun lastSeq(): Long? = servers.lastEventId(serverId)

    override suspend fun page(before: Long?): ApiResult<MessagePage> = call { it.messages(sessionId, before) }

    override suspend fun cached(): List<Message> = messages.recent(serverId, sessionId)

    override suspend fun keep(messages: List<Message>) = this.messages.keep(serverId, sessionId, messages)

    override suspend fun send(text: String): ApiResult<SendResult> = call { it.sendText(sessionId, text) }

    override suspend fun sendFiles(text: String, files: List<Upload>): ApiResult<SendResult> =
        call { it.sendMultipart(sessionId, text = text, files = files) }

    override suspend fun sendVoice(voice: Upload): ApiResult<SendResult> = call { it.sendMultipart(sessionId, voice = voice) }

    override suspend fun download(fileId: String): ApiResult<DownloadedFile> = call { it.downloadFile(fileId) }

    override val queued: Flow<List<QueuedMessage>> = outbox.observe(serverId, sessionId)

    override suspend fun queue(text: String, files: List<Upload>, voice: Upload?) {
        outbox.add(serverId, sessionId, text, clock(), files, voice)
        scheduleOutbox()
    }

    override suspend fun cancelQueued(id: Long) = outbox.remove(id)

    override suspend fun retryQueued(id: Long) {
        outbox.retry(id)
        scheduleOutbox()
    }

    override suspend fun markRead(seq: Long): ApiResult<Int> = call { it.markRead(sessionId, seq) }

    override suspend fun cancel(): ApiResult<Boolean> = call { it.cancel(sessionId) }

    override suspend fun delete(consolidate: Boolean?): ApiResult<Boolean> = call { it.deleteSession(sessionId, consolidate) }

    override suspend fun rename(title: String): Session? =
        (renameSession(serverId, sessionId, title) as? ServerResult.Ok)?.value?.session

    override suspend fun markUnread(): Boolean = setUnread(serverId, sessionId, true) is ServerResult.Ok

    override suspend fun instructions(): SessionInstructions? =
        (readInstructions(serverId, sessionId) as? ServerResult.Ok)?.value

    override suspend fun setInstructions(text: String): SessionInstructions? =
        (saveInstructions(serverId, sessionId, text) as? ServerResult.Ok)?.value

    /**
     * Opening reads the session: a mark waiting for network decides over the cached count, so
     * one marked unread offline is marked read again. Read is sent as a state, so without
     * network it waits too and replaces the unread mark instead of being lost.
     */
    override suspend fun markOpened() {
        val waiting = pendingUnreads.first().firstOrNull { it.serverId == serverId && it.sessionId == sessionId }?.unread
        val unread = waiting ?: ((session()?.unread ?: 0) > 0)
        if (unread) setUnread(serverId, sessionId, false)
    }

    /** A server no longer paired (or removed) has no device token to call with. */
    private suspend fun <T> call(block: suspend (InakiApi) -> ApiResult<T>): ApiResult<T> {
        val api = servers.get(serverId)?.let(manager::api) ?: return HttpErrors.noToken()
        return block(api)
    }
}
