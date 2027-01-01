package dev.inaki.core.events

import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.Message
import dev.inaki.core.api.Session
import dev.inaki.core.devicetools.CallAgent
import dev.inaki.core.devicetools.DeviceToolCall
import dev.inaki.core.devicetools.Requester
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/** Reads one SSE frame of `/v1/events` into a [ServerEvent]. Never throws. */
object ServerEvents {
    fun parse(type: String, data: String, id: String?): ServerEvent {
        val seq = id?.trim()?.toLongOrNull()
        return try {
            when (type) {
                "message.created" -> read(MessageCreated.serializer(), data).let {
                    ServerEvent.MessageCreated(it.sessionId, it.message, seq)
                }
                "session.created" -> ServerEvent.SessionCreated(read(SessionPayload.serializer(), data).session, seq)
                "session.updated" -> ServerEvent.SessionUpdated(read(SessionPayload.serializer(), data).session, seq)
                "session.deleted" -> ServerEvent.SessionDeleted(read(SessionRef.serializer(), data).sessionId, seq)
                "turn.finished" -> ServerEvent.TurnFinished(read(SessionRef.serializer(), data).sessionId, seq)
                "turn.failed" -> read(TurnFailed.serializer(), data).let {
                    ServerEvent.TurnFailed(it.sessionId, it.errorClass, seq)
                }
                "messages.truncated" -> read(Truncated.serializer(), data).let {
                    ServerEvent.MessagesTruncated(it.sessionId, it.fromId, seq)
                }
                "messages.taken" -> read(Queue.serializer(), data).let {
                    ServerEvent.MessagesTaken(it.sessionId, it.ids, it.clientMessageIds, seq)
                }
                "messages.withdrawn" -> read(Queue.serializer(), data).let {
                    ServerEvent.MessagesWithdrawn(it.sessionId, it.ids, it.clientMessageIds, seq)
                }
                "unread.changed" -> read(Unread.serializer(), data).let {
                    ServerEvent.UnreadChanged(it.sessionId, it.unread, seq)
                }
                "folders.changed" -> ServerEvent.FoldersChanged(seq)
                "turn.started" -> ServerEvent.TurnStarted(read(SessionRef.serializer(), data).sessionId)
                "turn.thinking" -> ServerEvent.TurnThinking(read(SessionRef.serializer(), data).sessionId)
                "turn.intermediate" -> read(Intermediate.serializer(), data).let {
                    ServerEvent.TurnIntermediate(it.sessionId, it.text)
                }
                "tool.started" -> read(Tool.serializer(), data).let { ServerEvent.ToolStarted(it.sessionId, it.name) }
                "tool.finished" -> read(Tool.serializer(), data).let {
                    ServerEvent.ToolFinished(it.sessionId, it.name, it.ok)
                }
                "inflight.ack" -> ServerEvent.InflightAck(read(SessionRef.serializer(), data).sessionId)
                "secret.notice" -> read(Intermediate.serializer(), data).let {
                    ServerEvent.SecretNotice(it.sessionId, it.text)
                }
                "device.tool_call" -> read(ToolCall.serializer(), data).let {
                    ServerEvent.DeviceToolCallRequested(
                        DeviceToolCall(
                            it.callId,
                            it.tool,
                            it.args,
                            parseInstant(it.expires),
                            it.requestedBy?.let { r -> Requester(r.id, r.name) },
                            it.agent?.let { a -> CallAgent(a.id, a.name) },
                        ),
                    )
                }
                "device.tool_cancel" -> ServerEvent.DeviceToolCallCancelled(read(ToolCancel.serializer(), data).callId)
                "resync" -> ServerEvent.Resync
                "server.restarting" -> ServerEvent.ServerRestarting
                else -> ServerEvent.Unknown(type, data, seq)
            }
        } catch (_: IllegalArgumentException) {
            // SerializationException is an IllegalArgumentException: bad JSON or missing fields.
            ServerEvent.Unknown(type, data, seq)
        }
    }

    private fun parseInstant(text: String?): Instant? =
        try {
            text?.let { OffsetDateTime.parse(it).toInstant() }
        } catch (_: DateTimeParseException) {
            null
        }

    private fun <T> read(serializer: KSerializer<T>, data: String): T = InakiApi.JSON.decodeFromString(serializer, data)

    @Serializable
    private data class ToolCancel(@SerialName("call_id") val callId: String)

    @Serializable
    private data class SessionRef(@SerialName("session_id") val sessionId: String)

    @Serializable
    private data class MessageCreated(@SerialName("session_id") val sessionId: String, val message: Message)

    @Serializable
    private data class SessionPayload(val session: Session)

    @Serializable
    private data class TurnFailed(
        @SerialName("session_id") val sessionId: String,
        @SerialName("error_clase") val errorClass: String? = null,
    )

    @Serializable
    private data class Truncated(@SerialName("session_id") val sessionId: String, @SerialName("desde_id") val fromId: Long)

    @Serializable
    private data class Queue(
        @SerialName("session_id") val sessionId: String,
        val ids: List<Long>,
        @SerialName("client_message_ids") val clientMessageIds: List<String> = emptyList(),
    )

    @Serializable
    private data class Unread(@SerialName("session_id") val sessionId: String, @SerialName("no_leidos") val unread: Int)

    @Serializable
    private data class Intermediate(@SerialName("session_id") val sessionId: String, val text: String)

    @Serializable
    private data class Tool(@SerialName("session_id") val sessionId: String, val name: String, val ok: Boolean? = null)

    @Serializable
    private data class ToolCall(
        @SerialName("call_id") val callId: String,
        val tool: String,
        val args: JsonObject = JsonObject(emptyMap()),
        @SerialName("expires_at") val expires: String? = null,
        @SerialName("requested_by") val requestedBy: RequestedBy? = null,
        val agent: RequestedBy? = null,
    )

    @Serializable
    private data class RequestedBy(val id: String, val name: String)
}
