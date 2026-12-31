package dev.inaki.desktop.library

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.PlatformContext
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import dev.inaki.app.ui.chat.readableSize
import dev.inaki.app.ui.library.LibraryState
import dev.inaki.app.ui.library.LibraryViewModel
import dev.inaki.app.ui.library.formatRowDate
import dev.inaki.app.ui.library.isTile
import dev.inaki.app.ui.library.monthTitle
import dev.inaki.core.api.FileKind
import dev.inaki.core.api.FileOrigin
import dev.inaki.core.api.LibraryFile
import dev.inaki.core.artifacts.isArtifact
import dev.inaki.core.library.DayBucket
import dev.inaki.core.library.groupByDay
import dev.inaki.desktop.audio.PlayIcon
import dev.inaki.desktop.audio.clock
import dev.inaki.desktop.chat.FileActions
import dev.inaki.desktop.chat.FileIcon
import dev.inaki.desktop.chat.PageIcon
import dev.inaki.desktop.chat.PlayButton
import dev.inaki.desktop.chat.RetryAfterCut
import dev.inaki.desktop.chat.isPicture
import dev.inaki.desktop.chat.pictures
import dev.inaki.desktop.resources.*
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The files by day: its pictures and videos together, as many in a line as fit, then the others one in each. */
@Composable
internal fun Timeline(state: LibraryState, viewModel: LibraryViewModel, place: LazyGridState, files: FileActions, onGoTo: (LibraryFile) -> Unit) {
    val zone = remember { ZoneId.systemDefault() }
    val days = remember(state.files) { groupByDay(state.files, Instant.now(), zone) }
    val loaded by rememberUpdatedState(state.files.size)
    val nearEnd by remember(place) {
        derivedStateOf {
            val laidOut = place.layoutInfo.totalItemsCount
            val last = place.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            // Until the page that just came is laid out, the end of the one before is still in sight.
            last != null && laidOut >= loaded && last >= laidOut - NEAR_END
        }
    }
    // Also once the server is back, when the last page asked for did not come.
    LaunchedEffect(place, state.list.nextCursor, files.online) {
        withFrameNanos {}
        snapshotFlow { nearEnd }.collect { if (it) viewModel.loadMore() }
    }

    LazyVerticalGrid(
        GridCells.Adaptive(TILE),
        Modifier.fillMaxSize().testTag("library"),
        place,
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        days.forEach { day ->
            val (tiles, rows) = day.files.partition { it.isTile }
            item(key = "day/${day.files.first().fileId}", span = { GridItemSpan(maxLineSpan) }, contentType = "day") { Day(day.key, day.files.size) }
            items(tiles, key = { it.fileId }, contentType = { "tile" }) { file ->
                FileMenu(file, files, onGoTo) { Tile(file, state, viewModel, files) }
            }
            items(rows, key = { it.fileId }, span = { GridItemSpan(maxLineSpan) }, contentType = { "row" }) { file ->
                FileMenu(file, files, onGoTo) { FileRow(file, day.key, zone, state, files, onGoTo) }
            }
        }
        if (state.loadingMore) {
            item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.padding(12.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
            }
        }
    }
}

