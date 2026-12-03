package dev.inaki.app.ui.chat

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

/**
 * The little Markdown an agent's answer usually has: `**bold**`, `*italic*` / `_italic_`,
 * `` `code` ``, `-` / `*` list items and `#` headings. Anything else, and any mark that does
 * not close on its line, is shown as written.
 */
fun markdown(text: String): AnnotatedString = buildAnnotatedString {
    text.lines().forEachIndexed { index, line ->
        if (index > 0) append('\n')
        val heading = HEADING.matchEntire(line)
        when {
            heading != null -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { inline(heading.groupValues[1]) }
            BULLET.containsMatchIn(line) -> {
                append("• ")
                inline(line.replaceFirst(BULLET, ""))
            }
            else -> inline(line)
        }
    }
}

private val HEADING = Regex("""^#{1,6}\s+(.*)$""")
private val BULLET = Regex("""^\s*[-*]\s+""")

/** Marks in the order they are tried at each position; the longest first. */
private val MARKS = listOf(
    "**" to SpanStyle(fontWeight = FontWeight.Bold),
    "`" to SpanStyle(fontFamily = FontFamily.Monospace),
    "*" to SpanStyle(fontStyle = FontStyle.Italic),
    "_" to SpanStyle(fontStyle = FontStyle.Italic),
)

private fun AnnotatedString.Builder.inline(line: String) {
    var i = 0
    while (i < line.length) {
        val opened = MARKS.firstOrNull { (mark, _) -> line.startsWith(mark, i) && opens(line, i, mark) }
        val close = opened?.let { (mark, _) -> line.indexOf(mark, i + mark.length) }
        if (opened == null || close == null || close < 0) {
            append(line[i])
            i++
            continue
        }
        val (mark, style) = opened
        withStyle(style) { append(line.substring(i + mark.length, close)) }
        i = close + mark.length
    }
}

/** A mark opens only when text follows it at once: "2 * 3" is not italic. */
private fun opens(line: String, at: Int, mark: String): Boolean {
    val next = line.getOrNull(at + mark.length) ?: return false
    if (next.isWhitespace()) return false
    val close = line.indexOf(mark, at + mark.length)
    return close > at + mark.length && !line[close - 1].isWhitespace()
}
