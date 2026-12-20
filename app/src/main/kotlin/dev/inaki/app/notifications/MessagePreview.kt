package dev.inaki.app.notifications

import dev.inaki.core.api.AgentFileBody
import dev.inaki.core.api.Message
import dev.inaki.core.api.MessageBody
import dev.inaki.core.artifacts.ArtifactFormat

/** What a message's first file is, as a preview names it. */
enum class AttachmentKind { AUDIO, PHOTO, VIDEO, DOCUMENT, ARTIFACT }

/** A file line as the server writes it: `@<type> <name> (<mime>) at file:<id>` or `at /<path>`. */
private val FILE_LINE = Regex("""^@\w+ (.+) \(([^)]*)\) at \S.*$""")

/**
 * A message as one line, for the session list and the notifications. A message with a file reads
 * `(<kind>) <words>`: its own words, else its caption, else what a voice note said; a document or
 * an artifact with none of those is named instead. Never the server's `@…` file lines.
 */
fun messagePreview(message: Message, label: (AttachmentKind) -> String): String {
    val first = message.attachments.firstOrNull()
    val line = if (first == null) message.content.lines().firstNotNullOfOrNull { FILE_LINE.matchEntire(it) } else null
    val (name, mime) = first?.let { it.name to it.mime } ?: line?.destructured?.let { (n, m) -> n to m }
        ?: return MessageNotifications.preview(message.content)
    val kind = kindOf(mime, name)
    val words = if (message.role == "user") {
        MessageBody.parse(message.content).let { listOf(it.text, it.transcription) }
    } else {
        AgentFileBody.parse(message.content).let { listOf(it.text, it.caption) }
    }.firstOrNull { !it.isNullOrBlank() }
        ?: name.takeIf { kind == AttachmentKind.DOCUMENT || kind == AttachmentKind.ARTIFACT }
    return MessageNotifications.preview(listOfNotNull("(${label(kind)})", words).joinToString(" "))
}

private fun kindOf(mime: String, name: String): AttachmentKind = when {
    ArtifactFormat.isArtifact(mime, name) -> AttachmentKind.ARTIFACT
    mime.startsWith("image/") -> AttachmentKind.PHOTO
    mime.startsWith("audio/") -> AttachmentKind.AUDIO
    mime.startsWith("video/") -> AttachmentKind.VIDEO
    else -> AttachmentKind.DOCUMENT
}
