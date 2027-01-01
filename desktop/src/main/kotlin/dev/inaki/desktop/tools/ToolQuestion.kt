package dev.inaki.desktop.tools

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import dev.inaki.core.devicetools.CommandConfirmationRequest
import dev.inaki.core.devicetools.Confirmation
import dev.inaki.core.devicetools.DeviceConfirmationRequest
import dev.inaki.core.devicetools.ScreenConfirmationRequest
import dev.inaki.core.devicetools.visibleCommand
import dev.inaki.desktop.artifacts.PageStepsAside
import dev.inaki.desktop.resources.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.skia.Image

/** The oldest thing an agent asks for here that waits for the person, over whatever is on screen. */
@Composable
internal fun ToolQuestion(tools: ComputerTools) {
    val asking by tools.asking.collectAsState()
    val (id, request) = asking.firstOrNull() ?: return
    key(id) {
        when (request) {
            is CommandConfirmationRequest -> AskCommand(request) { tools.answer(id, it) }
            is ScreenConfirmationRequest -> AskScreenshot(request) { tools.answer(id, it) }
            // Only phones ask for the others.
            else -> Unit
        }
    }
}

/** It can only be run once all of it was on screen. */
@Composable
private fun AskCommand(request: CommandConfirmationRequest, onAnswer: (Confirmation) -> Unit) {
    val scroll = rememberScrollState()
    var read by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { scroll.canScrollForward }.first { !it }
        read = true
    }
    Ask(stringResource(Res.string.command_ask_title, request.agent?.name.orEmpty()), stringResource(Res.string.command_ask_run), seen = read, onAnswer) {
        RequestedBy(request)
        SelectionContainer(
            Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small)
                .heightIn(max = 280.dp)
                .verticalScroll(scroll)
                .testTag("command")
                .padding(12.dp),
        ) {
            Text(visibleCommand(request.command), color = MaterialTheme.colorScheme.onSurface, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
        }
        if (!read) Text(stringResource(Res.string.command_ask_scroll), color = MaterialTheme.colorScheme.error)
        Text(stringResource(Res.string.command_ask_folder, visibleCommand(request.folder)))
    }
}

/** The picture is there already: what is seen is what leaves. */
@Composable
private fun AskScreenshot(request: ScreenConfirmationRequest, onAnswer: (Confirmation) -> Unit) {
    val picture = remember(request) { Image.makeFromEncoded(request.jpeg).use { it.toComposeImageBitmap() } }
    Ask(stringResource(Res.string.screenshot_ask_title, request.agent?.name.orEmpty()), stringResource(Res.string.screenshot_ask_send), seen = true, onAnswer) {
        RequestedBy(request)
        Image(
            picture,
            contentDescription = stringResource(Res.string.screenshot_ask_picture),
            Modifier.fillMaxWidth().heightIn(max = 360.dp),
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.Medium,
        )
        Text(stringResource(Res.string.screenshot_ask_detail))
    }
}

/** Who asked for it, when it is another operator (share-devices S4). */
@Composable
private fun RequestedBy(request: DeviceConfirmationRequest) {
    request.requestedBy?.let { Text(stringResource(Res.string.ask_requested_by, it.name), style = MaterialTheme.typography.titleSmall) }
}

/**
 * It cannot be approved at once: whoever was clicking or typing when it came up has to see it first.
 * What it shows has the keyboard, not a button, so Enter does nothing.
 */
@Composable
private fun Ask(title: String, approve: String, seen: Boolean, onAnswer: (Confirmation) -> Unit, what: @Composable ColumnScope.() -> Unit) {
    var settled by remember { mutableStateOf(false) }
    val keyboard = remember { FocusRequester() }
    LaunchedEffect(Unit) { keyboard.requestFocus() }
    // From when it is in front: it may have waited a while behind other windows.
    val inFront = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(inFront) {
        settled = false
        if (!inFront) return@LaunchedEffect
        delay(SETTLE_MS)
        settled = true
    }
    PageStepsAside()
    AlertDialog(
        // A click outside may not be about this.
        onDismissRequest = {},
        properties = DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = false),
        modifier = Modifier.onPreviewKeyEvent {
            (it.key == Key.Escape && it.type == KeyEventType.KeyDown).also { escaped -> if (escaped) onAnswer(Confirmation.REJECTED) }
        },
        title = { Text(title) },
        text = {
            Column(Modifier.focusRequester(keyboard).focusable(), verticalArrangement = Arrangement.spacedBy(12.dp), content = what)
        },
        confirmButton = {
            TextButton(onClick = { onAnswer(Confirmation.APPROVED) }, enabled = seen && settled) { Text(approve) }
        },
        dismissButton = { TextButton(onClick = { onAnswer(Confirmation.REJECTED) }) { Text(stringResource(Res.string.command_ask_reject)) } },
    )
}

private const val SETTLE_MS = 700L
