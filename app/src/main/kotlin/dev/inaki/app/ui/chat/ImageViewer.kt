package dev.inaki.app.ui.chat

import androidx.compose.animation.core.SnapSpec
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.inaki.app.R
import dev.inaki.core.api.Attachment
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import java.io.File

/**
 * The session's images full screen (S6): swipe between them, pinch or double-tap to zoom, back
 * closes. A full-screen dialog rather than a route: it shows the chat's own list of images as it
 * is now (no ids to pass through the navigation), and back leaves the chat exactly as it was.
 */
@Composable
internal fun ImageViewer(images: List<Attachment>, start: Int, actions: AttachmentActions, onClose: () -> Unit) {
    if (images.isEmpty()) return
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val pager = rememberPagerState(initialPage = start.coerceIn(0, images.lastIndex)) { images.size }
            HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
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
                    Modifier.padding(end = 16.dp),
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun ViewerPage(file: Attachment, actions: AttachmentActions, current: Boolean) {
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
