package dev.inaki.desktop.chat

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import dev.inaki.app.playback.AudioProgress
import dev.inaki.app.ui.artifact.ArtifactVersion
import dev.inaki.app.ui.chat.MediaImage
import dev.inaki.app.ui.chat.MediaImageFetcher
import dev.inaki.app.ui.chat.MediaImageKeyer
import dev.inaki.app.ui.chat.MediaUnavailable
import dev.inaki.app.ui.chat.VoicePlayback
import dev.inaki.app.ui.chat.aspectRatio
import dev.inaki.app.ui.chat.readableSize
import dev.inaki.app.ui.chat.typeLabel
import dev.inaki.core.api.Attachment
import dev.inaki.core.artifacts.isArtifact
import dev.inaki.desktop.artifacts.artifactTitle
import dev.inaki.desktop.artifacts.replacedBy
import dev.inaki.desktop.audio.PauseIcon
import dev.inaki.desktop.audio.PlayIcon
import dev.inaki.desktop.audio.ProgressLine
import dev.inaki.desktop.audio.clock
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.stringResource

/** What can be done with the files of a conversation. */
internal class FileActions(
    /** The server answers: what could not be fetched is worth another try. */
    val online: Boolean,
    /** The id of the file being fetched to open it, if any. */
    val opening: String?,
    val image: (Attachment) -> MediaImage,
    /** Shows a picture large. */
    val onLook: (Attachment) -> Unit,
    val onOpen: (Attachment) -> Unit,
    val onSave: (Attachment) -> Unit,
    val sound: SoundActions,
    /** The artifacts a later message replaced, by file id. */
    val versions: Map<String, ArtifactVersion> = emptyMap(),
)

/** The audios of a conversation, which play here. */
internal class SoundActions(
    /** The one loaded, if it is of this conversation. */
    val playing: VoicePlayback?,
    /** Plays it, pauses it or goes on with it. */
    val onToggle: (Attachment) -> Unit,
    /** The same with the voice note of the message with this key. */
    val onToggleVoice: (String) -> Unit,
    val progress: () -> AudioProgress?,
    val onSeek: (Long) -> Unit,
) {
    fun of(file: Attachment) = playing?.takeIf { it.key == "file:${file.fileId}" }
}

internal val Attachment.isAudio: Boolean get() = fileId.isNotEmpty() && mime.startsWith("audio/")

/** The kinds of picture that can be drawn here; the rest are files like any other. */
private val DRAWN = setOf("image/png", "image/jpeg", "image/jpg", "image/webp", "image/gif", "image/bmp")

internal val Attachment.isPicture: Boolean
    get() = fileId.isNotEmpty() && isDrawn(mime)

internal fun isDrawn(mime: String) = mime.substringBefore(';').trim().lowercase() in DRAWN

/** The one image loader of the chats: nothing is written to a disk cache of its own. */
internal val pictures: ImageLoader by lazy {
    ImageLoader.Builder(PlatformContext.INSTANCE)
        .components {
            add(MediaImageKeyer())
            add(MediaImageFetcher.Factory())
            add(TooLarge())
        }
        .diskCache(null)
        .build()
}

/** The files of a message: its pictures first, together, and a card for each of the others. */
@Composable
internal fun Attachments(attachments: List<Attachment>, files: FileActions) {
    val (shown, others) = attachments.partition { it.isPicture }
    if (shown.size == 1) Picture(shown.single(), files, tile = false)
    if (shown.size > 1) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            shown.forEach { Picture(it, files, tile = true) }
        }
    }
    others.forEach {
        // Without an id it cannot be fetched.
        if (it.fileId.isEmpty()) FileName(it.name) else FileCard(it, files)
    }
}

private sealed interface Drawing {
    data object Loading : Drawing
    data object Done : Drawing

    /** Its file could not be fetched. */
    data object Missing : Drawing

    /** It is here, and it is not a picture that can be drawn. */
    data object Unreadable : Drawing
}

/**
 * Asks [again] for what is [missing] once the connection is back, also when it was still on its way
 * at the cut and gave up later. Once for each [attempt]: what fails with the server there is left alone.
 */
@Composable
internal fun RetryAfterCut(online: Boolean, missing: Boolean, attempt: Any, again: () -> Unit) {
    var cut by remember(attempt) { mutableStateOf(false) }
    LaunchedEffect(online, missing, attempt) { if (!online) cut = true else if (cut && missing) again() }
}

