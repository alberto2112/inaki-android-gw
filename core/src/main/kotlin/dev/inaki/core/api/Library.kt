package dev.inaki.core.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/** `kind` of `GET /v1/files`, derived by the server from the mime type. */
enum class FileKind(val wire: String) {
    IMAGE("image"),
    VIDEO("video"),
    AUDIO("audio"),
    DOCUMENT("document"),
    ;

    companion object {
        /** An image, video or audio top-level mime type; anything else is a document (the server's rule). */
        fun fromMime(mime: String): FileKind {
            val type = mime.substringBefore('/').trim().lowercase()
            return entries.firstOrNull { it != DOCUMENT && it.wire == type } ?: DOCUMENT
        }
    }
}

/** Who sent a file. [queryWire] is the `origin` parameter; [attachmentWire] the attachment's `origen`. */
enum class FileOrigin(val queryWire: String, val attachmentWire: String) {
    USER("user", "usuario"),
    AGENT("agent", "agente"),
    ;

    companion object {
        fun fromAttachmentWire(value: String?): FileOrigin? = entries.firstOrNull { it.attachmentWire == value }
    }
}

/** `order` of `GET /v1/files`: by date, newest first (the server's default) or oldest first. */
enum class FilesOrder(val wire: String) {
    NEWEST("newest"),
    OLDEST("oldest"),
}

/** Filters and paging of `GET /v1/files`; every field is optional and only set ones are sent. */
data class FilesQuery(
    val sessionId: String? = null,
    val kind: FileKind? = null,
    val origin: FileOrigin? = null,
    /** Case-insensitive substring of the file name; blank is "no search". */
    val q: String? = null,
    /** The opaque `siguiente` of the previous page, in the same [order]. */
    val before: String? = null,
    val limit: Int? = null,
    /** Newest first is the default and is not sent. */
    val order: FilesOrder = FilesOrder.NEWEST,
    /** Start right after this file, in [order] (`after_file`); never together with [before]. */
    val afterFile: String? = null,
)

/** One page of the library; [next] is the opaque cursor for the following page, null at the end. */
data class FilesPage(
    val files: List<LibraryFile>,
    val next: String?,
)

/** An item of `GET /v1/files`: the attachment fields plus where and when it was sent. */
@Serializable
data class LibraryFile(
    @SerialName("file_id") val fileId: String,
    @SerialName("nombre") val name: String,
    val mime: String,
    @SerialName("tamano") val size: Long,
    @SerialName("ancho") val width: Int? = null,
    @SerialName("alto") val height: Int? = null,
    @SerialName("duracion_ms") val durationMs: Long? = null,
    /** `usuario` | `agente`; null when unknown. */
    @SerialName("origen") val origin: String? = null,
    @SerialName("session_id") val sessionId: String,
    @SerialName("mensaje_id") val messageId: Long? = null,
    /** ISO-8601 with offset, exactly as the server stored it. */
    @SerialName("creado") val created: String,
    /** It came as a voice note (`voz`); an older server does not say, and it is then an audio file. */
    @SerialName("voz") val voice: Boolean = false,
) {
    val kind: FileKind get() = FileKind.fromMime(mime)

    val fileOrigin: FileOrigin? get() = FileOrigin.fromAttachmentWire(origin)

    /** [created] as an instant; a value without offset is read as UTC, an unreadable one as the epoch. */
    val createdAt: Instant
        get() = try {
            OffsetDateTime.parse(created).toInstant()
        } catch (_: DateTimeParseException) {
            try {
                LocalDateTime.parse(created).toInstant(ZoneOffset.UTC)
            } catch (_: DateTimeParseException) {
                Instant.EPOCH
            }
        }

    /** The attachment-shaped view, for the viewers that already take an [Attachment]. */
    fun toAttachment() = Attachment(fileId, name, mime, size, width, height, durationMs, origin)
}
