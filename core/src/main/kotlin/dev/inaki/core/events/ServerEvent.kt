package dev.inaki.core.events

import dev.inaki.core.api.Message
import dev.inaki.core.api.Session
import dev.inaki.core.devicetools.DeviceToolCall

/**
 * One event of a server's `/v1/events` stream (diseño §9). Durable events carry the [seq]
 * that becomes the next `Last-Event-ID`; transient ones have no seq and are never replayed.
 */
sealed interface ServerEvent {
    val seq: Long?

    data class MessageCreated(val sessionId: String, val message: Message, override val seq: Long?) : ServerEvent
    data class SessionCreated(val session: Session, override val seq: Long?) : ServerEvent
    data class SessionUpdated(val session: Session, override val seq: Long?) : ServerEvent
    data class SessionDeleted(val sessionId: String, override val seq: Long?) : ServerEvent
    data class TurnFinished(val sessionId: String, override val seq: Long?) : ServerEvent
    data class TurnFailed(val sessionId: String, val errorClass: String?, override val seq: Long?) : ServerEvent
    /** A rewind erased the session's messages from [fromId] on (this or another device did it). */
    data class MessagesTruncated(val sessionId: String, val fromId: Long, override val seq: Long?) : ServerEvent
    /** The agent read these messages: they can no longer be taken back. */
    data class MessagesTaken(
        val sessionId: String,
        val ids: List<Long>,
        val clientMessageIds: List<String>,
        override val seq: Long?,
    ) : ServerEvent
    /** Whoever sent these messages took them back before the agent read them. */
    data class MessagesWithdrawn(
        val sessionId: String,
        val ids: List<Long>,
        val clientMessageIds: List<String>,
        override val seq: Long?,
    ) : ServerEvent
    data class UnreadChanged(val sessionId: String, val unread: Int, override val seq: Long?) : ServerEvent

    /** Something changed in the folders of the sessions list: they are to be read again. */
    data class FoldersChanged(override val seq: Long?) : ServerEvent

    data class TurnStarted(val sessionId: String) : Transient
    data class TurnThinking(val sessionId: String) : Transient
    data class TurnIntermediate(val sessionId: String, val text: String) : Transient
    data class ToolStarted(val sessionId: String, val name: String) : Transient
    data class ToolFinished(val sessionId: String, val name: String, val ok: Boolean?) : Transient
    data class InflightAck(val sessionId: String) : Transient

    /** A registration token to show until the person closes it: the server does not keep it. */
    data class SecretNotice(val sessionId: String, val text: String) : Transient

    /** The server asks this device to run a tool (`device.tool_call`, never replayed). */
    data class DeviceToolCallRequested(val call: DeviceToolCall) : Transient

    /** Nobody waits for that call any more: what it does is to end (desktop-tools S7). */
    data class DeviceToolCallCancelled(val callId: String) : Transient

    /** The `Last-Event-ID` predates retention: reload the sessions. */
    data object Resync : Transient

    /** The server is stopping; the stream closes right after. */
    data object ServerRestarting : Transient

    /** A type this app does not know, or a payload it could not read. */
    data class Unknown(val type: String, val data: String, override val seq: Long?) : ServerEvent

    sealed interface Transient : ServerEvent {
        override val seq: Long? get() = null
    }
}
