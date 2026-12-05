package dev.inaki.core.api

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.Response

/** Shared mapping from HTTP responses to [ApiResult.HttpError], for JSON calls and SSE streams. */
object HttpErrors {
    private val ID = Regex("^[A-Za-z0-9_-]{1,128}$")

    /**
     * Server ids (session ULID-like hex, `token_urlsafe` file ids, `eph_id`) are all
     * `[A-Za-z0-9_-]`. Anything else could add or climb path segments (`/`, `..`).
     */
    fun isValidId(id: String): Boolean = ID.matches(id)

    /** The `{error, detalle}` envelope of a non-2xx response; reads (and consumes) its body. */
    fun from(response: Response): ApiResult.HttpError {
        val retryAfter = response.header("Retry-After")?.trim()?.toLongOrNull()
        val envelope = try {
            Json.parseToJsonElement(response.body.string()).jsonObject
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        val error = envelope?.string("error")
            ?: return unparseable(response.code).copy(retryAfterSeconds = retryAfter)
        return ApiResult.HttpError(
            status = response.code,
            error = error,
            detail = envelope.string("detalle").orEmpty(),
            pending = (envelope["pendientes"] as? JsonPrimitive)?.intOrNull,
            retryAfterSeconds = retryAfter,
        )
    }

    fun unparseable(status: Int) =
        ApiResult.HttpError(status, ApiResult.UNPARSEABLE_RESPONSE, "Unexpected response body.")

    fun noToken() = ApiResult.HttpError(401, ApiResult.NOT_AUTHENTICATED, "No device token stored.")

    /** A queued message's kept file is gone or damaged: it cannot be sent as written. */
    fun attachmentLost() = ApiResult.HttpError(410, ATTACHMENT_LOST, "A file kept for this message is gone.")

    const val ATTACHMENT_LOST = "attachment_lost"

    fun invalid(detail: String) = ApiResult.HttpError(422, ApiResult.INVALID_REQUEST, detail)

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
