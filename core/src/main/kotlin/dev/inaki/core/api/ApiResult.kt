package dev.inaki.core.api

import java.io.IOException

sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>

    /**
     * The server's stable `{error, detalle}` envelope. The app decides by [error], never by
     * [detail]. [pending] comes with `409 sin_consolidar`; [retryAfterSeconds] with `429`.
     */
    data class HttpError(
        val status: Int,
        val error: String,
        val detail: String,
        val pending: Int? = null,
        val retryAfterSeconds: Long? = null,
    ) : ApiResult<Nothing>

    data class NetworkError(val cause: IOException) : ApiResult<Nothing>

    companion object {
        /** Server class for a device token that no longer authenticates. */
        const val NOT_AUTHENTICATED = "no_autenticado"

        /**
         * Same class the server uses for a malformed request. The client returns it, without
         * sending anything, for input the server would reject anyway (empty message, an id
         * that is not a single path segment).
         */
        const val INVALID_REQUEST = "solicitud_invalida"

        /** Client-side class: the body was not the expected JSON (proxy page, broken payload). */
        const val UNPARSEABLE_RESPONSE = "unparseable_response"
    }
}
