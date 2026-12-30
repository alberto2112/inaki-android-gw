package dev.inaki.desktop.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.PlatformContext
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import dev.inaki.app.ui.chat.readableSize
import dev.inaki.app.ui.chat.typeLabel
import dev.inaki.app.ui.share.ShareViewModel
import dev.inaki.app.ui.share.SharedFile
import dev.inaki.core.api.Attachment
import dev.inaki.desktop.files.files
import dev.inaki.desktop.files.letGo
import dev.inaki.desktop.files.toSend
import dev.inaki.desktop.resources.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import java.awt.datatransfer.DataFlavor
import java.io.File
import java.io.IOException

/**
 * The files chosen for the message being written in a session. They are read when it is sent.
 * What is chosen gets here also when the person went on to another session: [scope] is not of the screen.
 */
@Stable
class Picking(private val scope: CoroutineScope) {
    var files by mutableStateOf<List<SharedFile>>(emptyList())
        private set

    /** Why some of the last ones are not here, until [leftOutShown]. */
    var leftOut by mutableStateOf<LeftOut?>(null)
        private set

    fun leftOutShown() {
        leftOut = null
    }

    /** Adds what is [chosen], once it is. */
    fun attach(chosen: suspend () -> List<File>) {
        scope.launch {
            val (found, not) = try {
                chosen().let { files -> withContext(Dispatchers.IO) { files.toSend() } }
            } catch (_: IOException) {
                emptyList<SharedFile>() to LeftOut.UNREADABLE
            }
            leftOut = add(found) ?: not
        }
    }

    /**
     * Whether they fit in one message. The ones of a message that came back may be too many together
     * with the ones chosen since: it is told, and none is taken out without the person.
     */
    fun fit(): Boolean {
        leftOut = when {
            files.size > MAX_FILES -> LeftOut.TOO_MANY
            files.sumOf { it.size ?: 0 } > MAX_BYTES -> LeftOut.TOO_LARGE
            else -> return true
        }
        return false
    }

    /** Adds [more], once each, while they fit in a message. Says why, when some were left out. */
    fun add(more: List<SharedFile>): LeftOut? {
        var why: LeftOut? = null
        more.filter { new -> files.none { it.ref == new.ref } }.distinctBy { it.ref }.forEach { file ->
            when {
                files.size >= MAX_FILES -> LeftOut.TOO_MANY
                (files + file).sumOf { it.size ?: 0 } > MAX_BYTES -> LeftOut.TOO_LARGE
                else -> null
            }.let { reason ->
                if (reason == null) files = files + file else letGo(file)
                why = why ?: reason
            }
        }
        return why
    }

    fun remove(file: SharedFile) {
        files = files - file
        letGo(file)
    }

    /** All of them, to be sent: none are left here. */
    fun take(): List<SharedFile> = files.also { files = emptyList() }

    /** Puts back the ones of a message that was not sent, before what was chosen since. */
    fun restore(returned: List<SharedFile>) {
        files = (returned + files).distinctBy { it.ref }
    }
}

/** Why a file cannot go with the message. */
enum class LeftOut { FOLDER, TOO_MANY, TOO_LARGE, UNREADABLE }

/** What the server takes in one message (`uploads.py`). */
internal const val MAX_FILES = 10

/** Its default for a whole message, less some room for the text. It checks again. */
private const val MAX_BYTES = ShareViewModel.MAX_UPLOAD_BYTES - 128 * 1024

/** These as files to send, and why some of them are not. It reads the disk. */
internal fun List<File>.toSend(): Pair<List<SharedFile>, LeftOut?> {
    val (there, not) = partition { it.isFile }
    return there.map { it.toSend() } to if (not.isEmpty()) null else if (not.any { it.isDirectory }) LeftOut.FOLDER else LeftOut.UNREADABLE
}

@Composable
internal fun LeftOut.text(): String = when (this) {
    LeftOut.FOLDER -> stringResource(Res.string.attach_folder)
    LeftOut.TOO_MANY -> stringResource(Res.string.attach_too_many, MAX_FILES)
    LeftOut.TOO_LARGE -> stringResource(Res.string.attach_too_large, readableSize(ShareViewModel.MAX_UPLOAD_BYTES))
    LeftOut.UNREADABLE -> stringResource(Res.string.attach_unreadable)
}

/** What goes with the message, over where it is written; each can be taken out. */
@Composable
internal fun PickedRow(picking: Picking, modifier: Modifier = Modifier) {
    if (picking.files.isEmpty()) return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        picking.files.forEach { PickedFile(it, onRemove = { picking.remove(it) }) }
    }
}

@Composable
private fun PickedFile(file: SharedFile, onRemove: () -> Unit) {
    val shown = remember(file) { Attachment("", file.name, file.mime, file.size ?: 0) }
    Surface(shape = SHAPE, color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(Modifier.width(WIDTH).padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Thumbnail(file)
            Column(Modifier.weight(1f)) {
                Text(file.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                val facts = listOfNotNull(typeLabel(shown), file.size?.let(::readableSize))
                Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onRemove, Modifier.size(28.dp)) {
                Icon(CloseIcon, contentDescription = stringResource(Res.string.chat_attach_remove, file.name), Modifier.size(16.dp))
            }
        }
    }
}

/** The picture itself, when it can be drawn. */
@Composable
private fun Thumbnail(file: SharedFile) {
    var drawn by remember(file.ref) { mutableStateOf(isDrawn(file.mime)) }
    Box(Modifier.size(THUMBNAIL).clip(SHAPE), contentAlignment = Alignment.Center) {
        if (!drawn) return@Box Icon(FileIcon, contentDescription = null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
        val side = with(LocalDensity.current) { THUMBNAIL.roundToPx() }
        AsyncImage(
            model = remember(file.ref, side) { ImageRequest.Builder(PlatformContext.INSTANCE).data(File(file.ref)).size(side).build() },
            contentDescription = null,
            imageLoader = pictures,
            modifier = Modifier.matchParentSize(),
            contentScale = ContentScale.Crop,
            onState = { if (it is AsyncImagePainter.State.Error) drawn = false },
        )
    }
}

/** Takes the files that are dropped over [content], and says so while they are over it. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DropArea(enabled: Boolean, onDrop: (List<File>) -> Unit, content: @Composable () -> Unit) {
    var over by remember { mutableStateOf(false) }
    val dropped by rememberUpdatedState(onDrop)
    val open by rememberUpdatedState(enabled)
    val target = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) {
                over = true
            }

            override fun onExited(event: DragAndDropEvent) {
                over = false
            }

            override fun onEnded(event: DragAndDropEvent) {
                over = false
            }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                over = false
                return event.awtTransferable.files().also { if (it.isNotEmpty()) dropped(it) }.isNotEmpty()
            }
        }
    }
    Box(Modifier.fillMaxSize().dragAndDropTarget({ open && it.awtTransferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor) }, target)) {
        content()
        if (over) {
            Box(
                Modifier.fillMaxSize().padding(12.dp).clip(SHAPE).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f))
                    .border(2.dp, MaterialTheme.colorScheme.primary, SHAPE),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(Res.string.chat_drop_here), style = MaterialTheme.typography.titleMedium) }
        }
    }
}

private val SHAPE = RoundedCornerShape(12.dp)
private val THUMBNAIL = 44.dp
private val WIDTH = 236.dp
