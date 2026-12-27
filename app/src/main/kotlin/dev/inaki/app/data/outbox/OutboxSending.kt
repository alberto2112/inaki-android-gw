package dev.inaki.app.data.outbox

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.HttpErrors
import dev.inaki.core.api.Me
import dev.inaki.core.api.Message
import dev.inaki.core.outbox.Outbox
import dev.inaki.core.outbox.OutboxSender
import dev.inaki.core.outbox.QueuedMessage
import dev.inaki.core.outbox.sendQueued
import dev.inaki.core.servers.MessageCache
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerRepository
import dev.inaki.core.servers.SessionSync
import java.time.Instant

/** The app's [OutboxSender]: over each server's API, with the device copy of its sessions around it. */
fun outboxSender(
    servers: ServerRepository,
    manager: ServerManager,
    outbox: Outbox,
    messages: MessageCache,
    sync: SessionSync,
    refused: suspend (QueuedMessage, ApiResult.HttpError) -> Unit = { _, _ -> },
) = OutboxSender(
    outbox,
    receive = sync::catchUp,
    sent = { message, result ->
        val id = result.messageId
        if (message.files.isNotEmpty()) {
            // The server's copy of a file or a voice note is not what was sent: ask for it. Missing
            // it now loses nothing: the next catch-up brings it.
            sync.catchUp(message.serverId, message.sessionId)
        } else if (id != null) {
            val sent = Message(
                id, "user", message.text, Instant.ofEpochMilli(message.createdAt).toString(),
                clientMessageId = message.clientMessageId,
            )
            messages.keepSent(message.serverId, message.sessionId, sent)
        }
    },
    refused = refused,
) { message ->
    val server = servers.get(message.serverId)
    val api = server?.let(manager::api) ?: return@OutboxSender HttpErrors.noToken()
    when (val takesId = manager.can(server, api, Me.CLIENT_MESSAGE_ID)) {
        is ApiResult.Ok -> api.sendQueued(outbox, message, withId = takesId.value)
        is ApiResult.HttpError -> takesId
        is ApiResult.NetworkError -> takesId
    }
}
