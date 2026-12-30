package dev.inaki.desktop.net

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * A server takes so many requests a minute from one address, which the phone may share, and turns
 * away the rest before looking at them (`429` with `Retry-After`). They are asked again when it says,
 * instead of passing for a server that is out of reach.
 *
 * Not everything waits: a message goes back to the queue, where it is seen waiting and can be
 * cancelled, and a pairing has a limit of its own that the person has to know about.
 */
class WaitForTurn(private val sleep: (millis: Long) -> Unit = Thread::sleep) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val path = request.url.encodedPath
        val waits = !path.endsWith("/v1/pair") && !(request.method == "POST" && path.endsWith("/messages"))
        var tries = 1
        while (true) {
            val response = chain.proceed(request)
            val seconds = response.header("Retry-After")?.trim()?.toLongOrNull()
            if (response.code != TOO_MANY_REQUESTS || !waits || seconds == null || seconds > LONGEST_WAIT_S || tries++ == MAX_TRIES) return response
            response.close()
            repeat((seconds * 1_000 / STEP_MS).toInt().coerceAtLeast(1)) {
                if (chain.call().isCanceled()) throw IOException("Canceled")
                sleep(STEP_MS)
            }
        }
    }

    private companion object {
        const val TOO_MANY_REQUESTS = 429

        /** The server counts by the minute. */
        const val LONGEST_WAIT_S = 61L
        const val MAX_TRIES = 4

        /** How soon a request that nobody wants any more stops waiting. */
        const val STEP_MS = 200L
    }
}
