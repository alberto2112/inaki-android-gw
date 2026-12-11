package dev.inaki.app.ui.chat

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em

/** One piece of an answer that is laid out on its own: running text, a table, code, a quote or a rule. */
sealed interface MarkdownBlock {
    data class Text(val text: AnnotatedString) : MarkdownBlock
    data class Table(
        val header: List<AnnotatedString>,
        val rows: List<List<AnnotatedString>>,
        val alignments: List<CellAlign>,
    ) : MarkdownBlock
    data class Code(val code: String, val language: String) : MarkdownBlock
    data class Quote(val text: AnnotatedString) : MarkdownBlock
    data object Rule : MarkdownBlock
}

enum class CellAlign { Start, Center, End }

/**
 * The Markdown an agent's answer usually has, split into blocks: GitHub tables, fenced code,
 * `>` quotes and `---` rules; everything else is running text (see [markdown]).
 */
fun markdownBlocks(text: String): List<MarkdownBlock> {
    val lines = text.lines()
    val blocks = mutableListOf<MarkdownBlock>()
    val pending = mutableListOf<String>()
    fun flush() {
        val kept = pending.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }
        if (kept.isNotEmpty()) blocks += MarkdownBlock.Text(renderLines(kept))
        pending.clear()
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val fence = FENCE.matchEntire(line)
        val header = if (i + 1 < lines.size) tableHeader(line, lines[i + 1]) else null
        when {
            fence != null -> {
                flush()
                val mark = fence.groupValues[1]
                val body = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith(mark)) body += lines[i++]
                blocks += MarkdownBlock.Code(body.joinToString("\n"), fence.groupValues[2])
            }
            header != null -> {
                flush()
                val (cells, alignments) = header
                val rows = mutableListOf<List<AnnotatedString>>()
                i += 2
                while (i < lines.size && isRow(lines[i])) {
                    val row = splitCells(lines[i])
                    rows += List(cells.size) { renderInline(row.getOrElse(it) { "" }) }
                    i++
                }
                blocks += MarkdownBlock.Table(cells.map(::renderInline), rows, alignments)
                continue
            }
            QUOTE.containsMatchIn(line) -> {
                flush()
                val body = mutableListOf<String>()
                while (i < lines.size && QUOTE.containsMatchIn(lines[i])) body += lines[i++].replaceFirst(QUOTE, "")
                blocks += MarkdownBlock.Quote(renderLines(body))
                continue
            }
            RULE.matches(line) -> {
                flush()
                blocks += MarkdownBlock.Rule
            }
            else -> pending += line
        }
        i++
    }
    flush()
    return blocks
}

/**
 * Running text: `**bold**`, `*italic*` / `_italic_`, `~~struck~~`, `` `code` ``, links, nested
 * `-` / `*` and numbered list items, `- [ ]` tasks and `#` headings. Anything else, and any mark
 * that does not close on its line, is shown as written.
 */
fun markdown(text: String): AnnotatedString = renderLines(text.lines())

private fun renderLines(lines: List<String>): AnnotatedString = buildAnnotatedString {
    lines.forEachIndexed { index, line ->
        if (index > 0) append('\n')
        val heading = HEADING.matchEntire(line)
        val bullet = BULLET.find(line)
        val ordered = ORDERED.find(line)
        when {
            heading != null -> {
                val size = when (heading.groupValues[1].length) { 1 -> 1.25.em; 2 -> 1.15.em; else -> 1.em }
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = size)) { inline(heading.groupValues[2]) }
            }
            bullet != null -> {
                append(indent(bullet.groupValues[1]))
                append(
                    when (bullet.groupValues[2]) {
                        " " -> "☐ "
                        "x", "X" -> "☑ "
                        else -> "• "
                    },
                )
                inline(line.substring(bullet.range.last + 1))
            }
            ordered != null -> {
                append(indent(ordered.groupValues[1]))
                append(ordered.groupValues[2] + " ")
                inline(line.substring(ordered.range.last + 1))
            }
            else -> inline(line)
        }
    }
}

private fun renderInline(text: String): AnnotatedString = buildAnnotatedString { inline(text) }

private fun indent(spaces: String) = " ".repeat(spaces.replace("\t", "    ").length / 2 * 2)

private val HEADING = Regex("""^(#{1,6})\s+(.*)$""")
private val BULLET = Regex("""^(\s*)[-*+]\s+(?:\[([ xX])]\s+)?""")
private val ORDERED = Regex("""^(\s*)(\d+[.)])\s+""")
private val FENCE = Regex("""^\s*(```+|~~~+)\s*([\w+#.-]*)\s*$""")
private val QUOTE = Regex("""^\s*>\s?""")
private val RULE = Regex("""^\s{0,3}([-*_])(\s*\1){2,}\s*$""")
private val SEPARATOR_CELL = Regex("""^:?-+:?$""")
private val LINK = Regex("""\[([^\]]+)]\(([^)\s]+)\)""")
private val URL = Regex("""https?://[^\s<>()\[\]]+""")
private const val ESCAPABLE = """\`*_{}[]()#+-.!|~>"""
private val LINK_STYLES = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))

