package dev.inaki.app.ui.chat

import android.media.MediaPlayer
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import dev.inaki.app.R
import dev.inaki.app.data.media.MediaPin
import dev.inaki.core.api.Attachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What a bubble's attachments can do where they can be fetched (persistent chats, S18). */
class AttachmentActions(
    /** An attachment as a file in the media cache, or null when it cannot be fetched now. */
    val file: suspend (Attachment) -> File?,
    /** Keeps an attachment's file from being evicted while it is shown or plays; close the pin after. */
    val pin: (Attachment) -> MediaPin,
    /** What plays now; an attachment plays under the key `file:<id>`. */
    val playing: VoicePlayback?,
    val onAudio: (Attachment) -> Unit,
    /** Asks where to save the file; the screen opens the system's save dialog. */
    val onSave: (Attachment) -> Unit,
    /** An image attachment as Coil's model: its file comes from the media cache. */
    val image: (Attachment) -> MediaImage,
    val imageLoader: ImageLoader,
    /** An inline image was tapped: the screen opens the viewer at it. */
    val onOpenImage: (Attachment) -> Unit,
    /** Opens a file in the system's default app (S9). */
    val onOpen: (Attachment) -> Unit,
    /** The file id being fetched to open or share, if any. */
    val opening: String?,
    /** Shares a file through the system's share sheet; it is fetched first if needed. */
    val onShare: (Attachment) -> Unit = {},
)

private val MediaWidth = 260.dp
private val AlbumTile = 128.dp

/** The file a message's [caption][ChatBubble.caption] is shown with: the first one fetchable, photos first. */
internal fun captionOwner(files: List<Attachment>): Attachment? {
    val fetchable = files.filter { it.fileId.isNotEmpty() }
    return fetchable.firstOrNull { it.mime.startsWith("image/") } ?: fetchable.firstOrNull()
}

/**
 * A bubble's files (RF-O2): photos inline, several as an album; a player for audio and video;
 * a download card for anything else. Without [actions], or without a file id (an ephemeral
 * chat's files cannot be fetched), each is shown by its name. Each fetchable file gets its
 * details strip, with [caption] on the [captionOwner]'s.
 */
@Composable
internal fun Attachments(files: List<Attachment>, actions: AttachmentActions?, caption: String? = null) {
    if (files.isEmpty()) return
    if (actions == null) {
        files.forEach { AttachmentChip(it) }
        caption?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    val (fetchable, local) = files.partition { it.fileId.isNotEmpty() }
    val photos = fetchable.filter { it.mime.startsWith("image/") }
    val owner = captionOwner(files)
    val details: @Composable (Attachment) -> Unit = { file ->
        FileDetails(file, caption.takeIf { file == owner }, actions)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when {
            photos.size == 1 -> WithDetails({ InlineImage(photos.single(), actions, MediaWidth) }) { details(photos.single()) }
            // An album: its strips, one a photo, under the grid and as wide as it.
            photos.size > 1 -> WithDetails(
                media = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        photos.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                row.forEach { InlineImage(it, actions, AlbumTile, square = true) }
                            }
                        }
                    }
                },
                details = { Column { photos.forEach { details(it) } } },
            )
        }
        (fetchable - photos.toSet()).forEach { file ->
            WithDetails({
                Box(Modifier.testTag("media:${file.fileId}")) {
                    when {
                        file.mime.startsWith("audio/") -> AudioRow(file, actions)
                        file.mime.startsWith("video/") -> VideoAttachment(file, actions)
                        else -> DownloadCard(file, opening = actions.opening == file.fileId, onOpen = { actions.onOpen(file) }, onSave = { actions.onSave(file) })
                    }
                }
            }) { details(file) }
        }
        local.forEach { AttachmentChip(it) }
    }
}

internal sealed interface Loaded<out T> {
    data object Loading : Loaded<Nothing>
    data class Ready<T>(val value: T) : Loaded<T>
    data object Failed : Loaded<Nothing>
}

