package dev.inaki.core.api

/**
 * What a person reads of an agent message that carries files (`send_file`). The server keeps the
 * files as an `@<type> … at file:<id>` block (or an `@album (n items):` one) followed by an
 * `@caption:` line (`inaki/shared/attachment.py`). The files come apart, as [Attachment]s; the
 * caption is shown with them, not as the message's text.
 */
data class AgentFileBody(
    /** What the agent wrote around the files, if anything. */
    val text: String,
    /** The caption sent with the files; null when there is none. */
    val caption: String?,
) {
    companion object {
        private val ATTACHMENT = Regex("""^@(\w+)\b.* at file:\S+$""")
        private val ALBUM = Regex("""^@album \(\d+ items?\):$""")
        private const val CAPTION = "@caption: "
        private val AUX = listOf("@transcription: ", "@analysis")

        fun parse(content: String): AgentFileBody {
            val text = mutableListOf<String>()
            val caption = mutableListOf<String>()
            // The marker lines only mean something after a file's line: before it, they are text.
            var inFiles = false
            for (line in content.lines()) {
                when {
                    ATTACHMENT.matches(line) || ALBUM.matches(line) -> inFiles = true
                    inFiles && line.startsWith(CAPTION) -> caption += line.removePrefix(CAPTION)
                    inFiles && AUX.any { line.startsWith(it) } -> Unit
                    else -> text += line
                }
            }
            if (!inFiles) return AgentFileBody(content, null)
            return AgentFileBody(text.joinToString("\n").trim(), caption.joinToString("\n").trim().ifEmpty { null })
        }
    }
}
