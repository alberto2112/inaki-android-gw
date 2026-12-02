package dev.inaki.core.sse

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.HttpErrors
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What one SSE connection reports, in order. The flow completes when the connection ends. */
sealed interface SseSignal {
    data object Opened : SseSignal
    data class Frame(val type: String, val data: String, val id: String?) : SseSignal

    /** Last signal of a connection that did not end cleanly. */
    data class Failed(val error: ApiResult<Nothing>) : SseSignal
}

/**
 * Silence tolerated before a stream counts as dead. The server pings every
 * `sse_heartbeat_seconds` (20 s by default), so three missed pings drop the connection.
 */
const val SSE_READ_TIMEOUT_SECONDS = 60L

/**
 * Opens one SSE connection (GET or POST). A non-2xx answer becomes [SseSignal.Failed] with the
 * server's `{error, detalle}` envelope; a transport error becomes a network error. Cancelling
 * the collector cancels the call.
 */
internal fun openSse(client: OkHttpClient, request: Request): Flow<SseSignal> = callbackFlow {
    val streaming = client.newBuilder().readTimeout(SSE_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS).build()
    val source = EventSources.createFactory(streaming).newEventSource(
        request,
        object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) {
                trySend(SseSignal.Opened)
            }

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                trySend(SseSignal.Frame(type ?: "message", data, id))
            }

            override fun onClosed(eventSource: EventSource) {
                channel.close()
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                val error: ApiResult<Nothing> = when {
                    response != null && !response.isSuccessful -> HttpErrors.from(response)
                    response != null && t !is IOException -> HttpErrors.unparseable(response.code)
                    t is IOException -> ApiResult.NetworkError(t)
                    else -> ApiResult.NetworkError(IOException(t))
                }
                trySend(SseSignal.Failed(error))
                channel.close()
            }
        },
    )
    awaitClose { source.cancel() }
}.buffer(Channel.UNLIMITED)
