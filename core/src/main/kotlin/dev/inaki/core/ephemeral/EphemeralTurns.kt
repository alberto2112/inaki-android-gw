package dev.inaki.core.ephemeral

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.HttpErrors
import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.Message
import dev.inaki.core.api.TurnState
import dev.inaki.core.api.Upload
import dev.inaki.core.sse.SseSignal
import dev.inaki.core.sse.openSse
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.SecureRandom
import java.util.Base64

/** One ephemeral turn: the whole conversation travels with it, the server keeps nothing (D-1). */
data class EphemeralTurn(
    val agentId: String,
    val ephId: String,
    /** Previous messages, as the `final` events returned them. */
    val history: List<Message>,
    /** The `estado` of the previous `final`; null on the first turn. */
    val state: TurnState?,
    val text: String?,
    /** The devices chosen in this chat, besides this one. Only for a server that knows them ([dev.inaki.core.api.Me.DEVICE_TOOLSETS]). */
    val deviceIds: List<String> = emptyList(),
)

/** What `POST /v1/ephemeral/turn` streams back (`efimeros.py`). The last one is terminal. */
sealed interface EphemeralEvent {
    data object Started : EphemeralEvent
    data object Thinking : EphemeralEvent
    data class Intermediate(val text: String) : EphemeralEvent
    data class ToolStarted(val name: String) : EphemeralEvent
    data class ToolFinished(val name: String, val ok: Boolean?) : EphemeralEvent

    /** A turn was already running: this message joined it, and its outcome arrives on that turn's stream. */
    data object Queued : EphemeralEvent

    data class Final(
        val reply: String,
        /** Every new message of the turn (user, tool trail, assistant): append to the history. */
        val newMessages: List<Message>,
        val state: TurnState,
        /** Text that arrived too late to be part of the turn; offer it back to the user. */
        val notIncorporated: String?,
        /** Only on the first turn of the conversation. */
        val title: String?,
    ) : EphemeralEvent

    data class Failed(val errorClass: String, val notIncorporated: String?) : EphemeralEvent

    /** Refused before streaming (validation, auth, limits): nothing ran. */
    data class Rejected(val error: ApiResult<Nothing>) : EphemeralEvent

    /** The stream ended without an outcome; [error] is null when it simply closed. */
    data class Interrupted(val error: ApiResult<Nothing>?) : EphemeralEvent
}

object EphemeralIds {
    private val PATTERN = Regex("^[A-Za-z0-9_-]{8,64}$")
    private val random = SecureRandom()

    /** 128 random bits, base64url: 22 characters inside the server's `eph_id` pattern. */
    fun newId(): String = ByteArray(16).also(random::nextBytes).let {
        Base64.getUrlEncoder().withoutPadding().encodeToString(it)
    }

    fun isValid(id: String): Boolean = PATTERN.matches(id)
}

