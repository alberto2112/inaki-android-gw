package dev.inaki.app.data.outbox

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.HttpErrors
import dev.inaki.core.api.Me
import dev.inaki.core.api.Message
import dev.inaki.core.api.SendResult
import dev.inaki.core.api.SendState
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
                delivery = result.delivery,
            )
            messages.keepSent(message.serverId, message.sessionId, sent)
        }
    },
    refused = refused,
) { message ->
    val server = servers.get(message.serverId)
    val api = server?.let(manager::api) ?: return@OutboxSender HttpErrors.noToken()
    val takesId = when (val answer = manager.can(server, api, Me.CLIENT_MESSAGE_ID)) {
        is ApiResult.Ok -> answer.value
        is ApiResult.HttpError -> return@OutboxSender answer
        is ApiResult.NetworkError -> return@OutboxSender answer
    }
    // Known by now: asked together with the other one.
    val queues = (manager.can(server, api, Me.MESSAGE_QUEUE) as? ApiResult.Ok)?.value == true
    message.replaces?.let { original ->
        if (queues) {
            // The original may have reached the server, its answer lost. Read already, there is
            // nothing to take back: the edited one still says what the person wants to say.
            val gone = api.withdraw(message.sessionId, listOf(original))
            if (gone is ApiResult.NetworkError) return@OutboxSender gone
            if (gone is ApiResult.HttpError && (gone.status == 429 || gone.status >= 500)) return@OutboxSender gone
        }
        outbox.replaced(message.id)
    }
    when (val sent = api.sendQueued(outbox, message, withId = takesId)) {
        is ApiResult.Ok -> ApiResult.Ok(sent.value.copy(delivery = if (queues) sent.value.unread() else null))
        else -> sent
    }
}

/** Why the agent has not read a message the server just took. An older server never says when it does. */
private fun SendResult.unread(): String? = delivery ?: when (state) {
    SendState.QUEUED -> Message.QUEUED
    SendState.DEPOSITED -> Message.DEPOSITED
    else -> null
}
