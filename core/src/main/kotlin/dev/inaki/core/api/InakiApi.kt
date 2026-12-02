package dev.inaki.core.api

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.serializer
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.coroutines.executeAsync
import java.io.IOException

/**
 * Typed client for one server's `/v1` (diseño §7). Every call except [pair] carries the
 * device bearer from [token]. Errors never throw: they come back as [ApiResult].
 */
class InakiApi(
    private val baseUrl: HttpUrl,
    private val client: OkHttpClient,
    private val token: () -> String?,
) {
    suspend fun pair(registrationToken: String, deviceName: String): ApiResult<Pairing> =
        call(post(url("v1", "pair"), PairBody(registrationToken, deviceName)), authenticated = false)

    suspend fun me(): ApiResult<Me> = call(request(url("v1", "me")).get())

    suspend fun listSessions(): ApiResult<List<Session>> =
        call<SessionsBody>(request(url("v1", "sessions")).get()).map { it.sessions }

    suspend fun createSession(agentId: String): ApiResult<Session> =
        call<SessionBody>(post(url("v1", "sessions"), CreateSessionBody(agentId))).map { it.session }

    suspend fun renameSession(sessionId: String, title: String): ApiResult<Session> = withIds(sessionId) {
        call<SessionBody>(
            request(url("v1", "sessions", sessionId)).patch(jsonBody(RenameBody(title))),
        ).map { it.session }
    }

    suspend fun messages(sessionId: String, before: Long? = null, limit: Int? = null): ApiResult<MessagePage> =
        withIds(sessionId) {
            val url = url("v1", "sessions", sessionId, "messages").newBuilder().apply {
                before?.let { addQueryParameter("before", it.toString()) }
                limit?.let { addQueryParameter("limit", it.toString()) }
            }.build()
            call<MessagesBody>(request(url).get()).map { MessagePage(it.messages, it.next) }
        }

    suspend fun sendText(sessionId: String, text: String): ApiResult<SendResult> = withIds(sessionId) {
        call<SendBody>(post(url("v1", "sessions", sessionId, "messages"), TextBody(text))).map { it.toResult() }
    }

    /**
     * Multipart message: optional `texto`, 0..N `files[]` and at most one `voz`. Like the
     * server, it needs at least one of them and never a voice note together with files.
     */
    suspend fun sendMultipart(
        sessionId: String,
        text: String? = null,
        files: List<Upload> = emptyList(),
        voice: Upload? = null,
    ): ApiResult<SendResult> = withIds(sessionId) {
        val usableText = text?.takeIf { it.isNotBlank() }
        if (usableText == null && files.isEmpty() && voice == null) {
            return@withIds invalid("The message needs text, a file or a voice note.")
        }
        if (voice != null && files.isNotEmpty()) {
            return@withIds invalid("A voice note cannot be combined with files.")
        }
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            usableText?.let { addFormDataPart("texto", it) }
            files.forEach { addFormDataPart("files[]", it.fileName, it.body) }
            voice?.let { addFormDataPart("voz", it.fileName, it.body) }
        }.build()
        call<SendBody>(request(url("v1", "sessions", sessionId, "messages")).post(body)).map { it.toResult() }
    }

    suspend fun cancel(sessionId: String): ApiResult<Boolean> = withIds(sessionId) {
        call<CancelBody>(request(url("v1", "sessions", sessionId, "cancel")).post(EMPTY_JSON)).map { it.cancelled }
    }

    /** Moves the read cursor; returns the session's unread count. */
    suspend fun markRead(sessionId: String, seq: Long): ApiResult<Int> = withIds(sessionId) {
        call<ReadBody>(post(url("v1", "sessions", sessionId, "read"), ReadRequest(seq))).map { it.unread }
    }

    /**
     * Deletes a session (diseño §8). [consolidate] null asks the server, which may answer
     * `409 sin_consolidar` with `pending`; true learns first (`consolidar=si`), false does not.
     * Returns whether the session was consolidated.
     */
    suspend fun deleteSession(sessionId: String, consolidate: Boolean?): ApiResult<Boolean> = withIds(sessionId) {
        val url = url("v1", "sessions", sessionId).newBuilder().apply {
            consolidate?.let { addQueryParameter("consolidar", if (it) "si" else "no") }
        }.build()
        call<DeleteBody>(request(url).delete()).map { it.consolidated }
    }

    suspend fun deleteEphemeral(ephId: String): ApiResult<Unit> = withIds(ephId) {
        execute(request(url("v1", "ephemeral", ephId)).delete(), authenticated = true) { Unit }
    }

    suspend fun downloadFile(fileId: String): ApiResult<DownloadedFile> = withIds(fileId) {
        execute(request(url("v1", "files", fileId)).get(), authenticated = true) { response ->
            DownloadedFile(
                mimeType = response.body.contentType()?.toString(),
                fileName = ContentDisposition.fileName(response.header("Content-Disposition")),
                bytes = response.body.bytes(),
            )
        }
    }

    // --- plumbing -------------------------------------------------------------------------

    /** Each argument is exactly one path segment: ids are validated first by [withIds]. */
    private fun url(vararg segments: String): HttpUrl = baseUrl.newBuilder().apply {
        segments.forEach { addPathSegment(it) }
    }.build()

    /**
     * Server ids (session ULID-like hex, `token_urlsafe` file ids, `eph_id`) are all
     * `[A-Za-z0-9_-]`. Anything else could add or climb path segments (`/`, `..`), so it is
     * rejected before a request carrying the device bearer is built.
     */
    private inline fun <T> withIds(vararg ids: String, block: () -> ApiResult<T>): ApiResult<T> =
        if (ids.all { ID.matches(it) }) block() else invalid("Invalid identifier.")

    private fun invalid(detail: String) = ApiResult.HttpError(422, ApiResult.INVALID_REQUEST, detail)

    private fun request(url: HttpUrl) = Request.Builder().url(url)

    private inline fun <reified B> post(url: HttpUrl, body: B) = request(url).post(jsonBody(body))

    private inline fun <reified B> jsonBody(body: B): RequestBody =
        JSON.encodeToString(serializer<B>(), body).toRequestBody(JSON_TYPE)

    private suspend inline fun <reified T> call(
        builder: Request.Builder,
        authenticated: Boolean = true,
    ): ApiResult<T> = decode(builder, authenticated, serializer<T>())

    private suspend fun <T> decode(builder: Request.Builder, authenticated: Boolean, type: KSerializer<T>) =
        execute(builder, authenticated) { response -> JSON.decodeFromString(type, response.body.string()) }

    private suspend fun <T> execute(
        builder: Request.Builder,
        authenticated: Boolean,
        read: (Response) -> T,
    ): ApiResult<T> {
        if (authenticated) {
            val bearer = token()
                ?: return ApiResult.HttpError(401, ApiResult.NOT_AUTHENTICATED, "No device token stored.")
            builder.header("Authorization", "Bearer $bearer")
        }
        return try {
            client.newCall(builder.build()).executeAsync().use { response ->
                if (!response.isSuccessful) return errorOf(response)
                try {
                    ApiResult.Ok(read(response))
                } catch (_: SerializationException) {
                    unparseable(response.code)
                } catch (_: IllegalArgumentException) {
                    unparseable(response.code)
                }
            }
        } catch (e: IOException) {
            ApiResult.NetworkError(e)
        }
    }

    private fun errorOf(response: Response): ApiResult.HttpError {
        val retryAfter = response.header("Retry-After")?.trim()?.toLongOrNull()
        val envelope = try {
            JSON.parseToJsonElement(response.body.string()).jsonObject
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

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun unparseable(status: Int) =
        ApiResult.HttpError(status, ApiResult.UNPARSEABLE_RESPONSE, "Unexpected response body.")

    private inline fun <T, R> ApiResult<T>.map(transform: (T) -> R): ApiResult<R> = when (this) {
        is ApiResult.Ok -> ApiResult.Ok(transform(value))
        is ApiResult.HttpError -> this
        is ApiResult.NetworkError -> this
    }

    @Serializable
    private data class PairBody(
        @SerialName("token_registro") val registrationToken: String,
        @SerialName("nombre_dispositivo") val deviceName: String,
    )

    @Serializable
    private data class CreateSessionBody(@SerialName("agent_id") val agentId: String)

    @Serializable
    private data class RenameBody(@SerialName("titulo") val title: String)

    @Serializable
    private data class TextBody(@SerialName("texto") val text: String)

    @Serializable
    private data class ReadRequest(val seq: Long)

    @Serializable
    private data class SessionsBody(@SerialName("sesiones") val sessions: List<Session>)

    @Serializable
    private data class SessionBody(@SerialName("sesion") val session: Session)

    @Serializable
    private data class MessagesBody(
        @SerialName("mensajes") val messages: List<Message>,
        @SerialName("siguiente") val next: Long? = null,
    )

    @Serializable
    private data class SendBody(
        @SerialName("estado") val state: String,
        @SerialName("adjuntos") val attachments: List<Attachment> = emptyList(),
        @SerialName("aviso") val warning: String? = null,
    ) {
        fun toResult() = SendResult(SendState.fromWire(state), attachments, warning)
    }

    @Serializable
    private data class CancelBody(@SerialName("cancelado") val cancelled: Boolean)

    @Serializable
    private data class ReadBody(@SerialName("no_leidos") val unread: Int)

    @Serializable
    private data class DeleteBody(@SerialName("consolidado") val consolidated: Boolean)

    companion object {
        /** Lenient on new fields so an older app keeps working against a newer server. */
        val JSON = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private val EMPTY_JSON = "{}".toRequestBody(JSON_TYPE)
        private val ID = Regex("^[A-Za-z0-9_-]{1,128}$")
    }
}