@Composable
private fun Day(day: DayBucket, count: Int) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 2.dp), verticalAlignment = Alignment.Bottom) {
        val name = when (day) {
            DayBucket.Today -> stringResource(Res.string.library_today)
            DayBucket.Yesterday -> stringResource(Res.string.library_yesterday)
            DayBucket.ThisWeek -> stringResource(Res.string.library_this_week)
            is DayBucket.Month -> monthTitle(day.month, YearMonth.now(), Locale.getDefault())
        }
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Text(
            pluralStringResource(Res.plurals.library_files_count, count, count),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A picture, to look at it large, or a video, which opens in its app. Without a thumbnail it says its name. */
@Composable
private fun Tile(file: LibraryFile, state: LibraryState, viewModel: LibraryViewModel, files: FileActions) {
    val video = file.kind == FileKind.VIDEO
    val attachment = remember(file) { file.toAttachment() }
    val label = stringResource(if (video) Res.string.library_video else Res.string.library_photo, file.name)
    var attempt by remember(file.fileId) { mutableStateOf(0) }
    var here by remember(file.fileId) { mutableStateOf(false) }
    var failed by remember(file.fileId, attempt) { mutableStateOf(false) }
    RetryAfterCut(files.online, missing = failed, file.fileId to attempt) { attempt += 1 }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(role = Role.Button) { if (attachment.isPicture) files.onLook(attachment) else files.onOpen(attachment) }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (!video) {
            val side = with(LocalDensity.current) { (TILE * 1.5f).roundToPx() }
            val request = remember(file.fileId, attempt, side) {
                ImageRequest.Builder(PlatformContext.INSTANCE).data(viewModel.thumbnail(file)).size(side, side).build()
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                imageLoader = pictures,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
                onState = {
                    here = it is AsyncImagePainter.State.Success
                    failed = it is AsyncImagePainter.State.Error
                },
            )
        }
        if (!here) {
            Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(if (video) PlayIcon else PhotoIcon, contentDescription = null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                if (video || failed) {
                    Text(
                        listOfNotNull(file.name, state.durationOf(file)?.let(::clock)).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                }
            }
        }
        if (state.opening == file.fileId) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
    }
}

/** An audio, which plays here, an artifact, which opens beside, or any other file, for its app. */
@Composable
private fun FileRow(file: LibraryFile, day: DayBucket, zone: ZoneId, state: LibraryState, files: FileActions, onGoTo: (LibraryFile) -> Unit) {
    val attachment = remember(file) { file.toAttachment() }
    val chat = state.chats.firstOrNull { it.sessionId == file.sessionId }
    val facts = listOfNotNull(
        if (state.lockedSession == null) chat?.shownName() else null,
        when (file.fileOrigin) {
            FileOrigin.USER -> stringResource(Res.string.library_you)
            FileOrigin.AGENT -> chat?.agentName
            null -> null
        },
        state.durationOf(file)?.let(::clock) ?: file.size.takeIf { it > 0 }?.let(::readableSize),
        formatRowDate(file.createdAt, day, zone, Locale.getDefault()),
    )
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            if (file.kind == FileKind.AUDIO) PlayButton(files.sound.of(attachment), onClick = { files.sound.onToggle(attachment) })
            else Icon(if (attachment.isArtifact) PageIcon else FileIcon, contentDescription = null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Column(Modifier.weight(1f)) {
            Text(if (file.voice) stringResource(Res.string.chat_voice_note) else file.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(
                facts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val opening = state.opening == file.fileId
        if (opening) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        TextButton(onClick = { files.onOpen(attachment) }, enabled = !opening) { Text(stringResource(Res.string.file_open)) }
        TextButton(onClick = { files.onSave(attachment) }) { Text(stringResource(Res.string.file_save)) }
        TextButton(onClick = { onGoTo(file) }, enabled = file.messageId != null) { Text(stringResource(Res.string.audio_go_to_message)) }
    }
}

@Composable
private fun FileMenu(file: LibraryFile, files: FileActions, onGoTo: (LibraryFile) -> Unit, content: @Composable () -> Unit) {
    val open = stringResource(Res.string.file_open)
    val save = stringResource(Res.string.file_save)
    val goTo = stringResource(Res.string.audio_go_to_message)
    ContextMenuArea(
        items = {
            val attachment = file.toAttachment()
            listOfNotNull(
                ContextMenuItem(open) { files.onOpen(attachment) },
                ContextMenuItem(save) { files.onSave(attachment) },
                if (file.messageId == null) null else ContextMenuItem(goTo) { onGoTo(file) },
            )
        },
        content = content,
    )
}

/** Who sent it, where and when. */
@Composable
internal fun origin(file: LibraryFile, state: LibraryState): String {
    val chat = state.chats.firstOrNull { it.sessionId == file.sessionId }
    val sender = when (file.fileOrigin) {
        FileOrigin.USER -> stringResource(Res.string.library_sent_by_you)
        FileOrigin.AGENT -> chat?.agentName?.let { stringResource(Res.string.library_sent_by, it) }
        null -> null
    }
    val date = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(Locale.getDefault()).format(file.createdAt.atZone(ZoneId.systemDefault()))
    return listOfNotNull(sender, chat?.shownName(), date).joinToString(" · ")
}

private val TILE = 150.dp
