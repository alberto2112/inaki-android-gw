package dev.inaki.desktop.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.inaki.app.ui.chat.CellAlign
import dev.inaki.app.ui.chat.MarkdownBlock
import dev.inaki.app.ui.chat.RichText
import dev.inaki.app.ui.chat.markdownBlocks
import dev.inaki.desktop.resources.*
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import java.net.URI

/** What an agent wrote, block by block: text, tables, code, quotes and rules. */
@Composable
internal fun MarkdownText(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { markdownBlocks(text) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Text -> Text(remember(block) { block.text.annotated() })
                is MarkdownBlock.Table -> Table(block)
                is MarkdownBlock.Code -> Code(block.code, block.language)
                is MarkdownBlock.Quote -> Quote(block.text)
                MarkdownBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 2.dp))
            }
        }
    }
}

/** The text with its marks as styles. Only web and mail addresses can be opened: an agent's text must not open files or apps. */
internal fun RichText.annotated(): AnnotatedString = buildAnnotatedString {
    append(text)
    spans.forEach { (start, end, mark) ->
        when (mark) {
            is RichText.Mark.Link -> if (opens(mark.url)) addLink(LinkAnnotation.Url(mark.url, LINK_STYLES), start, end)
            else -> addStyle(mark.style(), start, end)
        }
    }
}

/** An address the system could not read either would break the click. */
private fun opens(url: String): Boolean = runCatching { URI(url).scheme?.lowercase() }.getOrNull() in SCHEMES

private val SCHEMES = setOf("http", "https", "mailto")
private val LINK_STYLES = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))

private fun RichText.Mark.style(): SpanStyle = when (this) {
    RichText.Mark.Bold -> SpanStyle(fontWeight = FontWeight.Bold)
    RichText.Mark.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
    RichText.Mark.Struck -> SpanStyle(textDecoration = TextDecoration.LineThrough)
    RichText.Mark.Code -> SpanStyle(fontFamily = FontFamily.Monospace)
    is RichText.Mark.Heading -> SpanStyle(fontWeight = FontWeight.Bold, fontSize = when (level) { 1 -> 1.25.em; 2 -> 1.15.em; else -> 1.em })
    is RichText.Mark.Link -> SpanStyle()
}

/** A fenced block: its language and a button to copy it, then the code, scrolling sideways. */
@Composable
private fun Code(code: String, language: String) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(COPIED_MS)
            copied = false
        }
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        DisableSelection {
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    language.lowercase(),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = muted,
                    maxLines = 1,
                )
                TextButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(code))
                        copied = true
                    },
                ) { Text(stringResource(if (copied) Res.string.chat_code_copied else Res.string.chat_copy_code)) }
            }
        }
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(code, fontFamily = FontFamily.Monospace, fontSize = LocalTextStyle.current.fontSize * 0.9f, softWrap = false)
        }
    }
}

/** How long the button says it copied. */
private const val COPIED_MS = 1_800L

@Composable
private fun Quote(text: RichText) {
    Row(Modifier.height(IntrinsicSize.Min)) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(2.dp)))
        Text(remember(text) { text.annotated() }, Modifier.padding(start = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Columns as wide as their widest cell, up to a limit; a wide table scrolls sideways. */
@Composable
private fun Table(table: MarkdownBlock.Table) {
    val line = MaterialTheme.colorScheme.outlineVariant
    val headerColor = MaterialTheme.colorScheme.surfaceVariant
    val columns = table.header.size
    Box(Modifier.horizontalScroll(rememberScrollState()).border(1.dp, line, RoundedCornerShape(6.dp)).padding(1.dp)) {
        Layout(
            content = {
                (listOf(table.header) + table.rows).forEachIndexed { r, row ->
                    row.forEachIndexed { c, cell ->
                        Box(
                            Modifier.then(if (r == 0) Modifier.background(headerColor) else Modifier)
                                .border(0.5.dp, line)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            Text(
                                remember(cell) { cell.annotated() },
                                Modifier.fillMaxWidth(),
                                fontWeight = if (r == 0) FontWeight.Bold else null,
                                textAlign = when (table.alignments[c]) {
                                    CellAlign.Start -> TextAlign.Start
                                    CellAlign.Center -> TextAlign.Center
                                    CellAlign.End -> TextAlign.End
                                },
                            )
                        }
                    }
                }
            },
        ) { cells, _ ->
            val widest = MAX_COLUMN.roundToPx()
            val rows = cells.size / columns
            val widths = IntArray(columns) { c ->
                (0 until rows).maxOf { r -> cells[r * columns + c].maxIntrinsicWidth(Constraints.Infinity) }.coerceAtMost(widest)
            }
            val heights = IntArray(rows) { r -> (0 until columns).maxOf { c -> cells[r * columns + c].maxIntrinsicHeight(widths[c]) } }
            val placed = cells.mapIndexed { i, cell -> cell.measure(Constraints.fixed(widths[i % columns], heights[i / columns])) }
            layout(widths.sum(), heights.sum()) {
                var y = 0
                for (r in 0 until rows) {
                    var x = 0
                    for (c in 0 until columns) {
                        placed[r * columns + c].place(x, y)
                        x += widths[c]
                    }
                    y += heights[r]
                }
            }
        }
    }
}

private val MAX_COLUMN = 320.dp