/** Client for `POST /v1/ephemeral/turn`. Never retried: a POST that may have run is not replayed. */
class EphemeralTurns(
    private val baseUrl: HttpUrl,
    private val client: OkHttpClient,
    private val token: suspend () -> String?,
) {
    fun send(turn: EphemeralTurn, files: List<Upload> = emptyList(), voice: Upload? = null): Flow<EphemeralEvent> {
        val text = turn.text?.takeIf { it.isNotBlank() }
        val refusal = when {
            !EphemeralIds.isValid(turn.ephId) -> HttpErrors.invalid("Invalid eph_id.")
            text == null && files.isEmpty() && voice == null ->
                HttpErrors.invalid("The message needs text, a file or a voice note.")
            voice != null && files.isNotEmpty() -> HttpErrors.invalid("A voice note cannot be combined with files.")
            else -> null
        }
        if (refusal != null) return flowOf(EphemeralEvent.Rejected(refusal))
        val datos = datos(turn, text)

        return flow {
            val bearer = token()
            if (bearer == null) {
                emit(EphemeralEvent.Rejected(HttpErrors.noToken()))
                return@flow
            }
            val request = Request.Builder()
                .url(baseUrl.newBuilder().addPathSegment("v1").addPathSegment("ephemeral").addPathSegment("turn").build())
                .header("Authorization", "Bearer $bearer")
                .header("Accept", "text/event-stream")
                .post(body(datos, files, voice))
                .build()
            var terminal = false
            openSse(client, request).collect { signal ->
                if (terminal) return@collect
                val event = when (signal) {
                    SseSignal.Opened -> null
                    is SseSignal.Frame -> parse(signal.type, signal.data)
                    is SseSignal.Failed -> when (val error = signal.error) {
                        is ApiResult.HttpError -> EphemeralEvent.Rejected(error)
                        else -> EphemeralEvent.Interrupted(error)
                    }
                } ?: return@collect
                terminal = event.isTerminal()
                emit(event)
            }
            if (!terminal) emit(EphemeralEvent.Interrupted(null))
        }
    }

    private fun datos(turn: EphemeralTurn, text: String?): String = InakiApi.JSON.encodeToString(
        kotlinx.serialization.json.JsonObject.serializer(),
        buildJsonObject {
            put("agent_id", JsonPrimitive(turn.agentId))
            put("eph_id", JsonPrimitive(turn.ephId))
            put("historial", InakiApi.JSON.encodeToJsonElement(ListSerializer(Message.serializer()), turn.history))
            put(
                "estado",
                turn.state?.let { InakiApi.JSON.encodeToJsonElement(TurnState.serializer(), it) } ?: JsonNull,
            )
            put("texto", text?.let(::JsonPrimitive) ?: JsonNull)
            if (turn.deviceIds.isNotEmpty()) put("device_ids", JsonArray(turn.deviceIds.map(::JsonPrimitive)))
        },
    )

    private fun body(datos: String, files: List<Upload>, voice: Upload?): RequestBody {
        if (files.isEmpty() && voice == null) return datos.toRequestBody(JSON_TYPE)
        return MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            addFormDataPart("datos", datos)
            files.forEach { addFormDataPart("files[]", it.fileName, it.body) }
            voice?.let { addFormDataPart("voz", it.fileName, it.body) }
        }.build()
    }

    private fun parse(type: String, data: String): EphemeralEvent? = try {
        when (type) {
            "turn.started" -> EphemeralEvent.Started
            "turn.thinking" -> EphemeralEvent.Thinking
            "turn.intermediate" -> EphemeralEvent.Intermediate(read(Intermediate.serializer(), data).text)
            "tool.started" -> EphemeralEvent.ToolStarted(read(Tool.serializer(), data).name)
            "tool.finished" -> read(Tool.serializer(), data).let { EphemeralEvent.ToolFinished(it.name, it.ok) }
            "inflight.ack" -> EphemeralEvent.Queued
            "final" -> read(Final.serializer(), data).let {
                EphemeralEvent.Final(it.reply, it.newMessages, it.state, it.notIncorporated, it.title)
            }
            "turn.failed" -> read(Failed.serializer(), data).let {
                EphemeralEvent.Failed(it.errorClass, it.notIncorporated)
            }
            else -> null // a newer server's event: ignore it, the terminal one still arrives
        }
    } catch (_: IllegalArgumentException) {
        // An unreadable terminal event would leave the turn hanging: surface it.
        if (type == "final" || type == "turn.failed") EphemeralEvent.Interrupted(HttpErrors.unparseable(200)) else null
    }

    private fun EphemeralEvent.isTerminal() = when (this) {
        is EphemeralEvent.Queued, is EphemeralEvent.Final, is EphemeralEvent.Failed,
        is EphemeralEvent.Rejected, is EphemeralEvent.Interrupted,
        -> true
        else -> false
    }

    private fun <T> read(serializer: KSerializer<T>, data: String): T = InakiApi.JSON.decodeFromString(serializer, data)

    @Serializable
    private data class Intermediate(val text: String)

    @Serializable
    private data class Tool(val name: String, val ok: Boolean? = null)

    @Serializable
    private data class Final(
        @SerialName("respuesta") val reply: String,
        @SerialName("mensajes_nuevos") val newMessages: List<Message> = emptyList(),
        @SerialName("estado") val state: TurnState = TurnState(),
        @SerialName("no_incorporados") val notIncorporated: String? = null,
        @SerialName("titulo") val title: String? = null,
    )

    @Serializable
    private data class Failed(
        @SerialName("error_clase") val errorClass: String,
        @SerialName("no_incorporados") val notIncorporated: String? = null,
    )

    private companion object {
        val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
