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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
) {
    val blocks = remember(text) { markdownBlocks(text) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Text -> Text(block.text, style = style, color = color)
                is MarkdownBlock.Table -> MarkdownTable(block, style, color)
                is MarkdownBlock.Code -> CodeBlock(block.code, style)
                is MarkdownBlock.Quote -> Quote(block.text, style)
                MarkdownBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 2.dp))
            }
        }
    }
}

@Composable
private fun CodeBlock(code: String, style: TextStyle) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            code,
            style = style.copy(fontFamily = FontFamily.Monospace, fontSize = style.fontSize * 0.85f),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            softWrap = false,
        )
    }
}

@Composable
private fun Quote(text: AnnotatedString, style: TextStyle) {
    Row(Modifier.height(IntrinsicSize.Min)) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(2.dp)),
        )
        Text(
            text,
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
                                cell,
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
