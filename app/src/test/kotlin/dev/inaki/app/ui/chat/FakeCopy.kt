package dev.inaki.app.ui.chat

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Message
import dev.inaki.core.api.MessagePage
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.servers.KeptMessages
import kotlinx.coroutines.flow.MutableStateFlow

/** The device copy of one session as the real one behaves, over pages a test queues as the server's answers. */
class FakeCopy {
    val messages = MutableStateFlow(KeptMessages())
    private var drops = 0

    /** What was kept by an earlier visit, oldest first. */
    fun holds(vararg oldestFirst: Message, hasOlder: Boolean = false) {
        messages.value = KeptMessages(oldestFirst.toList(), hasOlder)
    }

    /** A catch-up answered with the server's newest page; a rewind that lands meanwhile makes it stale. */
    suspend fun catchUp(answer: suspend () -> ApiResult<MessagePage>): ApiResult<Unit> {
        val from = messages.value
        val seen = drops
        val page = when (val result = answer()) {
            is ApiResult.Ok -> result.value
            is ApiResult.HttpError -> return result
            is ApiResult.NetworkError -> return result
        }
        if (seen != drops) return ApiResult.Ok(Unit)
        val rows = page.messages.asReversed()
        val first = rows.firstOrNull()?.id ?: Long.MAX_VALUE
        val reach = maxOf(rows.lastOrNull()?.id ?: 0, from.newest ?: 0)
        val continues = first in from
        val older = if (continues) messages.value.messages.filter { it.id!! < first } else emptyList()
        messages.value = KeptMessages(
            older + rows + messages.value.messages.filter { it.id!! > reach },
            hasOlder = if (continues) from.hasOlder else page.next != null,
        )
        return ApiResult.Ok(Unit)
    }

    fun keepOlder(before: Long, page: MessagePage) {
        if (messages.value.oldest == before) messages.value = KeptMessages(page.messages.asReversed() + messages.value.messages, page.next != null)
    }

    fun dropFrom(fromId: Long) {
        drops++
        messages.value = messages.value.let { it.copy(messages = it.messages.filter { row -> row.id!! < fromId }) }
    }

    /** What the live events do to the copy before the chat is told, open or not. */
    fun apply(event: ServerEvent, sessionId: String) {
        when (event) {
            is ServerEvent.MessageCreated -> if (event.sessionId == sessionId && event.message.id != null) {
                val row = event.message
                messages.value = messages.value.let { kept ->
                    kept.copy(messages = (kept.messages.filterNot { it.id == row.id } + row).sortedBy { it.id })
                }
            }
            is ServerEvent.MessagesTruncated -> if (event.sessionId == sessionId) dropFrom(event.fromId)
            else -> Unit
        }
    }
}