@Composable
private fun InlineImage(file: Attachment, actions: AttachmentActions, width: Dp, square: Boolean = false) {
    // On screen, the image is in use: the cache does not evict its file.
    DisposableEffect(file.fileId) {
        val pin = actions.pin(file)
        onDispose { pin.close() }
    }
    // Half the viewport's height at most (S6); the space is reserved from the server's size when it sent one.
    val maxHeight = (LocalConfiguration.current.screenHeightDp / 2).dp
    var aspect by remember(file.fileId) { mutableStateOf(file.aspectRatio) }
    var loading by remember(file.fileId) { mutableStateOf(true) }
    var failed by remember(file.fileId) { mutableStateOf(false) }
    if (failed) {
        Text(
            stringResource(R.string.chat_media_unavailable, file.name),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        return
    }
    val box = when {
        square -> ImageBox(width, width)
        else -> aspect?.let { fitImage(it, width, maxHeight) } ?: ImageBox(UNKNOWN_SIZE, UNKNOWN_SIZE)
    }
    Box(Modifier.size(box.width, box.height).testTag("image:${file.fileId}"), contentAlignment = Alignment.Center) {
        // Decoded for the most room the image can take, not for the box it has now: before its shape is
        // known the box is a small square, and a bitmap that size would be blown up, pixelated.
        val context = LocalContext.current
        val density = LocalDensity.current
        val request = remember(file.fileId, width, maxHeight, square, density) {
            val (w, h) = with(density) { width.roundToPx() to (if (square) width else maxHeight).roundToPx() }
            ImageRequest.Builder(context).data(actions.image(file)).size(w, h).build()
        }
        AsyncImage(
            model = request,
            contentDescription = file.name,
            imageLoader = actions.imageLoader,
            contentScale = if (square) ContentScale.Crop else ContentScale.Fit,
            onState = { state ->
                loading = state is AsyncImagePainter.State.Loading
                when (state) {
                    is AsyncImagePainter.State.Success -> {
                        val size = state.painter.intrinsicSize
                        if (aspect == null && size.isSpecified && size.height > 0f) aspect = size.width / size.height
                    }
                    is AsyncImagePainter.State.Error -> failed = true
                    else -> Unit
                }
            },
            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).clickable { actions.onOpenImage(file) },
        )
        if (loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
    }
}

private val UNKNOWN_SIZE = 120.dp

@Composable
private fun AudioRow(file: Attachment, actions: AttachmentActions) {
    val playback = actions.playing?.takeIf { it.key == "file:${file.fileId}" }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (playback?.loading == true) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            IconButton(onClick = { actions.onAudio(file) }, modifier = Modifier.size(32.dp)) {
                if (playback != null && !playback.paused) {
                    Icon(StopIcon, contentDescription = stringResource(R.string.chat_media_stop))
                } else {
                    Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.chat_media_play))
                }
            }
        }
        FileName(file)
    }
}

@Composable
private fun VideoAttachment(file: Attachment, actions: AttachmentActions) {
    var playing by remember { mutableStateOf(false) }
    if (!playing) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconButton(onClick = { playing = true }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.chat_media_play))
            }
            FileName(file)
        }
        return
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
        Loaded.Loading -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        Loaded.Failed -> Text(
            stringResource(R.string.chat_media_unavailable, file.name),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        is Loaded.Ready -> InlineVideo(shown.value, file.name, onEnd = { playing = false })
    }
}

/** Plays a video from its file in the media cache on a surface in the bubble. */
@Composable
private fun InlineVideo(video: File, name: String, onEnd: () -> Unit) {
    val player = remember { MediaPlayer() }
    var aspect by remember { mutableFloatStateOf(16f / 9f) }
    DisposableEffect(player) { onDispose { player.release() } }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AndroidView(
            factory = { context ->
                SurfaceView(context).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            runCatching {
                                player.setDisplay(holder)
                                player.setDataSource(video.path)
                                player.setOnVideoSizeChangedListener { _, w, h -> if (w > 0 && h > 0) aspect = w.toFloat() / h }
                                player.setOnPreparedListener { it.start() }
                                player.setOnCompletionListener { onEnd() }
                                player.setOnErrorListener { _, _, _ -> onEnd(); true }
                                player.prepareAsync()
                            }.onFailure { onEnd() }
                        }

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            runCatching { player.setDisplay(null) }
                        }
                    })
                }
            },
            modifier = Modifier.width(MediaWidth).aspectRatio(aspect).clip(RoundedCornerShape(12.dp)).clickable { onEnd() },
        )
        Text(name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DownloadCard(file: Attachment, opening: Boolean, onOpen: () -> Unit, onSave: () -> Unit) {
    val context = LocalContext.current
    Surface(Modifier.width(MediaWidth), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 4.dp)) {
            FileName(file)
            if (file.size > 0) {
                Text(Formatter.formatShortFileSize(context, file.size), style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                // Open: the system's default app. Download: "save to device", where the person chooses.
                if (opening) {
                    CircularProgressIndicator(Modifier.padding(horizontal = 12.dp).size(18.dp), strokeWidth = 2.dp)
                } else {
                    TextButton(onClick = onOpen) { Text(stringResource(R.string.chat_file_open)) }
                }
                TextButton(onClick = onSave) { Text(stringResource(R.string.chat_file_download)) }
            }
        }
    }
}

@Composable
private fun FileName(file: Attachment) {
    Text(file.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Copies a downloaded file to where the system's save dialog put it. */
class ContentFileSaver(private val resolver: android.content.ContentResolver) : FileSaver {
    override suspend fun write(target: String, source: File) = withContext(Dispatchers.IO) {
        val out = resolver.openOutputStream(android.net.Uri.parse(target)) ?: throw java.io.IOException("Cannot write $target")
        out.use { sink -> source.inputStream().use { it.copyTo(sink) } }
        Unit
    }
}
