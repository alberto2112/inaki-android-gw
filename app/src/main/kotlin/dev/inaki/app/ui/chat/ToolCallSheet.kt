package dev.inaki.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import java.text.NumberFormat

/** How much of a tool's result the detail sheet shows; the rest is only counted. */
internal const val TOOL_OUTPUT_LIMIT = 4_000

/** The full detail of one call: its state, every parameter and what the tool answered (cut when long). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToolCallSheet(tool: ToolRun, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val muted = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
    val well = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f).compositeOver(MaterialTheme.colorScheme.surfaceContainerLow)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp)
                .testTag("tool-sheet"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(10.dp).background(tool.dotColor(), CircleShape))
                Text(
                    tool.name,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Surface(shape = RoundedCornerShape(8.dp), color = tool.dotColor().copy(alpha = 0.14f)) {
                    Text(
                        tool.stateLabel(),
                        style = MaterialTheme.typography.labelMedium,
                        color = tool.dotColor(),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }

            if (!tool.hasDetail) {
                Text(stringResource(R.string.chat_tool_detail_pending), style = MaterialTheme.typography.bodyMedium, color = muted)
                return@Column
            }

            SectionLabel(stringResource(R.string.chat_tool_params))
            val args = tool.args.orEmpty()
            if (args.isEmpty()) {
                Text(stringResource(R.string.chat_tool_no_params), style = MaterialTheme.typography.bodySmall, color = muted)
            } else {
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        args.forEach { arg -> ArgRow(arg) }
                    }
                }
            }

            SectionLabel(stringResource(R.string.chat_tool_result))
            val output = tool.output
            if (output == null) {
                Text(stringResource(if (tool.ok == null) R.string.chat_tool_running_result else R.string.chat_tool_no_result), style = MaterialTheme.typography.bodySmall, color = muted)
            } else {
                val cut = output.truncatedTo(TOOL_OUTPUT_LIMIT)
                Surface(shape = RoundedCornerShape(10.dp), color = well, modifier = Modifier.fillMaxWidth()) {
                    SelectionContainer {
                        Text(
                            cut.text,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp).testTag("tool-output"),
                        )
                    }
                }
                if (cut.omitted > 0) {
                    Text(
                        stringResource(R.string.chat_tool_more_chars, NumberFormat.getIntegerInstance().format(cut.omitted)),
                        style = MaterialTheme.typography.labelSmall,
                        color = muted,
                    )
                }
            }

            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CopyButton(stringResource(R.string.chat_tool_copy_call), Modifier.weight(1f)) {
                    clipboard.setText(AnnotatedString(tool.callLine()))
                }
                if (output != null) {
                    CopyButton(stringResource(R.string.chat_tool_copy_result), Modifier.weight(1f)) {
                        clipboard.setText(AnnotatedString(output))
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
        modifier = Modifier.padding(top = 8.dp),
    )
}

/** A parameter: its name in the accent colour, then its value; long values wrap, nested JSON scrolls sideways. */
@Composable
private fun ArgRow(arg: ToolArg) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (arg.key.isNotEmpty()) {
            Text(
                arg.key,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.width(110.dp),
            )
        }
        val nested = arg.value.startsWith("{") || arg.value.startsWith("[")
        Text(
            arg.value,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
            color = if (nested) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurface,
            softWrap = !nested,
            modifier = if (nested) Modifier.weight(1f).horizontalScroll(rememberScrollState()) else Modifier.weight(1f),
        )
    }
}

@Composable
private fun CopyButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = modifier) {
        Text(label, maxLines = 1)
    }
}
