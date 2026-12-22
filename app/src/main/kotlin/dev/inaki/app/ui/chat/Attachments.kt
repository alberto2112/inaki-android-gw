package dev.inaki.app.ui.chat

import androidx.core.net.toUri
import androidx.compose.ui.platform.LocalWindowInfo
import android.media.MediaPlayer
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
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
import dev.inaki.app.ui.artifact.ArtifactAttachment
import dev.inaki.app.ui.artifact.ArtifactVersion
import dev.inaki.core.api.Attachment
import dev.inaki.core.artifacts.ArtifactResult
import dev.inaki.core.artifacts.isArtifact
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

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
    /** The loaded track's position, seek and stop; null where there is no player to ask. */
    val audio: AudioControls? = null,
    /** An artifact fetched and unpacked to show inline (artifacts-iart); null shows it as a file card. */
    val artifact: (suspend (Attachment) -> ArtifactResult?)? = null,
    /** The artifacts a later message replaced, by file id: they fold into a stub. */
    val artifactVersions: Map<String, ArtifactVersion> = emptyMap(),
    /** Scrolls to the message with this id, where an artifact's newest version is. */
    val onGoToMessage: (Long) -> Unit = {},
    /** Where on the server each file lives, by file id, when the agent said so ([filePaths]). */
    val filePaths: Map<String, String> = emptyMap(),
)

/**
 * Each file's server path, by file id. A path the agent wrote (in the file's own message or in a
 * later answer that echoes it) belongs to the newest file of that name up to that message: an
 * artifact's versions share a name, each with its own path.
 */
internal fun filePaths(messages: List<ChatBubble>): Map<String, String> {
    val newestByName = mutableMapOf<String, String>()
    val paths = mutableMapOf<String, String>()
    for (bubble in messages) {
        bubble.attachments.filter { it.fileId.isNotEmpty() }.forEach { newestByName[it.name] = it.fileId }
        bubble.filePaths.forEach { (name, path) -> newestByName[name]?.let { paths[it] = path } }
    }
    return paths
}

internal val MediaWidth = 260.dp
private val AlbumTile = 128.dp

/** The file a message's [caption][ChatBubble.caption] is shown with: the first one fetchable, photos first. */
internal fun captionOwner(files: List<Attachment>): Attachment? {
    val fetchable = files.filter { it.fileId.isNotEmpty() }
    return fetchable.firstOrNull { it.mime.startsWith("image/") } ?: fetchable.firstOrNull()
}

/**
 * A bubble's files (RF-O2): photos inline, several as an album; a player for audio and video;
 * an artifact's page (artifacts-iart); a download card for anything else. Without [actions], or without a file id (an ephemeral
 * chat's files cannot be fetched), each is shown by its name. Each fetchable file gets its
 * details strip, with [caption] on the [captionOwner]'s.
 */
