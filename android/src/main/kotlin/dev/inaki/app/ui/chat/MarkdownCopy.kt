package dev.inaki.app.ui.chat

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.isSpecified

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

private fun AnnotatedString.plain(): String {
    val out = StringBuilder(text)
    getLinkAnnotations(0, length).sortedByDescending { it.end }.forEach { link ->
        val url = (link.item as? LinkAnnotation.Url)?.url ?: return@forEach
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
private fun AnnotatedString.htmlLines(): String {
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
    val lines = text.split('\n').map { line -> subSequence(start, start + line.length).also { start += line.length + 1 } }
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
                val content = line.subSequence(item.range.last + 1, line.length)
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

/** A heading is the only text with a size of its own. */
private fun AnnotatedString.headingLevel(): Int? {
    val size = spanStyles.firstOrNull { it.start == 0 && it.item.fontSize.isSpecified }?.item?.fontSize?.value ?: return null
    return if (size > 1.2f) 1 else if (size > 1.1f) 2 else 3
}

/** One line's styles and links as tags. Spans nest as they were written, the outer one first. */
private fun AnnotatedString.html(headed: Boolean = false): String {
    class Tag(val start: Int, val end: Int, val open: String, val close: String)

    val links = getLinkAnnotations(0, length).mapNotNull { link ->
        val url = (link.item as? LinkAnnotation.Url)?.url?.takeIf { SAFE_LINK.containsMatchIn(it) } ?: return@mapNotNull null
        Tag(link.start, link.end, "<a href=\"${escaped(url)}\">", "</a>")
    }
    val styles = spanStyles.filterNot { headed && it.item.fontSize.isSpecified }.mapNotNull { span ->
        tagOf(span.item)?.let { Tag(span.start, span.end, "<$it>", "</$it>") }
    }
    val tags = (links + styles).filter { it.start < it.end }.sortedWith(compareBy({ it.start }, { -it.end }))
    val open = ArrayDeque<Tag>()
    return buildString {
        for (i in 0..this@html.length) {
            while (open.isNotEmpty() && open.last().end <= i) append(open.removeLast().close)
            if (i == this@html.length) break
            tags.filter { it.start == i }.forEach {
                append(it.open)
                open.addLast(it)
            }
            append(escaped(this@html.text[i].toString()))
        }
    }
}

private fun tagOf(style: SpanStyle): String? = when {
    style.fontFamily == FontFamily.Monospace -> "code"
    style.fontWeight == FontWeight.Bold -> "b"
    style.fontStyle == FontStyle.Italic -> "i"
    style.textDecoration == TextDecoration.LineThrough -> "s"
    else -> null
}

private val SAFE_LINK = Regex("^(https?|mailto|tel):", RegexOption.IGNORE_CASE)

private fun escaped(text: String) =
    text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
