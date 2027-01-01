package dev.inaki.app.ui.chat

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.DownloadedFileInfo
import dev.inaki.core.api.HttpErrors
import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.Me
import dev.inaki.core.api.MessagePage
import dev.inaki.core.api.SendResult
import dev.inaki.core.api.Session
import dev.inaki.core.api.Upload
import dev.inaki.core.api.UserDevice
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.outbox.Outbox
import dev.inaki.core.outbox.OutboxSender
import dev.inaki.core.outbox.QueueEditor
import dev.inaki.core.outbox.QueuedMessage
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.KeptMessages
import dev.inaki.core.servers.LiveUpdate
import dev.inaki.core.servers.MessageCache
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerRepository
import dev.inaki.core.servers.PendingUnread
import dev.inaki.core.servers.SessionSync
import dev.inaki.core.servers.ServerResult
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update

/**
 * [ChatSource] over the server's API and its live event stream. The server row is read on
 * every call, so an address edited while the chat is open is used at once.
 */
class LiveChatSource(
    override val serverId: String,
    override val sessionId: String,
    private val servers: ServerRepository,
    private val manager: ServerManager,
    private val cached: Flow<List<CachedSession>>,
    updates: Flow<LiveUpdate>,
    private val outbox: Outbox,
    private val sender: OutboxSender,
    /** Where the messages of every session are kept on this device. */
    private val copy: MessageCache,
    /** Brings that copy up to date with the server. */
    private val sync: SessionSync,
    /** Asks for the offline queue to be sent as soon as the network allows. */
    private val scheduleOutbox: () -> Unit,
    /** Renames a session and updates the cached list (`SessionDirectory.rename`). */
    private val renameSession: suspend (serverId: String, sessionId: String, title: String) -> ServerResult<CachedSession>,
    /** Marks a session read or unread and updates the cached list (`SessionDirectory.setUnread`). */
    private val setUnread: suspend (serverId: String, sessionId: String, unread: Boolean) -> ServerResult<Unit>,
    /** Unread marks waiting for network (`SessionDirectory.observePendingUnreads`). */
    private val pendingUnreads: Flow<List<PendingUnread>> = flowOf(emptyList()),
    /** Edits the messages the agent has not read yet. */
    private val editor: QueueEditor,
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

    override val messages: Flow<KeptMessages> = copy.observe(serverId, sessionId)

    override suspend fun catchUp(): ApiResult<Unit> = sync.catchUp(serverId, sessionId)

    override suspend fun olderPage(before: Long): ApiResult<MessagePage> =
        call { it.messages(sessionId, before) }.also {
            if (it is ApiResult.Ok) keepOlder(before, it.value)
        }

    override suspend fun keepOlder(before: Long, page: MessagePage) = copy.keepOlder(serverId, sessionId, before, page)

    override suspend fun pageAround(messageId: Long): ApiResult<MessagePage> = call { it.messages(sessionId, around = messageId) }

    override suspend fun pageAfter(messageId: Long): ApiResult<MessagePage> = call { it.messages(sessionId, after = messageId) }

    /** Messages this chat already shows on their way: they are in the queue, but do not show as waiting. */
    private val onTheirWay = MutableStateFlow<Set<String>>(emptySet())

    override suspend fun send(text: String, files: List<Upload>, voice: Upload?, clientMessageId: String, wanted: () -> Boolean): ApiResult<SendResult> {
        onTheirWay.update { it + clientMessageId }
        val result = sender.send(serverId, sessionId, text, clock(), files, voice, clientMessageId, wanted, stored = scheduleOutbox)
        // Only one still in the queue shows again, now as waiting.
        if (result is ApiResult.NetworkError) onTheirWay.update { it - clientMessageId }
        return result
    }

    override suspend fun sendRewind(text: String, fromId: Long): ApiResult<SendResult> =
        call { it.sendText(sessionId, text, rewindFrom = fromId) }

    override suspend fun dropFrom(fromId: Long) = copy.dropFrom(serverId, sessionId, fromId)

    override suspend fun downloadTo(fileId: String, target: File): ApiResult<DownloadedFileInfo> =
        call { it.downloadFileTo(fileId, target) }

    override val queued: Flow<List<QueuedMessage>> =
        combine(outbox.observe(serverId, sessionId), onTheirWay, sender.sending) { rows, shown, sending ->
            // Once on the server it is not on its way: taken back to be edited, it does show.
            val arrived = rows.filter { it.onServer }.mapNotNull { it.clientMessageId }.toSet()
            if (shown.any { it in arrived }) onTheirWay.update { it - arrived }
            rows.filter { it.onServer || it.clientMessageId !in shown }.map { it.copy(sending = it.clientMessageId in sending) }
        }
            .distinctUntilChanged()

    override suspend fun tellsRead(): Boolean? {
        val server = servers.get(serverId) ?: return null
        val api = manager.api(server) ?: return null
        return (manager.can(server, api, Me.MESSAGE_QUEUE) as? ApiResult.Ok)?.value
    }

    override suspend fun beginEdit(clientMessageId: String): QueueEditor.Edit = editor.begin(serverId, sessionId, clientMessageId)

    override suspend fun saveEdit(clientMessageId: String, text: String): Boolean = editor.save(serverId, sessionId, clientMessageId, text)

    override fun cancelEdit() = editor.cancel(serverId, sessionId)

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

    override suspend fun role(): String? = (call { it.me() } as? ApiResult.Ok)?.value?.user?.role

    override suspend fun delete(consolidate: Boolean?): ApiResult<Boolean> = call { it.deleteSession(sessionId, consolidate) }

    override suspend fun rename(title: String): Session? =
        (renameSession(serverId, sessionId, title) as? ServerResult.Ok)?.value?.session

    override suspend fun markUnread(): Boolean = setUnread(serverId, sessionId, true) is ServerResult.Ok

    /**
     * Opening reads the session: a mark waiting for network decides over the cached count, so
     * one marked unread offline is marked read again. Read is sent as a state, so without
     * network it waits too and replaces the unread mark instead of being lost.
     */
    override suspend fun markOpened() {
        if (readsUnread()) setUnread(serverId, sessionId, false)
    }

    /** A mark waiting for network decides over the cached count, as in [markOpened]. */
    override suspend fun readsUnread(): Boolean {
        val waiting = pendingUnreads.first().firstOrNull { it.serverId == serverId && it.sessionId == sessionId }?.unread
        return waiting ?: ((session()?.unread ?: 0) > 0)
    }

    /** A session just created may not be in the list yet: its agent is known once it is. */
    override suspend fun devices(): List<UserDevice>? {
        val agentId = cached.mapNotNull { all -> all.firstOrNull { it.serverId == serverId && it.session.id == sessionId } }.first().session.agentId
        return manager.devicesOf(servers.get(serverId), agentId)
    }

    override suspend fun chosenDevices(): Set<String>? = (call { it.sessionDevices(sessionId) } as? ApiResult.Ok)?.value?.toSet()

    override suspend fun chooseDevices(ids: Set<String>): Set<String>? =
        (call { it.chooseSessionDevices(sessionId, ids.toList()) } as? ApiResult.Ok)?.value?.toSet()

    /** A server no longer paired (or removed) has no device token to call with. */
    private suspend fun <T> call(block: suspend (InakiApi) -> ApiResult<T>): ApiResult<T> {
        val api = servers.get(serverId)?.let(manager::api) ?: return HttpErrors.noToken()
        return block(api)
    }
}
