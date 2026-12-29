package dev.inaki.app.ui.chat

import dev.inaki.app.ui.chat.RichText.Mark

/**
 * An answer to paste as plain text (message-menu S4): as it reads on screen, without its marks. A
 * link keeps its address in parentheses, and a table's cells are split by tabs, as a sheet takes them.
 */
fun markdownToPlain(text: String): String = markdownBlocks(text).mapNotNull { block ->
    when (block) {
        is MarkdownBlock.Text -> block.text.plain()
        is MarkdownBlock.Code -> block.code
        is MarkdownBlock.Quote -> block.text.plain()
        is MarkdownBlock.Table -> (listOf(block.header) + block.rows).joinToString("\n") { row -> row.joinToString("\t") { it.plain() } }
        MarkdownBlock.Rule -> null
    }
}.joinToString("\n\n")

private fun RichText.plain(): String {
    val out = StringBuilder(text)
    spans.sortedByDescending { it.end }.forEach { link ->
        val url = (link.mark as? Mark.Link)?.url ?: return@forEach
        if (url != text.substring(link.start, link.end)) out.insert(link.end, " ($url)")
    }
    return out.toString()
}

/** An answer as HTML, what rich text travels as on the clipboard. */
fun markdownToHtml(text: String): String = markdownBlocks(text).joinToString("") { block ->
    when (block) {
        is MarkdownBlock.Text -> block.text.htmlLines()
        is MarkdownBlock.Code -> "<pre><code>${escaped(block.code)}</code></pre>"
        is MarkdownBlock.Quote -> "<blockquote>${block.text.htmlLines()}</blockquote>"
        is MarkdownBlock.Table -> buildString {
            append("<table>")
            append(block.header.joinToString("", "<tr>", "</tr>") { "<th>${it.html()}</th>" })
            block.rows.forEach { row -> append(row.joinToString("", "<tr>", "</tr>") { "<td>${it.html()}</td>" }) }
            append("</table>")
        }
        MarkdownBlock.Rule -> "<hr>"
    }
}

private class ListItem(val depth: Int, val number: String?, val html: String)

/** The start of a list item as [markdown] draws it: a bullet, which a task's box replaces, or a number. */
private val ITEM = Regex("""^( *)(?:• |(?=[☐☑] )|(\d+)[.)] )""")

/** Running text line by line: headings, lists and, for the rest, paragraphs split by blank lines. */
private fun RichText.htmlLines(): String {
    val out = StringBuilder()
    val paragraph = mutableListOf<String>()
    val items = mutableListOf<ListItem>()
    fun flush() {
        if (paragraph.isNotEmpty()) out.append(paragraph.joinToString("<br>", "<p>", "</p>"))
        paragraph.clear()
        var next = 0
        while (next < items.size) next = out.list(items, next)
        items.clear()
    }
    var start = 0
    val lines = text.split('\n').map { line -> slice(start, start + line.length).also { start += line.length + 1 } }
    lines.forEachIndexed { index, line ->
        val item = ITEM.find(line.text)
        val heading = line.headingLevel()
        when {
            // A blank line between two items does not end their list.
            line.text.isBlank() -> {
                val next = lines.drop(index + 1).firstOrNull { it.text.isNotBlank() }
                if (items.isEmpty() || next == null || !ITEM.containsMatchIn(next.text)) flush()
            }
            heading != null -> {
                flush()
                out.append("<h$heading>${line.html(headed = true)}</h$heading>")
            }
            item != null -> {
                if (paragraph.isNotEmpty()) flush()
                val content = line.slice(item.range.last + 1, line.text.length)
                items += ListItem(item.groupValues[1].length, item.groupValues[2].ifEmpty { null }, content.html())
            }
            else -> {
                if (items.isNotEmpty()) flush()
                paragraph += line.html()
            }
        }
    }
    flush()
    return out.toString()
}

/** Writes the list that starts at [from], with the deeper ones inside its items; returns where it ends. */
private fun StringBuilder.list(items: List<ListItem>, from: Int): Int {
    val first = items[from]
    val ordered = first.number != null
    append(if (!ordered) "<ul>" else if (first.number == "1") "<ol>" else "<ol start=\"${first.number}\">")
    var i = from
    while (i < items.size && items[i].depth == first.depth && (items[i].number != null) == ordered) {
        append("<li>").append(items[i].html)
        i++
        while (i < items.size && items[i].depth > first.depth) i = list(items, i)
        append("</li>")
    }
    append(if (ordered) "</ol>" else "</ul>")
    return i
}

private fun RichText.headingLevel(): Int? = (spans.firstOrNull { it.start == 0 && it.mark is Mark.Heading }?.mark as? Mark.Heading)?.level

/** One line's styles and links as tags. Spans nest as they were written, the outer one first. */
private fun RichText.html(headed: Boolean = false): String {
    class Tag(val start: Int, val end: Int, val open: String, val close: String)

    val links = spans.mapNotNull { span ->
        val url = (span.mark as? Mark.Link)?.url?.takeIf { SAFE_LINK.containsMatchIn(it) } ?: return@mapNotNull null
        Tag(span.start, span.end, "<a href=\"${escaped(url)}\">", "</a>")
    }
    val styles = spans.filterNot { headed && it.mark is Mark.Heading }.mapNotNull { span ->
        tagOf(span.mark)?.let { Tag(span.start, span.end, "<$it>", "</$it>") }
    }
    val tags = (links + styles).filter { it.start < it.end }.sortedWith(compareBy({ it.start }, { -it.end }))
    val open = ArrayDeque<Tag>()
    return buildString {
        for (i in 0..this@html.text.length) {
            while (open.isNotEmpty() && open.last().end <= i) append(open.removeLast().close)
            if (i == this@html.text.length) break
            tags.filter { it.start == i }.forEach {
                append(it.open)
                open.addLast(it)
            }
            append(escaped(this@html.text[i].toString()))
        }
    }
}

private fun tagOf(mark: Mark): String? = when (mark) {
    Mark.Code -> "code"
    Mark.Bold, is Mark.Heading -> "b"
    Mark.Italic -> "i"
    Mark.Struck -> "s"
    is Mark.Link -> null
}

private val SAFE_LINK = Regex("^(https?|mailto|tel):", RegexOption.IGNORE_CASE)

private fun escaped(text: String) =
    text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