/** A header row followed by a `---|:---:` line with as many cells: the start of a table. */
private fun tableHeader(line: String, next: String): Pair<List<String>, List<CellAlign>>? {
    if (!line.contains('|')) return null
    val cells = splitCells(line)
    val separator = splitCells(next).map { it.trim() }
    if (cells.size != separator.size || !separator.all { SEPARATOR_CELL.matches(it) }) return null
    if (cells.size < 2 && !next.contains('|')) return null
    val alignments = separator.map {
        when {
            it.startsWith(':') && it.endsWith(':') -> CellAlign.Center
            it.endsWith(':') -> CellAlign.End
            else -> CellAlign.Start
        }
    }
    return cells to alignments
}

private fun isRow(line: String) = line.isNotBlank() && (line.trim().startsWith('|') || splitCells(line).size > 1)

/** The cells of a table row; a `|` inside `` `code` `` or written `\|` stays in its cell. */
private fun splitCells(line: String): List<String> {
    var row = line.trim()
    if (row.startsWith('|')) row = row.substring(1)
    if (row.endsWith('|') && !row.endsWith("\\|")) row = row.dropLast(1)
    val cells = mutableListOf<String>()
    val cell = StringBuilder()
    var inCode = false
    var i = 0
    while (i < row.length) {
        val c = row[i]
        when {
            c == '\\' && i + 1 < row.length -> {
                // Inside code the backslash is literal and a `\|` is just a pipe in the cell.
                if (!inCode || row[i + 1] != '|') cell.append(c)
                cell.append(row[i + 1])
                i += 2
                continue
            }
            c == '`' -> inCode = !inCode
            c == '|' && !inCode -> {
                cells += cell.toString().trim()
                cell.clear()
                i++
                continue
            }
        }
        cell.append(c)
        i++
    }
    cells += cell.toString().trim()
    return cells
}

/** Marks in the order they are tried at each position; the longest first. */
private val MARKS = listOf(
    "**" to SpanStyle(fontWeight = FontWeight.Bold),
    "__" to SpanStyle(fontWeight = FontWeight.Bold),
    "~~" to SpanStyle(textDecoration = TextDecoration.LineThrough),
    "`" to SpanStyle(fontFamily = FontFamily.Monospace),
    "*" to SpanStyle(fontStyle = FontStyle.Italic),
    "_" to SpanStyle(fontStyle = FontStyle.Italic),
)

private fun AnnotatedString.Builder.inline(line: String) {
    var i = 0
    while (i < line.length) {
        val c = line[i]
        if (c == '\\' && line.getOrNull(i + 1)?.let { it in ESCAPABLE } == true) {
            append(line[i + 1])
            i += 2
            continue
        }
        val link = if (c == '[') LINK.matchAt(line, i) else null
        if (link != null) {
            withLink(LinkAnnotation.Url(link.groupValues[2], LINK_STYLES)) { inline(link.groupValues[1]) }
            i = link.range.last + 1
            continue
        }
        val url = if (c == 'h' && !line.getOrElse(i - 1) { ' ' }.isLetterOrDigit()) URL.matchAt(line, i) else null
        if (url != null) {
            val address = url.value.trimEnd('.', ',', ';', ':', '!', '?', '\'', '"')
            withLink(LinkAnnotation.Url(address, LINK_STYLES)) { append(address) }
            i += address.length
            continue
        }
        val opened = MARKS.firstNotNullOfOrNull { (mark, style) ->
            if (line.startsWith(mark, i)) closing(line, i, mark)?.let { Triple(mark, style, it) } else null
        }
        if (opened == null) {
            append(c)
            i++
            continue
        }
        val (mark, style, close) = opened
        val content = line.substring(i + mark.length, close)
        withStyle(style) { if (mark == "`") append(content) else inline(content) }
        i = close + mark.length
    }
}

/**
 * Where a mark at [at] closes, or null when it does not open: text must follow it at once
 * ("2 * 3" is not italic), `_` does not open inside a word (snake_case), and in `***` the
 * outer mark closes last.
 */
private fun closing(line: String, at: Int, mark: String): Int? {
    val next = line.getOrNull(at + mark.length) ?: return null
    if (next.isWhitespace()) return null
    if (mark.startsWith('_') && line.getOrElse(at - 1) { ' ' }.isLetterOrDigit()) return null
    var close = line.indexOf(mark, at + mark.length)
    if (close < 0) return null
    if (mark != "`") while (line.startsWith(mark[0].toString(), close + mark.length)) close++
    if (close <= at + mark.length || line[close - 1].isWhitespace()) return null
    if (mark.startsWith('_') && line.getOrElse(close + mark.length) { ' ' }.isLetterOrDigit()) return null
    return close
}
