package dev.inaki.core.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// Wire shapes of the server's /v1 API. JSON keys stay exactly as the server sends them
// (inaki/channels/android/app.py, servicio.py, mensajes.py); Kotlin names are English.

@Serializable
data class User(
    val id: String,
    @SerialName("nombre") val name: String,
    @SerialName("rol") val role: String,
)

@Serializable
data class Agent(
    val id: String,
    @SerialName("nombre") val name: String,
    @SerialName("descripcion") val description: String? = null,
    /** Version (12 hex) of the agent's avatar on the server; null when it has none or the server predates avatars. */
    val avatar: String? = null,
)

@Serializable
data class Pairing(
    @SerialName("token_dispositivo") val deviceToken: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("usuario") val user: User,
    @SerialName("agentes") val agents: List<Agent>,
)

@Serializable
data class Me(
    @SerialName("usuario") val user: User,
    @SerialName("agentes") val agents: List<Agent>,
    /** Optional parts of the API this server has; none on a server that predates the list. */
    @SerialName("capacidades") val capabilities: List<String> = emptyList(),
    /** The harness version; unknown on a server that does not send it. */
    val version: String? = null,
) {
    companion object {
        /** Messages may carry a `client_message_id`: sent again, the server recognises them. */
        const val CLIENT_MESSAGE_ID = "client_message_id"

        /** The server says which messages the agent has still to read, and gives back the ones waiting for it. */
        const val MESSAGE_QUEUE = "message_queue"

        /** The server keeps the folders of the sessions list. */
        const val FOLDERS = "folders"

        /** The devices declare their tools, and a chat chooses which ones it uses besides the one that writes. */
        const val DEVICE_TOOLSETS = "device_toolsets"

        /** A person can remove their own devices, and the server says when each was last used. */
        const val DEVICE_REMOVAL = "device_removal"
    }
}

/** A device the user can choose in a chat, as `GET /v1/devices` tells it: theirs, or one that another operator shares. */
@Serializable
data class UserDevice(
    val id: String,
    val name: String,
    /** `android`, `macos`, `linux`… or null when it never declared its tools. */
    val platform: String? = null,
    val connected: Boolean = false,
    /** The one that asks. */
    val current: Boolean = false,
    /** What it grants the agent asked about, by the name each tool has in the server. */
    val tools: List<String> = emptyList(),
    /** Its last request, in ISO 8601; null when it made none or the server does not tell ([Me.DEVICE_REMOVAL]). */
    @SerialName("last_used") val lastUsed: String? = null,
    /** The other operator who shares it; null when it is the user's own. */
    val owner: Owner? = null,
) {
    @Serializable
    data class Owner(val id: String, val name: String)

    /** Its name, with whose it is when it is not the user's own. The agent is told the same. */
    val label: String get() = owner?.let { "$name (${it.name})" } ?: name
}

/** A folder of the sessions list as a server keeps it: only that server's sessions are in it. */
@Serializable
data class RemoteFolder(
    @SerialName("carpeta_id") val id: String,
    @SerialName("nombre") val name: String,
    /** Lower goes first. */
    @SerialName("posicion") val position: Int,
    @SerialName("sesiones") val sessions: List<String> = emptyList(),
)

@Serializable
data class Session(
    @SerialName("session_id") val id: String,
    @SerialName("agent_id") val agentId: String,
    @SerialName("tipo") val kind: String,
    @SerialName("titulo") val title: String? = null,
    @SerialName("creada") val createdAt: String,
    @SerialName("actualizada") val updatedAt: String,
    @SerialName("no_leidos") val unread: Int = 0,
    /** Only `GET /v1/sessions` sends it; elsewhere it is unknown and defaults to false. */
    @SerialName("trabajando") val working: Boolean = false,
) {
    val isInbox: Boolean get() = kind == KIND_INBOX

    companion object {
        const val KIND_PERSISTENT = "persistente"
        const val KIND_INBOX = "bandeja"
    }
}

