package dev.inaki.app.ui.chat

import androidx.compose.animation.core.SnapSpec
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.inaki.app.R
import dev.inaki.app.ui.library.MessageIcon
import dev.inaki.app.ui.library.SaveIcon
import dev.inaki.app.ui.library.VideoIcon
import dev.inaki.core.api.Attachment
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import java.io.File

/**
 * Who sent a file and where, for the library's viewer panel (media-library S8): [sender] is the whole
 * line ("Enviado por Iñaki"), null when the server does not say; [where] is the chat and the date.
 */
internal data class ViewerOrigin(
    val sender: String?,
    val where: String,
    /** The letter in the sender's circle. */
    val initial: String,
    /** The file is in a message the chat can be opened on; false when the server has no message for it. */
    val canGoToMessage: Boolean,
)

/**
 * The session's images full screen (S6): swipe between them, pinch or double-tap to zoom, back
 * closes. A full-screen dialog rather than a route: it shows the chat's own list of images as it
 * is now (no ids to pass through the navigation), and back leaves the chat exactly as it was.
 */
@Composable
internal fun ImageViewer(
    images: List<Attachment>,
    start: Int,
    actions: AttachmentActions,
    onClose: () -> Unit,
    /**
     * Where the older history continues, or null when there is no more of it: the chat's message
     * id, or the library's `next_cursor`. Opaque here: only a change of it asks for another page.
     */
    olderCursor: Any? = null,
    /** An older page of the chat is on its way. */
    loadingOlder: Boolean = false,
    /** Asks the chat for its next older page; the images that come in are put in front of [images]. */
    onLoadOlder: () -> Unit = {},
    /** The caption sent with an image, by file id. */
    captions: Map<String, String> = emptyMap(),
    /** The library's panel under each file: who sent it, where, and the way to its message (media-library S8). */
    origin: ((Attachment) -> ViewerOrigin)? = null,
    onGoToMessage: (Attachment) -> Unit = {},
    /** The library's save button; none without it. */
    onSave: ((Attachment) -> Unit)? = null,
) {
    if (images.isEmpty()) return
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val pager = rememberPagerState(initialPage = start.coerceIn(0, images.lastIndex)) { images.size }
            // The oldest image loaded is the edge of what the chat has: from there, older pages come in.
            // Once per cursor (a page that brings no image moves it and the next one is asked); a
            // failed page leaves it where it was, so it does not loop.
            val loading by rememberUpdatedState(loadingOlder)
            val atOldest = pager.currentPage == 0
            LaunchedEffect(atOldest, olderCursor, images.size) {
                if (atOldest && olderCursor != null && !loading) onLoadOlder()
            }
            // Keyed by file: images put in front do not move the viewer off the one being looked at.
            HorizontalPager(pager, Modifier.fillMaxSize(), key = { images[it].fileId }) { page ->
                ViewerPage(images[page], actions, current = pager.settledPage == page)
            }
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(
                    onClick = onClose,
                    colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
                ) { Icon(Icons.Default.Close, contentDescription = stringResource(R.string.chat_image_close)) }
                Text(
                    images[pager.currentPage].name,
                    Modifier.weight(1f),
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.chat_image_position, pager.currentPage + 1, images.size),
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                )
                val current = images[pager.currentPage]
                if (actions.opening == current.fileId) {
                    CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), color = Color.White, strokeWidth = 2.dp)
                } else {
                    IconButton(
                        onClick = { actions.onShare(current) },
                        colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
                    ) { Icon(Icons.Default.Share, contentDescription = stringResource(R.string.chat_file_share)) }
                }
            }
            val current = images[pager.currentPage]
            if (origin != null) {
                ViewerOriginPanel(origin(current), onGoToMessage = { onGoToMessage(current) }, onSave = onSave?.let { save -> { save(current) } }, Modifier.align(Alignment.BottomCenter))
            } else {
                captions[current.fileId]?.let { caption ->
                    ViewerCaption(current, caption, Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }
}

/** Who sent the file on screen and where, with "Ir al mensaje" and save (media-library S8). */
@Composable
private fun ViewerOriginPanel(origin: ViewerOrigin, onGoToMessage: () -> Unit, onSave: (() -> Unit)?, modifier: Modifier) {
    Column(
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 40.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(Modifier.size(40.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                Box(contentAlignment = Alignment.Center) {
                    Text(origin.initial, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
            Column(Modifier.weight(1f)) {
                origin.sender?.let { Text(it, color = Color.White, style = MaterialTheme.typography.titleSmall) }
                Text(
                    origin.where,
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(onClick = onGoToMessage, enabled = origin.canGoToMessage, modifier = Modifier.weight(1f)) {
                Icon(MessageIcon, contentDescription = null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.library_go_to_message))
            }
            onSave?.let { save ->
                OutlinedIconButton(onClick = save, colors = IconButtonDefaults.outlinedIconButtonColors(contentColor = Color.White)) {
                    Icon(SaveIcon, contentDescription = stringResource(R.string.library_save_device))
                }
            }
        }
    }
}

/** The caption over the bottom of the image: its first line, or all of it and the file's facts once expanded. */
@Composable
private fun ViewerCaption(file: Attachment, caption: String, modifier: Modifier) {
    var expanded by rememberSaveable(file.fileId) { mutableStateOf(false) }
    val context = LocalContext.current
    Column(
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 4.dp, top = 32.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                caption,
                Modifier.weight(1f).padding(bottom = 12.dp),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(
                onClick = { expanded = !expanded },
                colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
            ) {
                Icon(
                    if (expanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                    stringResource(if (expanded) R.string.chat_file_details_hide else R.string.chat_file_details_show),
                )
            }
        }
        if (expanded) {
            Text(
                allFacts(context, file).joinToString(" · ") { it.second },
                Modifier.padding(end = 12.dp, bottom = 8.dp),
                color = Color.White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** A video page: its play button, and the video itself once it is started; a page swiped away stops it. */
@Composable
private fun ViewerVideo(file: Attachment, actions: AttachmentActions, current: Boolean) {
    var playing by remember(file.fileId) { mutableStateOf(false) }
    LaunchedEffect(current) { if (!current) playing = false }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (!playing) {
            IconButton(onClick = { playing = true }, modifier = Modifier.size(96.dp)) {
                Icon(VideoIcon, contentDescription = stringResource(R.string.chat_media_play), Modifier.size(72.dp), tint = Color.White)
            }
            return@Box
        }
        // The file is in use while the video is on screen: the cache does not evict it.
        DisposableEffect(file.fileId) {
            val pin = actions.pin(file)
            onDispose { pin.close() }
        }
        val video by produceState<Loaded<File>>(Loaded.Loading, file.fileId) {
            value = actions.file(file)?.let { Loaded.Ready(it) } ?: Loaded.Failed
        }
        when (val shown = video) {
            Loaded.Loading -> CircularProgressIndicator(color = Color.White)
            Loaded.Failed -> Text(stringResource(R.string.chat_media_unavailable, file.name), color = Color.White)
            is Loaded.Ready -> InlineVideo(shown.value, file.name, onEnd = { playing = false }, modifier = Modifier.fillMaxWidth(), tapToStop = false)
        }
    }
}

@Composable
private fun ViewerPage(file: Attachment, actions: AttachmentActions, current: Boolean) {
    if (file.mime.startsWith("video/")) {
        ViewerVideo(file, actions, current)
        return
    }
    // A page on screen (or about to be) is in use: the cache does not evict its file.
    DisposableEffect(file.fileId) {
        val pin = actions.pin(file)
        onDispose { pin.close() }
    }
    val state = rememberZoomableImageState()
    // A page swiped away comes back at its natural size, not as it was left.
    LaunchedEffect(current) {
        if (!current) state.zoomableState.resetZoom(animationSpec = SnapSpec())
    }
    val local by produceState<Loaded<File>>(Loaded.Loading, file.fileId) {
        value = actions.file(file)?.let { Loaded.Ready(it) } ?: Loaded.Failed
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (val shown = local) {
            Loaded.Loading -> CircularProgressIndicator(color = Color.White)
            Loaded.Failed -> Text(stringResource(R.string.chat_media_unavailable, file.name), color = Color.White)
            // The file itself: the zoom reads regions of it without decoding it whole.
            is Loaded.Ready -> ZoomableAsyncImage(
                model = shown.value,
                contentDescription = file.name,
                modifier = Modifier.fillMaxSize(),
                state = state,
                imageLoader = actions.imageLoader,
            )
        }
    }
}
