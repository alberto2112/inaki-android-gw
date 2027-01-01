package dev.inaki.core.api

import dev.inaki.core.devicetools.AgentToolGrant
import dev.inaki.core.devicetools.DeviceToolDeclaration
import dev.inaki.core.devicetools.DeviceToolOutcome
import dev.inaki.core.devicetools.DeviceToolset
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import okio.buffer
import okio.sink

/**
 * Typed client for one server's `/v1` (diseño §7). Every call except [pair] carries the
 * device bearer from [token]. Errors never throw: they come back as [ApiResult].
 */
class InakiApi(
    private val baseUrl: HttpUrl,
    private val client: OkHttpClient,
    /** Where response bodies are read; never the caller's thread, which may be Android's main one. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val token: suspend () -> String?,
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

    /** The folders of the sessions list ([Me.FOLDERS]), each with this server's sessions in it. */
    suspend fun folders(): ApiResult<List<RemoteFolder>> =
        call<FoldersBody>(request(url("v1", "folders")).get()).map { it.folders }

    /**
     * A new folder with an id made here, so that sending it again is safe. When the user already has
     * one with that name, the answer is that one, with its own id.
     */
    suspend fun createFolder(id: String, name: String, position: Int): ApiResult<RemoteFolder> =
        call<FolderBody>(post(url("v1", "folders"), CreateFolderBody(id, name, position))).map { it.folder }

    /** Renames or moves a folder; null leaves that as it is. */
    suspend fun changeFolder(id: String, name: String? = null, position: Int? = null): ApiResult<RemoteFolder> = withIds(id) {
        call<FolderBody>(request(url("v1", "folders", id)).patch(jsonBody(ChangeFolderBody(name, position)))).map { it.folder }
    }

    /** Its sessions stay, in no folder. Also fine when it is already gone. */
    suspend fun deleteFolder(id: String): ApiResult<Unit> = withIds(id) {
        execute(request(url("v1", "folders", id)).delete(), authenticated = true) { Unit }
    }

    /** Puts a session in a folder, or in none with null. */
    suspend fun fileSession(sessionId: String, folderId: String?): ApiResult<Unit> =
        withIds(*listOfNotNull(sessionId, folderId).toTypedArray()) {
            // Written by hand: [JSON] leaves nulls out, and here it means "in none".
            val body = JsonObject(mapOf("carpeta_id" to JsonPrimitive(folderId)))
            execute(request(url("v1", "sessions", sessionId, "folder")).put(jsonBody(body)), authenticated = true) { Unit }
        }

    /** The session's own instructions for the agent; empty if it has none. */
    suspend fun sessionInstructions(sessionId: String): ApiResult<String> = withIds(sessionId) {
        call<InstructionsBody>(request(url("v1", "sessions", sessionId, "instructions")).get()).map { it.text }
    }

    /** Sets the session's instructions (empty clears them); returns what the server kept. */
    suspend fun setSessionInstructions(sessionId: String, text: String): ApiResult<String> = withIds(sessionId) {
        call<InstructionsBody>(
            request(url("v1", "sessions", sessionId, "instructions")).put(jsonBody(InstructionsBody(text))),
        ).map { it.text }
    }

    /**
     * One page of messages, newest first. [before], [around] and [after] are mutually exclusive
     * (the server answers 422 otherwise; here the combination is refused without a request).
     */
    suspend fun messages(
        sessionId: String,
        before: Long? = null,
        limit: Int? = null,
        around: Long? = null,
        after: Long? = null,
    ): ApiResult<MessagePage> = withIds(sessionId) {
        if (listOfNotNull(before, around, after).size > 1) {
            return@withIds invalid("before, around and after cannot be combined.")
        }
        val url = url("v1", "sessions", sessionId, "messages").newBuilder().apply {
            before?.let { addQueryParameter("before", it.toString()) }
            around?.let { addQueryParameter("around", it.toString()) }
            after?.let { addQueryParameter("after", it.toString()) }
            limit?.let { addQueryParameter("limit", it.toString()) }
        }.build()
        call<MessagesBody>(request(url).get()).map { MessagePage(it.messages, it.next, it.newer) }
    }

    /** `GET /v1/files`: one page of the library, newest first unless asked otherwise. Only the set parameters are sent. */
    suspend fun listFiles(query: FilesQuery): ApiResult<FilesPage> = withIds(*listOfNotNull(query.sessionId).toTypedArray()) {
        val url = url("v1", "files").newBuilder().apply {
            query.sessionId?.let { addQueryParameter("session_id", it) }
            query.kind?.let { addQueryParameter("kind", it.wire) }
            query.origin?.let { addQueryParameter("origin", it.queryWire) }
            query.q?.takeIf { it.isNotBlank() }?.let { addQueryParameter("q", it) }
            query.before?.let { addQueryParameter("before", it) }
            query.limit?.let { addQueryParameter("limit", it.toString()) }
            if (query.order != FilesOrder.NEWEST) addQueryParameter("order", query.order.wire)
            query.afterFile?.let { addQueryParameter("after_file", it) }
        }.build()
        call<FilesBody>(request(url).get()).map { FilesPage(it.files, it.next) }
    }

    /**
     * Sends a text message. With [rewindFrom] (a message id of the session) the server first erases
     * that message and every later one, then runs the turn: one request, `rebobinar_desde`.
     * [clientMessageId] only for a server that takes it ([Me.CLIENT_MESSAGE_ID]): another refuses it.
     */
    suspend fun sendText(
        sessionId: String,
        text: String,
        rewindFrom: Long? = null,
        clientMessageId: String? = null,
    ): ApiResult<SendResult> =
        withIds(sessionId) {
            call<SendBody>(post(url("v1", "sessions", sessionId, "messages"), TextBody(text, rewindFrom, clientMessageId))).map { it.toResult() }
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
        rewindFrom: Long? = null,
        clientMessageId: String? = null,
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
            rewindFrom?.let { addFormDataPart("rebobinar_desde", it.toString()) }
            clientMessageId?.let { addFormDataPart("client_message_id", it) }
        }.build()
        call<SendBody>(request(url("v1", "sessions", sessionId, "messages")).post(body)).map { it.toResult() }
    }

    /**
     * Takes back messages the agent has not read, the first of them to be edited
     * ([Me.MESSAGE_QUEUE]). All or nothing for that one: `409 mensaje_entregado` when it was read.
     * Returns the ones taken back; one the server does not have counts, so asking again is safe.
     */
    suspend fun withdraw(sessionId: String, clientMessageIds: List<String>): ApiResult<List<String>> = withIds(sessionId) {
        call<WithdrawnBody>(post(url("v1", "sessions", sessionId, "messages", "withdraw"), WithdrawRequest(clientMessageIds))).map { it.withdrawn }
    }

    suspend fun cancel(sessionId: String): ApiResult<Boolean> = withIds(sessionId) {
        call<CancelBody>(request(url("v1", "sessions", sessionId, "cancel")).post(EMPTY_JSON)).map { it.cancelled }
    }

    /**
     * Sets whether the session reads as unread (`PUT .../unread`): a state, not a toggle, so
     * sending it again is harmless. Returns the session's unread count.
     */
    suspend fun setUnread(sessionId: String, unread: Boolean): ApiResult<Int> = withIds(sessionId) {
        call<ReadBody>(request(url("v1", "sessions", sessionId, "unread")).put(jsonBody(UnreadRequest(unread)))).map { it.unread }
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

    /**
     * Streams a file into [target] without holding it in memory (the media cache path). On any
     * failure the target may hold a partial body: the caller discards it.
     */
    suspend fun downloadFileTo(fileId: String, target: File): ApiResult<DownloadedFileInfo> = withIds(fileId) {
        execute(request(url("v1", "files", fileId)).get(), authenticated = true) { response ->
            val written = target.sink().buffer().use { it.writeAll(response.body.source()) }
            DownloadedFileInfo(
                mimeType = response.body.contentType()?.toString(),
                fileName = ContentDisposition.fileName(response.header("Content-Disposition")),
                size = written,
            )
        }
    }

    /**
     * Streams `GET /v1/files/{id}/thumb` into [target] like [downloadFileTo]. A 404 (a video or
     * document, a missing or foreign file) is the normal "no thumbnail" answer: `Ok(null)`, and
     * [target] is not written.
     */
    suspend fun downloadThumbnailTo(fileId: String, target: File): ApiResult<DownloadedFileInfo?> = withIds(fileId) {
        val result = execute(request(url("v1", "files", fileId, "thumb")).get(), authenticated = true) { response ->
            val written = target.sink().buffer().use { it.writeAll(response.body.source()) }
            DownloadedFileInfo(
                mimeType = response.body.contentType()?.toString(),
                fileName = ContentDisposition.fileName(response.header("Content-Disposition")),
                size = written,
            )
        }
        if (result is ApiResult.HttpError && result.status == 404) ApiResult.Ok(null) else result
    }

    /**
     * `GET /v1/agents/{id}/avatar`. With [etag] (the version the caller already holds) the request is
     * conditional: `304` comes back as [AvatarDownload.NotModified] and [target] is not touched. A 404
     * (no avatar, or the agent is not visible) is `Ok(null)`. A fresh body is written to a sibling
     * `.part` file and renamed over [target] only once complete, so a failed download never leaves a
     * truncated avatar.
     */
    suspend fun downloadAgentAvatarTo(agentId: String, target: File, etag: String?): ApiResult<AvatarDownload?> =
        withIds(agentId) {
            val builder = request(url("v1", "agents", agentId, "avatar")).get()
            if (etag != null) builder.header("If-None-Match", "\"$etag\"")
            val result = execute(builder, authenticated = true) { response ->
                val version = response.header("ETag")?.removePrefix("W/")?.trim('"')?.takeIf { it.isNotEmpty() }
                    ?: throw IllegalArgumentException("Avatar response without ETag.")
                val part = File(target.parentFile, target.name + ".part")
                try {
                    part.sink().buffer().use { it.writeAll(response.body.source()) }
                    if (!part.renameTo(target)) throw IOException("Cannot move the avatar into place.")
                } finally {
                    part.delete()
                }
                AvatarDownload.Fresh(version, target.length()) as AvatarDownload
            }
            when {
                result is ApiResult.HttpError && result.status == 404 -> ApiResult.Ok(null)
                result is ApiResult.HttpError && result.status == 304 -> ApiResult.Ok(AvatarDownload.NotModified)
                else -> result
            }
        }

    /**
     * `PUT /v1/agents/{id}/avatar` with the raw image bytes as body (operators only). Returns the new
     * version. Failures keep the server's `{error, detalle}`; [AvatarProblem.of] names the ones the UI shows.
     */
    suspend fun uploadAgentAvatar(agentId: String, bytes: ByteArray, mime: String): ApiResult<String> =
        withIds(agentId) {
            val body = bytes.toRequestBody(mime.toMediaType())
            call<AvatarVersionBody>(request(url("v1", "agents", agentId, "avatar")).put(body)).map { it.avatar }
        }

    /** `DELETE /v1/agents/{id}/avatar` (operators only; `204`). */
    suspend fun deleteAgentAvatar(agentId: String): ApiResult<Unit> = withIds(agentId) {
        execute(request(url("v1", "agents", agentId, "avatar")).delete(), authenticated = true) { Unit }
    }

    /**
     * Declares the tools of this device and what it grants each agent of the server, as one snapshot
     * that replaces everything announced before (client-declared-tools S1, S2). Of a grant only the
     * tools and the sharing flag travel: the other flags stay on the device. A server older than this
     * contract answers 404 or 405.
     */
    suspend fun announceToolset(toolset: DeviceToolset, name: String, grants: Map<String, AgentToolGrant>): ApiResult<AgentToolsAnswer> =
        call<ToolsetResponse>(
            request(url("v1", "device", "toolset")).put(
                jsonBody(
                    ToolsetBody(
                        toolset.platform,
                        name,
                        toolset.tools,
                        grants.mapValues { (_, grant) ->
                            AgentGrantBody(grant.tools.map { it.wire }.sorted(), grant.sharedWithOperators)
                        },
                    ),
                ),
            ),
        ).map { answer ->
            AgentToolsAnswer(
                accepted = answer.agents.mapValues { it.value.tools.toSet() },
                ignoredAgents = answer.ignored.agents,
            )
        }

    /**
     * The user's devices, this one first, with what each grants the agent ([Me.DEVICE_TOOLSETS]),
     * and then the ones other operators share with that agent, each with its [UserDevice.owner].
     * Only a server with [Me.DEVICE_REMOVAL] lists them without an agent.
     */
    suspend fun devices(agentId: String? = null): ApiResult<List<UserDevice>> = withIds(*listOfNotNull(agentId).toTypedArray()) {
        val url = url("v1", "devices").newBuilder().apply { agentId?.let { addQueryParameter("agent_id", it) } }.build()
        call<DevicesBody>(request(url).get()).map { it.devices + it.shared }
    }

    /** Unlinks a device of the user, this one too ([Me.DEVICE_REMOVAL]): its token stops working at once. */
    suspend fun removeDevice(deviceId: String): ApiResult<Unit> = withIds(deviceId) {
        execute(request(url("v1", "devices", deviceId)).delete(), authenticated = true) { Unit }
    }

    /** The devices chosen in a session, besides the one that writes. */
    suspend fun sessionDevices(sessionId: String): ApiResult<List<String>> = withIds(sessionId) {
        call<DeviceIdsBody>(request(url("v1", "sessions", sessionId, "devices")).get()).map { it.ids }
    }

    /** Replaces them. One that is neither the user's nor shared with them is refused (`404 dispositivo_no_encontrado`) and changes nothing. */
    suspend fun chooseSessionDevices(sessionId: String, deviceIds: List<String>): ApiResult<List<String>> = withIds(sessionId) {
        call<DeviceIdsBody>(request(url("v1", "sessions", sessionId, "devices")).put(jsonBody(DeviceIdsBody(deviceIds)))).map { it.ids }
    }

    /**
     * Clears what an older server keeps from a previous announce, which survives disconnects there
     * (S11): one with a flat set takes an empty one, and one that retired it answers 410 and
     * forgets what this device had granted.
     */
    suspend fun clearLegacyDeviceTools(): ApiResult<Unit> {
        val cleared = execute(request(url("v1", "device", "tools")).put(jsonBody(LegacyToolsBody(emptyList()))), authenticated = true) { Unit }
        return if (cleared is ApiResult.HttpError && cleared.status == 410) ApiResult.Ok(Unit) else cleared
    }

    /** Answers a `device.tool_call` (S3). `404 llamada_desconocida` / `409 llamada_resuelta` come back typed. */
    suspend fun answerDeviceToolCall(callId: String, outcome: DeviceToolOutcome): ApiResult<Unit> = withIds(callId) {
        val target = url("v1", "device", "tool-calls", callId)
        val answer = when (outcome) {
            is DeviceToolOutcome.Ok -> post(target, ToolAnswerBody(status = "ok", result = outcome.result))
            is DeviceToolOutcome.Error -> post(target, ToolAnswerBody(status = "error", error = outcome.error, detail = outcome.detail))
            // A capture goes up as the raw image (capture-tools S5).
            is DeviceToolOutcome.Image ->
                request(target.newBuilder().addPathSegment("image").build()).post(outcome.jpeg.toRequestBody("image/jpeg".toMediaType()))
        }
        execute(answer, authenticated = true) { Unit }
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
        if (ids.all(HttpErrors::isValidId)) block() else invalid("Invalid identifier.")

    private fun invalid(detail: String) = HttpErrors.invalid(detail)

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
            val bearer = token() ?: return HttpErrors.noToken()
            builder.header("Authorization", "Bearer $bearer")
        }
        // The body is read here, not by OkHttp: keep it off the caller's (main) thread.
        return withContext(io) {
            try {
                client.newCall(builder.build()).executeAsync().use { response ->
                    if (!response.isSuccessful) return@use HttpErrors.from(response)
                    try {
                        ApiResult.Ok(read(response))
                    } catch (_: SerializationException) {
                        HttpErrors.unparseable(response.code)
                    } catch (_: IllegalArgumentException) {
                        HttpErrors.unparseable(response.code)
                    }
                }
            } catch (e: IOException) {
                ApiResult.NetworkError(e)
            }
        }
    }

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
    private data class FoldersBody(@SerialName("carpetas") val folders: List<RemoteFolder>)

    @Serializable
    private data class FolderBody(@SerialName("carpeta") val folder: RemoteFolder)

    @Serializable
    private data class CreateFolderBody(
        @SerialName("carpeta_id") val id: String,
        @SerialName("nombre") val name: String,
        @SerialName("posicion") val position: Int,
    )

    @Serializable
    private data class ChangeFolderBody(
        @SerialName("nombre") val name: String?,
        @SerialName("posicion") val position: Int?,
    )

    @Serializable
    private data class InstructionsBody(@SerialName("instrucciones") val text: String)

    @Serializable
    private data class TextBody(
        @SerialName("texto") val text: String,
        @SerialName("rebobinar_desde") val rewindFrom: Long? = null,
        @SerialName("client_message_id") val clientMessageId: String? = null,
    )

    @Serializable
    private data class AgentGrantBody(
        val tools: List<String>,
        @SerialName("shared_with_operators") val sharedWithOperators: Boolean,
    )

    @Serializable
    private data class ToolsetBody(
        val platform: String,
        val name: String,
        val tools: List<DeviceToolDeclaration>,
        val agents: Map<String, AgentGrantBody>,
    )

    @Serializable
    private data class IgnoredBody(val agents: List<String> = emptyList())

    @Serializable
    private data class ToolsetResponse(
        val agents: Map<String, AgentGrantBody> = emptyMap(),
        val ignored: IgnoredBody = IgnoredBody(),
    )

    @Serializable
    private data class DevicesBody(
        val devices: List<UserDevice>,
        @SerialName("shared_devices") val shared: List<UserDevice> = emptyList(),
    )

    @Serializable
    private data class DeviceIdsBody(@SerialName("device_ids") val ids: List<String>)

    @Serializable
    private data class LegacyToolsBody(val tools: List<String>)

    @Serializable
    private data class ToolAnswerBody(
        val status: String,
        val result: JsonObject? = null,
        val error: String? = null,
        val detail: String? = null,
    )

    @Serializable
    private data class ReadRequest(val seq: Long)

    @Serializable
    private data class WithdrawRequest(@SerialName("client_message_ids") val clientMessageIds: List<String>)

    @Serializable
    private data class WithdrawnBody(@SerialName("retirados") val withdrawn: List<String>)

    @Serializable
    private data class UnreadRequest(@SerialName("no_leida") val unread: Boolean)

    @Serializable
    private data class AvatarVersionBody(val avatar: String)

    @Serializable
    private data class SessionsBody(@SerialName("sesiones") val sessions: List<Session>)

    @Serializable
    private data class SessionBody(@SerialName("sesion") val session: Session)

    @Serializable
    private data class MessagesBody(
        @SerialName("mensajes") val messages: List<Message>,
        @SerialName("siguiente") val next: Long? = null,
        @SerialName("recientes") val newer: Long? = null,
    )

    @Serializable
    private data class FilesBody(
        @SerialName("ficheros") val files: List<LibraryFile>,
        @SerialName("siguiente") val next: String? = null,
    )

    @Serializable
    private data class SendBody(
        @SerialName("estado") val state: String,
        @SerialName("adjuntos") val attachments: List<Attachment> = emptyList(),
        @SerialName("aviso") val warning: String? = null,
        @SerialName("mensaje_id") val messageId: Long? = null,
        @SerialName("entrega") val delivery: String? = null,
    ) {
        fun toResult() = SendResult(SendState.fromWire(state), attachments, warning, messageId, delivery)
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
    }
}
