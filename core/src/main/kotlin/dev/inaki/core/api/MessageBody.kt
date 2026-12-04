package dev.inaki.core.api

/**
 * What a person reads of a user message. The server keeps each attachment in the message as an
 * `@<type> … at file:<id>` line followed by its `@transcription:` and `@caption:` lines
 * (`inaki/shared/attachment.py`); the attachments themselves come apart, as [Attachment]s.
 */
data class MessageBody(
    val text: String,
    /** The message holds a voice note (S11). */
    val voice: Boolean = false,
    /** What the voice note said; null when it was not transcribed. */
    val transcription: String? = null,
) {
    companion object {
        private val ATTACHMENT = Regex("""^@(\w+)\b.* at file:\S+$""")
        private const val TRANSCRIPTION = "@transcription: "
        private const val CAPTION = "@caption: "
        private const val ANALYSIS = "@analysis"
        private const val AUDIO = "audio"

        fun parse(content: String): MessageBody {
            val text = mutableListOf<String>()
            var voice = false
            var transcription: String? = null
            // The marker lines only mean something after an attachment's line: before it,
            // they are what the person wrote.
            var inAttachment = false
            for (line in content.lines()) {
                val attachment = ATTACHMENT.matchEntire(line)
                when {
                    attachment != null -> {
                        inAttachment = true
                        if (attachment.groupValues[1] == AUDIO) voice = true
                    }
                    inAttachment && line.startsWith(TRANSCRIPTION) -> transcription = line.removePrefix(TRANSCRIPTION)
                    inAttachment && line.startsWith(CAPTION) -> text += line.removePrefix(CAPTION)
                    inAttachment && line.startsWith(ANALYSIS) -> Unit
                    else -> text += line
                }
            }
            return MessageBody(text.joinToString("\n"), voice, transcription)
        }
    }
}
