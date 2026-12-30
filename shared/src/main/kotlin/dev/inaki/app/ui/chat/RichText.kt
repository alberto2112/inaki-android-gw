package dev.inaki.app.ui.chat

/** Text with its [spans], as each app draws it. They nest as they were written, the outer one first. */
data class RichText(val text: String, val spans: List<Span> = emptyList()) {
    data class Span(val start: Int, val end: Int, val mark: Mark)

    sealed interface Mark {
        data object Bold : Mark
        data object Italic : Mark
        data object Struck : Mark
        data object Code : Mark

        /** From 1, the biggest, to 3. */
        data class Heading(val level: Int) : Mark
        data class Link(val url: String) : Mark
    }

    /** The piece from [start] to [end], with what its spans cover of it. */
    fun slice(start: Int, end: Int) = RichText(
        text.substring(start, end),
        spans.filter { it.start < end && it.end > start }
            .map { Span(maxOf(it.start, start) - start, minOf(it.end, end) - start, it.mark) },
    )
}

internal class RichTextBuilder {
    private val text = StringBuilder()
    private val spans = mutableListOf<RichText.Span?>()

    fun append(piece: String) {
        text.append(piece)
    }

    fun append(piece: Char) {
        text.append(piece)
    }

    fun marked(mark: RichText.Mark, content: RichTextBuilder.() -> Unit) {
        val start = text.length
        val place = spans.size
        spans += null
        content()
        spans[place] = RichText.Span(start, text.length, mark)
    }

    fun build() = RichText(text.toString(), spans.filterNotNull())
}

internal fun richText(content: RichTextBuilder.() -> Unit): RichText = RichTextBuilder().apply(content).build()
