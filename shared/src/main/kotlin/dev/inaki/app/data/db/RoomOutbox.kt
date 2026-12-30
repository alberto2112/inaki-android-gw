package dev.inaki.app.data.db

import dev.inaki.app.data.outbox.AttachmentVault
import dev.inaki.core.api.Upload
import dev.inaki.core.outbox.Outbox
import dev.inaki.core.outbox.QueuedFile
import dev.inaki.core.outbox.QueuedMessage
import dev.inaki.core.outbox.QueuedParts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * [Outbox] in the encrypted database: what waits to be sent is not kept in the clear.
 * The files of a queued message (S16) are sealed in [vault]; their keys stay in the database.
 */
class RoomOutbox(db: InakiDaos, private val vault: AttachmentVault) : Outbox {
    private val dao = db.outboxDao()

    override fun observe(serverId: String, sessionId: String): Flow<List<QueuedMessage>> =
        combine(dao.observe(serverId, sessionId), dao.observeFiles(serverId, sessionId)) { rows, files ->
            val byMessage = files.groupBy { it.messageId }
            rows.map { it.toQueued(byMessage[it.id].orEmpty()) }
        }

    override suspend fun add(
        serverId: String,
        sessionId: String,
        text: String,
        now: Long,
        files: List<Upload>,
        voice: Upload?,
        clientMessageId: String,
    ): QueuedMessage {
        val uploads = files.map { it to false } + listOfNotNull(voice?.let { it to true })
        val sealed = mutableListOf<OutboxFileEntity>()
        try {
            withContext(Dispatchers.IO) {
                uploads.forEachIndexed { position, (upload, isVoice) ->
                    val kept = vault.seal(upload.body)
                    sealed += OutboxFileEntity(
                        messageId = 0,
                        position = position,
                        fileName = upload.fileName,
                        mimeType = upload.mimeType,
                        voice = isVoice,
                        blob = kept.blob,
                        key = kept.key,
                        size = kept.size,
                    )
                }
            }
            val row = OutboxEntity(serverId = serverId, sessionId = sessionId, text = text, createdAt = now, clientMessageId = clientMessageId)
            val id = dao.insertWithFiles(row, sealed)
            return row.copy(id = id).toQueued(sealed)
        } catch (failure: Throwable) {
            // Nothing half kept: a file that could not be read leaves no message and no blobs.
            sealed.forEach { vault.delete(it.blob) }
            throw failure
        }
    }

    override suspend fun parts(id: Long): QueuedParts? = withContext(Dispatchers.IO) {
        val files = dao.files(id)
        val opened = files.map { file ->
            val body = vault.open(file.blob, file.key, file.mimeType, file.size) ?: return@withContext null
            file to Upload(file.fileName, file.mimeType, body)
        }
        QueuedParts(opened.filterNot { it.first.voice }.map { it.second }, opened.firstOrNull { it.first.voice }?.second)
    }

    /** The messages of every session that no server has, waiting or refused, without their files. */
    fun observeUnsent(): Flow<List<QueuedMessage>> = dao.observeUnsent().map { rows -> rows.map { it.toQueued(emptyList()) } }

    override suspend fun waiting(): List<QueuedMessage> {
        val rows = dao.waiting()
        val byMessage = dao.filesOf(rows.map { it.id }).groupBy { it.messageId }
        return rows.map { it.toQueued(byMessage[it.id].orEmpty()) }
    }

    /** Sent or cancelled: its files leave the device with it. */
    override suspend fun remove(id: Long) {
        val blobs = dao.files(id).map { it.blob }
        dao.delete(id)
        withContext(Dispatchers.IO) { blobs.forEach(vault::delete) }
    }

    override suspend fun confirm(serverId: String, sessionId: String, clientMessageIds: Collection<String>) =
        dao.idsOf(serverId, sessionId, clientMessageIds).forEach { remove(it) }

    override suspend fun fail(id: Long, errorClass: String) = dao.fail(id, errorClass)

    override suspend fun retry(id: Long) = dao.retry(id)

    override suspend fun delivered(serverId: String, sessionId: String, clientMessageIds: Collection<String>) {
        dao.setOnServer(serverId, sessionId, clientMessageIds, onServer = true)
    }

    override suspend fun returned(serverId: String, sessionId: String, clientMessageIds: Collection<String>): Boolean =
        dao.setOnServer(serverId, sessionId, clientMessageIds, onServer = false) > 0

    override suspend fun returnAll(serverId: String): Boolean = dao.returnAll(serverId) > 0

    override suspend fun forget(serverId: String, sessionId: String) = dao.idsOnServer(serverId, sessionId).forEach { remove(it) }

    override suspend fun rewrite(id: Long, text: String, clientMessageId: String): Boolean = dao.rewrite(id, text, clientMessageId) > 0

    override suspend fun replaced(id: Long) = dao.replaced(id)

    /** Deletes kept files whose message is gone, older than [since] (see [AttachmentVault.sweep]). */
    suspend fun sweep(since: Long) {
        val keep = dao.blobs().toSet()
        withContext(Dispatchers.IO) { vault.sweep(keep, since) }
    }

    private fun OutboxEntity.toQueued(files: List<OutboxFileEntity>) = QueuedMessage(
        id, serverId, sessionId, text, createdAt, failure,
        files.map { QueuedFile(it.fileName, it.mimeType, it.voice) },
        clientMessageId, onServer = onServer, replaces = replaces,
    )
}