@Serializable
data class Attachment(
    @SerialName("file_id") val fileId: String,
    @SerialName("nombre") val name: String,
    val mime: String,
    @SerialName("tamano") val size: Long,
    /** Pixels, after EXIF orientation; images only, and only when the server knows them. */
    @SerialName("ancho") val width: Int? = null,
    @SerialName("alto") val height: Int? = null,
    /** Audio and video only, and only when the server could tell. */
    @SerialName("duracion_ms") val durationMs: Long? = null,
    /** Who sent it, as the server spells it (`usuario` | `agente`); null when unknown or absent. */
    @SerialName("origen") val origin: String? = null,
) {
    /** [origin] as a typed value; null when unknown. */
    val fileOrigin: FileOrigin? get() = FileOrigin.fromAttachmentWire(origin)
}

/** Same shape in `GET .../messages`, `message.created` and the ephemeral `final`. */
@Serializable
data class Message(
    /** history.db rowid; null when the server does not know it yet (and in ephemerals). */
    val id: Long? = null,
    val role: String,
    val content: String,
    val timestamp: String? = null,
    @SerialName("adjuntos") val attachments: List<Attachment> = emptyList(),
    @SerialName("tool_calls") val toolCalls: List<JsonObject>? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null,
    /** The id the app that sent it gave it; null when it gave none. */
    @SerialName("client_message_id") val clientMessageId: String? = null,
    /** Whether the tool succeeded, on a "tool" message; null when the server does not say (an older one, or an older message). */
    @SerialName("tool_ok") val toolOk: Boolean? = null,
    /** Why the agent has not read this user message yet ([QUEUED], [DEPOSITED]); null once it has, or when the server does not say. */
    @SerialName("entrega") val delivery: String? = null,
) {
    companion object {
        /** The running turn, or the next one, will read it: until then it can be taken back. */
        const val QUEUED = "encolado"

        /** Kept without a turn: the agent reads it with the next message. */
        const val DEPOSITED = "depositado"
    }
}

data class MessagePage(
    val messages: List<Message>,
    /** Cursor for the next (older) page; null when there are no more. */
    val next: Long?,
    /**
     * Cursor for the next newer page (pass it as `after`); null when the page reaches the newest
     * message, and always null without `around`/`after`.
     */
    val recientes: Long? = null,
)

enum class SendState(val wire: String) {
    STARTED("iniciado"),
    QUEUED("encolado"),
    DEPOSITED("depositado"),

    /** A slash command: the server answered it without the agent, and both rows are in the session. */
    COMMAND("comando"),

    /** The server already had this message (same `client_message_id`): sending it again did nothing. */
    DUPLICATE("duplicado"),
    UNKNOWN("");

    companion object {
        fun fromWire(value: String): SendState = entries.firstOrNull { it.wire == value } ?: UNKNOWN
    }
}

data class SendResult(
    val state: SendState,
    val attachments: List<Attachment> = emptyList(),
    /** Stable warning class when a voice note was stored without a turn. */
    val warning: String? = null,
    /** The message's id on the server; null when the server does not say it. */
    val messageId: Long? = null,
    /** Like [Message.delivery]: the agent has not read it yet. */
    val delivery: String? = null,
)

data class DownloadedFile(
    val mimeType: String?,
    /** From `Content-Disposition` (`filename` or RFC 5987 `filename*`); null if absent. */
    val fileName: String?,
    val bytes: ByteArray,
)

/** What the server said about a file streamed to disk by [InakiApi.downloadFileTo]. */
data class DownloadedFileInfo(
    val mimeType: String?,
    /** From `Content-Disposition`; null if absent. */
    val fileName: String?,
    /** Bytes written to the target. */
    val size: Long,
)

/** Sticky state an ephemeral turn returns and the next one sends back (`estado`). */
@Serializable
data class TurnState(
    @SerialName("sticky_skills") val stickySkills: Map<String, Int> = emptyMap(),
    @SerialName("sticky_tools") val stickyTools: Map<String, Int> = emptyMap(),
)

/**
 * What a server kept from an announce (client-declared-tools S2): the tools it
 * accepted per agent, and the agents it ignored (unknown, or not allowed for this user).
 */
data class AgentToolsAnswer(
    val accepted: Map<String, Set<String>>,
    val ignoredAgents: List<String>,
)
