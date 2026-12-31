package dev.inaki.desktop.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.PlatformContext
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.size.Size as DrawnSize
import dev.inaki.core.api.Attachment
import dev.inaki.desktop.artifacts.PageStepsAside
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.exp
import kotlin.math.min

/**
 * The picture [shown] over the whole window: the arrows go through [all] of them, the wheel comes
 * closer, dragging moves it and Escape closes.
 */
@Composable
internal fun PictureViewer(
    shown: Attachment,
    all: List<Attachment>,
    files: FileActions,
    notices: SnackbarHostState,
    onShow: (Attachment) -> Unit,
    onClose: () -> Unit,
    /** Where it comes from, when it is not from what is behind, and the way to there. */
    about: String? = null,
    onGoTo: (() -> Unit)? = null,
) {
    val here = all.indexOfFirst { it.fileId == shown.fileId }
    val previous = all.getOrNull(here - 1)
    val next = if (here < 0) null else all.getOrNull(here + 1)
    PageStepsAside()
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.94f)).focusRequester(focus).focusable().onKeyEvent { event ->
                    val pressed = event.type == KeyEventType.KeyDown
                    when (event.key) {
                        Key.DirectionLeft -> if (pressed && previous != null) onShow(previous)
                        Key.DirectionRight -> if (pressed && next != null) onShow(next)
                        Key.Escape -> if (pressed) onClose()
                        else -> return@onKeyEvent false
                    }
                    true
                },
            ) {
                // Below the window's own buttons, which stay on top of everything.
                Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 32.dp, end = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val place = if (here >= 0 && all.size > 1) "  ·  ${here + 1} / ${all.size}" else ""
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(shown.name + place, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        about?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    onGoTo?.let { TextButton(onClick = it) { Text(stringResource(Res.string.audio_go_to_message), color = Color.White) } }
                    TextButton(onClick = { files.onOpen(shown) }, enabled = files.opening == null) { Text(stringResource(Res.string.file_open), color = Color.White) }
                    TextButton(onClick = { files.onSave(shown) }) { Text(stringResource(Res.string.file_save), color = Color.White) }
                    IconButton(onClick = onClose) { Icon(CloseIcon, contentDescription = stringResource(Res.string.viewer_close)) }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    key(shown.fileId) { LargePicture(shown, files) }
                    if (previous != null) {
                        IconButton(onClick = { onShow(previous) }, Modifier.align(Alignment.CenterStart).padding(8.dp)) {
                            Icon(PreviousIcon, contentDescription = stringResource(Res.string.viewer_previous))
                        }
                    }
                    if (next != null) {
                        IconButton(onClick = { onShow(next) }, Modifier.align(Alignment.CenterEnd).padding(8.dp)) {
                            Icon(NextIcon, contentDescription = stringResource(Res.string.viewer_next))
                        }
                    }
                    SnackbarHost(notices, Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }
}

@Composable
private fun LargePicture(file: Attachment, files: FileActions) {
    val zoom = remember { Zoom() }
    var room by remember { mutableStateOf(Size.Zero) }
    var drawn by remember { mutableStateOf(Size.Zero) }
    var failed by remember { mutableStateOf(false) }
    // Its own size, or less when it does not fit.
    val picture = if (drawn.minDimension <= 0f || room.minDimension <= 0f) Size.Zero else drawn * min(1f, min(room.width / drawn.width, room.height / drawn.height))

    Box(
        Modifier.fillMaxSize().clipToBounds().onSizeChanged { room = it.toSize() }
            .pointerInput(picture, room) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type != PointerEventType.Scroll) continue
                        val change = event.changes.first()
                        zoom.by(exp(-change.scrollDelta.y * WHEEL), change.position - room.centre, picture, room)
                        change.consume()
                    }
                }
            }
            .pointerInput(picture, room) { detectDragGestures { _, by -> zoom.drag(by, picture, room) } }
            .pointerInput(picture, room) { detectTapGestures(onDoubleTap = { zoom.toggle(it - room.centre, picture, room) }) },
        contentAlignment = Alignment.Center,
    ) {
        val request = remember { ImageRequest.Builder(PlatformContext.INSTANCE).data(files.image(file)).size(DrawnSize.ORIGINAL).build() }
        AsyncImage(
            model = request,
            contentDescription = file.name,
            imageLoader = pictures,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom.scale
                scaleY = zoom.scale
                translationX = zoom.offset.x
                translationY = zoom.offset.y
            },
            contentScale = ContentScale.Inside,
            onState = { state ->
                failed = state is AsyncImagePainter.State.Error
                if (state is AsyncImagePainter.State.Success) drawn = Size(state.result.image.width.toFloat(), state.result.image.height.toFloat())
            },
        )
        when {
            failed -> Text(stringResource(Res.string.file_unavailable, file.name))
            drawn == Size.Zero -> CircularProgressIndicator(color = Color.White)
        }
    }
}

private val Size.centre get() = Offset(width / 2, height / 2)

/** How much a step of the wheel comes closer. */
private const val WHEEL = 0.1f
