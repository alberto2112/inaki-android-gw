package dev.inaki.core.events

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.HttpErrors
import dev.inaki.core.sse.SseSignal
import dev.inaki.core.sse.openSse
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

sealed interface StreamUpdate {
    data object Connected : StreamUpdate
    data class Event(val event: ServerEvent) : StreamUpdate

    /** The connection ended; the next attempt starts in [retryInMillis]. */
    data class Disconnected(val retryInMillis: Long, val reason: ApiResult<Nothing>?) : StreamUpdate

    /** The device token no longer works (revoked or unlinked). The stream stops for good. */
    data class Unauthorized(val error: ApiResult.HttpError) : StreamUpdate
}

/**
 * A server's `/v1/events` SSE connection that reconnects forever with [backoff], resuming
 * from the last durable `seq` with `Last-Event-ID` (diseño §9). It only stops on a 401.
 */
class EventStream(
    private val baseUrl: HttpUrl,
    private val client: OkHttpClient,
    private val token: suspend () -> String?,
    private val backoff: Backoff = Backoff(),
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    fun updates(lastEventId: Long?): Flow<StreamUpdate> = flow {
        var last = lastEventId
        var attempt = 0
        while (true) {
            val bearer = token()
            if (bearer == null) {
                emit(StreamUpdate.Unauthorized(HttpErrors.noToken()))
                return@flow
            }
            var failure: ApiResult<Nothing>? = null
            openSse(client, request(bearer, last)).collect { signal ->
                when (signal) {
                    SseSignal.Opened -> {
                        attempt = 0
                        emit(StreamUpdate.Connected)
                    }
                    is SseSignal.Frame -> {
                        val event = ServerEvents.parse(signal.type, signal.data, signal.id)
                        event.seq?.let { last = it }
                        emit(StreamUpdate.Event(event))
                    }
                    is SseSignal.Failed -> failure = signal.error
                }
            }
            val reason = failure
            if (reason is ApiResult.HttpError && reason.status == 401) {
                emit(StreamUpdate.Unauthorized(reason))
                return@flow
            }
            var wait = backoff.delayFor(attempt++)
            if (reason is ApiResult.HttpError) {
                reason.retryAfterSeconds?.let { wait = maxOf(wait, it * 1_000) }
            }
            emit(StreamUpdate.Disconnected(wait, reason))
            sleep(wait)
        }
    }

    private fun request(bearer: String, last: Long?): Request = Request.Builder()
        .url(baseUrl.newBuilder().addPathSegment("v1").addPathSegment("events").build())
        .header("Authorization", "Bearer $bearer")
        .header("Accept", "text/event-stream")
        .apply { last?.let { header("Last-Event-ID", it.toString()) } }
        .get()
        .build()
}
