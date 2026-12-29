package dev.inaki.app.ui.chat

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import dev.inaki.app.R
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/** An agent's Markdown laid out block by block: text, tables, code, quotes and rules. */
@Composable
internal fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    color: Color = Color.Unspecified,
    /** Holding it selects text; off where holding opens a menu instead. */
    selectable: Boolean = true,
) {
    if (selectable) SelectionContainer(modifier) { Blocks(text, style, color) } else Box(modifier) { Blocks(text, style, color) }
}

@Composable
private fun Blocks(text: String, style: TextStyle, color: Color) {
    val blocks = remember(text) { markdownBlocks(text) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Text -> Text(remember(block) { block.text.annotated() }, style = style, color = color)
                is MarkdownBlock.Table -> MarkdownTable(block, style, color)
                is MarkdownBlock.Code -> CodeBlock(block.code, block.language, style)
                is MarkdownBlock.Quote -> Quote(block.text, style)
                MarkdownBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 2.dp))
            }
        }
    }
}

/** Material's "content_copy" glyph (Apache 2.0); the icon set the app ships does not include it. */
internal val CopyIcon: ImageVector by lazy {
    ImageVector.Builder("Copy", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            addPathNodes(
                "M16,1L4,1c-1.1,0 -2,0.9 -2,2v14h2L4,3h12L16,1z" +
                    "M19,5L8,5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h11c1.1,0 2,-0.9 2,-2L21,7c0,-1.1 -0.9,-2 -2,-2z" +
                    "M19,21L8,21L8,7h11v14z",
            ),
            fill = SolidColor(Color.Black),
        )
        .build()
}

/** How long the header says "Copied" before offering to copy again. */
private const val CopiedFeedbackMillis = 1800L

/** A fenced block: a header with its language and a copy action, then the code, scrolling sideways. */
@Composable
private fun CodeBlock(code: String, language: String, style: TextStyle) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(CopiedFeedbackMillis)
            copied = false
        }
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val labelStyle = MaterialTheme.typography.labelMedium
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                language.lowercase(),
                modifier = Modifier.weight(1f),
                style = labelStyle.copy(fontFamily = FontFamily.Monospace),
                color = muted,
                maxLines = 1,
            )
            Row(
                Modifier
                    .heightIn(min = 36.dp)
                    .clickable(
                        onClickLabel = stringResource(R.string.chat_copy_code),
                        role = Role.Button,
                    ) {
                        clipboard.setText(AnnotatedString(code))
                        copied = true
                    }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    if (copied) Icons.Default.Check else CopyIcon,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = muted,
                )
                Text(
                    stringResource(if (copied) R.string.chat_code_copied else R.string.chat_copy),
                    style = labelStyle,
                    color = muted,
                )
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                code,
                style = style.copy(fontFamily = FontFamily.Monospace, fontSize = style.fontSize * 0.85f),
                color = muted,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun Quote(text: RichText, style: TextStyle) {
    Row(Modifier.height(IntrinsicSize.Min)) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(2.dp)),
        )
        Text(
            remember(text) { text.annotated() },
            modifier = Modifier.padding(start = 10.dp),
            style = style,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A grid whose columns are as wide as their widest cell (up to a cap); wide tables scroll sideways. */
@Composable
private fun MarkdownTable(table: MarkdownBlock.Table, style: TextStyle, color: Color) {
    val line = MaterialTheme.colorScheme.outlineVariant
    val headerBackground = MaterialTheme.colorScheme.surfaceVariant
    val cellStyle = style.copy(fontSize = style.fontSize * 0.9f)
    val columns = table.header.size
    Box(
        Modifier
            .horizontalScroll(rememberScrollState())
            .border(1.dp, line, RoundedCornerShape(6.dp))
            .padding(1.dp),
    ) {
        Layout(
            content = {
                (listOf(table.header) + table.rows).forEachIndexed { r, row ->
                    row.forEachIndexed { c, cell ->
                        Box(
                            Modifier
                                .then(if (r == 0) Modifier.background(headerBackground) else Modifier)
                                .border(0.5.dp, line)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            Text(
                                remember(cell) { cell.annotated() },
                                modifier = Modifier.fillMaxWidth(),
                                style = if (r == 0) cellStyle.copy(fontWeight = FontWeight.Bold) else cellStyle,
                                color = color,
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
        ) { measurables, _ ->
            val cap = 220.dp.roundToPx()
            val rows = measurables.size / columns
            val widths = IntArray(columns) { c ->
                (0 until rows).maxOf { r -> measurables[r * columns + c].maxIntrinsicWidth(Constraints.Infinity) }
                    .coerceAtMost(cap)
            }
            val heights = IntArray(rows) { r ->
                (0 until columns).maxOf { c -> measurables[r * columns + c].maxIntrinsicHeight(widths[c]) }
            }
            val placeables = measurables.mapIndexed { i, m ->
                m.measure(Constraints.fixed(widths[i % columns], heights[i / columns]))
            }
            layout(widths.sum(), heights.sum()) {
                var y = 0
                for (r in 0 until rows) {
                    var x = 0
                    for (c in 0 until columns) {
                        placeables[r * columns + c].place(x, y)
                        x += widths[c]
                    }
                    y += heights[r]
                }
            }
        }
    }
}
