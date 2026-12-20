package dev.inaki.app.ui.chat

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import dev.inaki.core.api.Attachment
import java.util.Locale

/**
 * The quiet strip under a file the agent sent: one line collapsed (the caption's first line, or
 * the facts the file's own view does not show), and the rest of the caption with every fact once
 * expanded. Share and an info toggle (outlined folded, filled unfolded) sit on its right.
 */
@Composable
internal fun FileDetails(file: Attachment, caption: String?, actions: AttachmentActions, modifier: Modifier = Modifier, path: String? = null) {
    var expanded by rememberSaveable(file.fileId) { mutableStateOf(false) }
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val lines = caption?.lines()?.filter { it.isNotBlank() }.orEmpty()
    val summary = lines.firstOrNull() ?: shortFacts(context, file)
    Row(
        // No rule or box of its own: it starts where the card's content does and reads as the card's footnote.
        modifier.testTag("details:${file.fileId}").padding(start = MediaCardPadding),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val style = MaterialTheme.typography.bodySmall
            Text(
                summary,
                style = style,
                color = muted,
                maxLines = if (expanded) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (expanded) {
                if (lines.size > 1) Text(lines.drop(1).joinToString("\n"), style = style, color = muted)
                allFacts(context, file, path).forEach { (label, value) ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(label), style = style, color = muted.copy(alpha = 0.7f))
                        Text(value, style = style, color = muted)
                    }
                }
            }
        }
        if (actions.opening == file.fileId) {
            CircularProgressIndicator(Modifier.padding(7.dp).size(14.dp), strokeWidth = 2.dp)
        } else {
            IconButton(onClick = { actions.onShare(file) }, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.Share, stringResource(R.string.chat_file_share), Modifier.size(18.dp), tint = muted)
            }
        }
        IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(28.dp)) {
            Icon(
                if (expanded) Icons.Filled.Info else Icons.Outlined.Info,
                stringResource(if (expanded) R.string.chat_file_details_hide else R.string.chat_file_details_show),
                Modifier.size(18.dp),
                tint = muted,
            )
        }
    }
}

/**
 * [media] above its [details], which take exactly the width [media] shows: a narrow photo gets a
 * narrow strip, an audio row with a long name a wide one. Never narrower than [MinDetailsWidth],
 * where the strip's line and its two buttons still fit (within the room there is).
 */
@Composable
internal fun WithDetails(media: @Composable () -> Unit, details: @Composable () -> Unit) {
    Layout(contents = listOf(media, details)) { (top, bottom), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val shown = top.map { it.measure(loose) }
        val width = maxOf(shown.maxOfOrNull { it.width } ?: 0, MinDetailsWidth.roundToPx())
            .coerceAtMost(constraints.maxWidth)
        val gap = DetailsGap.roundToPx()
        val under = bottom.map { it.measure(Constraints.fixedWidth(width)) }
        val height = shown.sumOf { it.height } + gap + under.sumOf { it.height }
        layout(width, height) {
            var y = 0
            shown.forEach { it.place(0, y); y += it.height }
            y += gap
            under.forEach { it.place(0, y); y += it.height }
        }
    }
}

private val MinDetailsWidth = 200.dp
private val DetailsGap = 2.dp

/**
 * What a file's own view does not show: a photo's size and dimensions; a player's size (its card
 * already shows the length or kind); a file card's full type (the card shows its extension and size).
 */
internal fun shortFacts(context: Context, file: Attachment): String = when {
    file.mime.startsWith("image/") -> listOfNotNull(size(context, file), dimensions(file))
    file.mime.startsWith("audio/") || file.mime.startsWith("video/") -> listOfNotNull(size(context, file))
    else -> listOf(file.mime.ifBlank { file.name })
}.joinToString(" · ").ifEmpty { file.mime.ifBlank { file.name } }

/** Every fact of a file, labelled, for the expanded strip. */
internal fun allFacts(context: Context, file: Attachment, path: String? = null): List<Pair<Int, String>> = listOfNotNull(
    R.string.chat_file_fact_name to file.name,
    file.mime.takeIf { it.isNotBlank() }?.let { R.string.chat_file_fact_type to it },
    size(context, file)?.let { R.string.chat_file_fact_size to it },
    dimensions(file)?.let { R.string.chat_file_fact_dimensions to it },
    file.durationMs?.let { R.string.chat_file_fact_duration to formatDuration(it) },
    path?.let { R.string.chat_file_fact_path to it },
)

/** `m:ss`, or `h:mm:ss` from an hour on. */
internal fun formatDuration(ms: Long): String {
    val total = ms / 1000
    val (h, m, s) = Triple(total / 3600, total % 3600 / 60, total % 60)
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
}

private fun size(context: Context, file: Attachment) = file.size.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) }

private fun dimensions(file: Attachment) =
    if (file.width != null && file.height != null) "${file.width} × ${file.height}" else null