@Composable
private fun Picture(file: Attachment, files: FileActions, tile: Boolean) {
    var attempt by remember(file.fileId) { mutableStateOf(0) }
    var drawing by remember(file.fileId, attempt) { mutableStateOf<Drawing>(Drawing.Loading) }
    var aspect by remember(file.fileId) { mutableStateOf(file.aspectRatio) }
    RetryAfterCut(files.online, missing = drawing == Drawing.Missing, file.fileId to attempt) { attempt += 1 }
    when (drawing) {
        Drawing.Unreadable -> return FileCard(file, files)
        Drawing.Missing -> return Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.file_unavailable, file.name),
                Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = { attempt += 1 }) { Text(stringResource(Res.string.chat_retry)) }
        }
        else -> Unit
    }
    // The room is taken before it loads; a picture smaller than that is not blown up.
    val room = when {
        tile -> Modifier.size(TILE)
        else -> aspect?.let { Modifier.sizeIn(maxWidth = minOf(MAX_WIDTH, (file.width ?: Int.MAX_VALUE).dp), maxHeight = MAX_HEIGHT).aspectRatio(it) }
            ?: Modifier.size(TILE)
    }
    val density = LocalDensity.current
    val request = remember(file.fileId, attempt, tile, density) {
        val (width, height) = with(density) { if (tile) TILE.roundToPx() to TILE.roundToPx() else MAX_WIDTH.roundToPx() to MAX_HEIGHT.roundToPx() }
        ImageRequest.Builder(PlatformContext.INSTANCE).data(files.image(file)).size(width, height).build()
    }
    FileMenu(file, files) {
        Box(
            room.clip(FILE_SHAPE)
                .background(if (drawing == Drawing.Loading) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                .clickable(role = Role.Button) { files.onLook(file) },
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = request,
                contentDescription = file.name,
                imageLoader = pictures,
                modifier = Modifier.matchParentSize(),
                contentScale = if (tile) ContentScale.Crop else ContentScale.Fit,
                onState = { state ->
                    when (state) {
                        is AsyncImagePainter.State.Success -> {
                            val image = state.result.image
                            if (aspect == null && image.width > 0 && image.height > 0) aspect = image.width.toFloat() / image.height
                            drawing = Drawing.Done
                        }
                        is AsyncImagePainter.State.Error ->
                            drawing = if (state.result.throwable is MediaUnavailable) Drawing.Missing else Drawing.Unreadable
                        else -> Unit
                    }
                },
            )
            if (drawing == Drawing.Loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
    }
}

/** A file that opens in another app, or an artifact, beside the chat, or an audio, here: what it is, and what to do with it. */
@Composable
private fun FileCard(file: Attachment, files: FileActions) = FileMenu(file, files) {
    Surface(shape = FILE_SHAPE, color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(
            Modifier.width(CARD_WIDTH).padding(start = 12.dp, top = 8.dp, end = 4.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (file.isAudio) {
                PlayButton(files.sound.of(file), onClick = { files.sound.onToggle(file) })
            } else {
                Icon(if (file.isArtifact) PageIcon else FileIcon, contentDescription = null, Modifier.padding(top = 4.dp).size(28.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Column(Modifier.weight(1f)) {
                val version = files.versions[file.fileId]
                Text(artifactTitle(file, version), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                val kind = if (file.isArtifact) stringResource(Res.string.artifact_kind) else typeLabel(file)
                val facts = listOfNotNull(kind, file.durationMs?.takeIf { it > 0 }?.let(::clock), file.size.takeIf { it > 0 }?.let(::readableSize), version?.let { replacedBy(it) })
                Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (file.isAudio) SoundLine(file, files.sound)
                Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    val opening = files.opening == file.fileId
                    if (opening) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    TextButton(onClick = { files.onOpen(file) }, enabled = !opening) { Text(stringResource(Res.string.file_open)) }
                    TextButton(onClick = { files.onSave(file) }) { Text(stringResource(Res.string.file_save)) }
                }
            }
        }
    }
}

/** What the person said in the voice note of [message]: the bubble around it is its card. */
@Composable
internal fun VoiceCard(message: String, file: Attachment, files: FileActions) = FileMenu(file, files) {
    Row(Modifier.width(VOICE_WIDTH), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        PlayButton(files.sound.of(file), onClick = { files.sound.onToggleVoice(message) })
        Column(Modifier.weight(1f)) {
            Text(stringResource(Res.string.chat_voice_note), style = MaterialTheme.typography.labelLarge)
            if (files.sound.isLoaded(file)) SoundLine(file, files.sound)
            else file.durationMs?.takeIf { it > 0 }?.let { Text(clock(it), style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
internal fun PlayButton(playback: VoicePlayback?, onClick: () -> Unit) {
    FilledIconButton(onClick = { if (playback?.loading != true) onClick() }, Modifier.size(40.dp)) {
        when {
            playback == null || playback.paused -> Icon(PlayIcon, contentDescription = stringResource(Res.string.audio_play))
            playback.loading -> CircularProgressIndicator(Modifier.size(18.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
            else -> Icon(PauseIcon, contentDescription = stringResource(Res.string.audio_pause))
        }
    }
}

private fun SoundActions.isLoaded(file: Attachment) = of(file)?.loading == false

/** Where [file] is, once it is loaded. */
@Composable
private fun SoundLine(file: Attachment, sound: SoundActions) {
    if (sound.isLoaded(file)) ProgressLine(file.fileId, sound.progress, sound.onSeek, Modifier.fillMaxWidth().padding(end = 8.dp), known = file.durationMs)
}

/** The same with the right button, also on what has no buttons of its own. */
@Composable
private fun FileMenu(file: Attachment, files: FileActions, content: @Composable () -> Unit) {
    val open = stringResource(Res.string.file_open)
    val save = stringResource(Res.string.file_save)
    ContextMenuArea(items = { listOf(ContextMenuItem(open) { files.onOpen(file) }, ContextMenuItem(save) { files.onSave(file) }) }, content = content)
}

private val FILE_SHAPE = RoundedCornerShape(12.dp)
private val MAX_WIDTH = 420.dp
private val MAX_HEIGHT = 320.dp
private val TILE = 160.dp
private val CARD_WIDTH = 340.dp
private val VOICE_WIDTH = 280.dp