@Composable
internal fun Attachments(
    files: List<Attachment>,
    actions: AttachmentActions?,
    caption: String? = null,
    /** Holding a photo, which takes its own touches, does what holding the message does. */
    onHold: (() -> Unit)? = null,
) {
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
        FileDetails(file, caption.takeIf { file == owner }, actions, path = actions.filePaths[file.fileId])
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when {
            photos.size == 1 -> WithDetails({ InlineImage(photos.single(), actions, MediaWidth, onHold = onHold) }) { details(photos.single()) }
            // An album: its strips, one a photo, under the grid and as wide as it.
            photos.size > 1 -> WithDetails(
                media = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        photos.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                row.forEach { InlineImage(it, actions, AlbumTile, square = true, onHold = onHold) }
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
                    val artifact = actions.artifact
                    when {
                        artifact != null && file.isArtifact -> ArtifactAttachment(file, artifact, actions.artifactVersions[file.fileId], actions.onGoToMessage)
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
private fun InlineImage(file: Attachment, actions: AttachmentActions, width: Dp, square: Boolean = false, onHold: (() -> Unit)? = null) {
    // On screen, the image is in use: the cache does not evict its file.
    DisposableEffect(file.fileId) {
        val pin = actions.pin(file)
        onDispose { pin.close() }
    }
    // Half the viewport's height at most (S6); the space is reserved from the server's size when it sent one.
    val maxHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } / 2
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
    // A quiet tile holds the place while the photo loads, so the spinner does not float on nothing.
    val placeholder = if (loading) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent
    Box(
        Modifier.size(box.width, box.height).clip(MediaShape).background(placeholder).testTag("image:${file.fileId}"),
        contentAlignment = Alignment.Center,
    ) {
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
            modifier = Modifier.fillMaxSize().clip(MediaShape).combinedClickable(onLongClick = onHold) { actions.onOpenImage(file) },
        )
        if (loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
    }
}

private val UNKNOWN_SIZE = 120.dp

@Composable
private fun AudioRow(file: Attachment, actions: AttachmentActions) {
    AudioBubble(
        title = file.name,
        durationMs = file.durationMs,
        playback = actions.playing?.takeIf { it.key == "file:${file.fileId}" },
        onToggle = { actions.onAudio(file) },
        controls = actions.audio,
        contained = true,
        restMeta = typeLabel(file),
    )
}

@Composable
private fun VideoAttachment(file: Attachment, actions: AttachmentActions) {
    var playing by remember { mutableStateOf(false) }
    if (!playing) {
        // At rest it is the same card as an audio: the play button, its name, its length or kind.
        MediaCard(
            leading = {
                FilledIconButton(onClick = { playing = true }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.chat_media_play))
                }
            },
            title = file.name,
            meta = file.durationMs?.let(::formatDuration) ?: typeLabel(file),
        )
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
internal fun InlineVideo(
    video: File,
    name: String,
    onEnd: () -> Unit,
    /** As wide as its container (the library's viewer) instead of a bubble's width. */
    fillWidth: Boolean = false,
    /** A tap on the picture stops it (the bubble); the library's viewer has its own controls. */
    tapToStop: Boolean = true,
) {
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
            modifier = (if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(MediaWidth)).aspectRatio(aspect).clip(MediaShape).let { if (tapToStop) it.clickable { onEnd() } else it },
        )
        Text(name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DownloadCard(file: Attachment, opening: Boolean, onOpen: () -> Unit, onSave: () -> Unit) {
    val context = LocalContext.current
    MediaCard(
        leading = {
            // A file cannot play: a tonal tile with its kind instead of the round play button.
            Surface(Modifier.size(40.dp), shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(FileIcon, contentDescription = null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
        },
        title = file.name,
        meta = listOfNotNull(typeLabel(file), file.size.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) })
            .joinToString(" · ").ifEmpty { null },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
            // Open: the system's default app. Download: "save to device", where the person chooses.
            if (opening) {
                Box(Modifier.size(width = 64.dp, height = 40.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            } else {
                TextButton(onClick = onOpen) { Text(stringResource(R.string.chat_file_open)) }
            }
            TextButton(onClick = onSave) { Text(stringResource(R.string.chat_file_download)) }
        }
    }
}

/**
 * The card an agent's audio, video at rest and other files share: a 40 dp lead (play button or
 * file tile), the name cut in the middle so its end and extension stay, a meta line, and an
 * optional [footer] for actions.
 */
@Composable
internal fun MediaCard(
    leading: @Composable () -> Unit,
    title: String,
    meta: String?,
    footer: (@Composable () -> Unit)? = null,
) {
    Surface(Modifier.width(MediaWidth), shape = MediaShape, color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(MediaCardPadding)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { leading() }
                Column(Modifier.weight(1f).padding(end = 4.dp)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                    if (meta != null) {
                        Text(
                            meta,
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            footer?.invoke()
        }
    }
}

internal val MediaShape = RoundedCornerShape(12.dp)

/** The inset of a media card's content; the details strip under it starts at the same edge. */
internal val MediaCardPadding = 8.dp

/** A file's kind for people: its extension (`OGG`, `PDF`), else its mime subtype; null when neither says. */
internal fun typeLabel(file: Attachment): String? {
    val ext = file.name.substringAfterLast('.', "").takeIf { it.length in 1..5 && it.all(Char::isLetterOrDigit) }
    val sub = file.mime.substringAfter('/', "").substringBefore(';').takeIf { it.isNotBlank() && it.length <= 8 }
    return (ext ?: sub)?.uppercase(Locale.ROOT)
}

internal val FileIcon: ImageVector by lazy {
    ImageVector.Builder("File", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            addPathNodes("M14,2H6C4.9,2 4,2.9 4,4v16c0,1.1 0.89,2 1.99,2H18c1.1,0 2,-0.9 2,-2V8L14,2zM18,20H6V4h7v5h5V20z"),
            fill = SolidColor(Color.Black),
        )
        .build()
}

/** Copies a downloaded file to where the system's save dialog put it. */
class ContentFileSaver(private val resolver: android.content.ContentResolver) : FileSaver {
    override suspend fun write(target: String, source: File) = withContext(Dispatchers.IO) {
        val out = resolver.openOutputStream(target.toUri()) ?: throw java.io.IOException("Cannot write $target")
        out.use { sink -> source.inputStream().use { it.copyTo(sink) } }
        Unit
    }
}
