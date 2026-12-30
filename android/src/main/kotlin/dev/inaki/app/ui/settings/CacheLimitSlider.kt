package dev.inaki.app.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import dev.inaki.app.data.media.MediaCacheLimit
import kotlin.math.roundToInt

const val CACHE_LIMIT_SLIDER_TAG = "cache_limit_slider"

/**
 * The media cache limit as a slider with one stop per [MediaCacheLimit], its usage bar under it,
 * and the "Clear" button. The limit is saved when the finger lifts, so dragging past a small
 * limit does not trim the cache on the way.
 */
@Composable
internal fun CacheLimitSlider(storage: StorageSettings, onClear: () -> Unit) {
    val context = LocalContext.current
    val stops = MediaCacheLimit.entries
    var position by remember(storage.limit) { mutableFloatStateOf(storage.limit.ordinal.toFloat()) }
    val shown = stops[position.roundToInt().coerceIn(0, stops.lastIndex)]
    val used = Formatter.formatShortFileSize(context, storage.usageBytes)

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.settings_cache_limit),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Text(
                stringResource(shown.label()),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.height(4.dp))
        Slider(
            value = position,
            onValueChange = { position = it },
            onValueChangeFinished = {
                val chosen = stops[position.roundToInt().coerceIn(0, stops.lastIndex)]
                if (chosen != storage.limit) storage.onLimit(chosen)
            },
            valueRange = 0f..stops.lastIndex.toFloat(),
            steps = stops.size - 2,
            modifier = Modifier.fillMaxWidth().testTag(CACHE_LIMIT_SLIDER_TAG),
        )
        StopLabels(stops.map { stringResource(it.label()) }, Modifier.padding(top = 4.dp))

        Spacer(Modifier.height(16.dp))
        val limitBytes = shown.bytes
        LinearProgressIndicator(
            progress = { if (limitBytes == null) 0f else (storage.usageBytes.toFloat() / limitBytes).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
            drawStopIndicator = {},
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                if (limitBytes == null) {
                    stringResource(R.string.settings_cache_in_use, used)
                } else {
                    stringResource(R.string.settings_cache_in_use_of, used, stringResource(shown.label()))
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onClear) { Text(stringResource(R.string.settings_cache_clear)) }
        }
    }
}

/**
 * One label per slider stop, each centered under its stop and pulled back inside the row at the
 * ends, so the labels never overlap the track or run off the edge.
 */
@Composable
private fun StopLabels(labels: List<String>, modifier: Modifier = Modifier) {
    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            labels.forEach {
                Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val placeables = measurables.map { it.measure(loose) }
        val width = constraints.maxWidth
        val height = placeables.maxOfOrNull { it.height } ?: 0
        val last = (placeables.size - 1).coerceAtLeast(1)
        layout(width, height) {
            placeables.forEachIndexed { i, p ->
                val center = width * i / last
                p.placeRelative((center - p.width / 2).coerceIn(0, (width - p.width).coerceAtLeast(0)), 0)
            }
        }
    }
}

internal fun MediaCacheLimit.label(): Int = when (this) {
    MediaCacheLimit.GB2 -> R.string.settings_cache_2gb
    MediaCacheLimit.GB5 -> R.string.settings_cache_5gb
    MediaCacheLimit.GB10 -> R.string.settings_cache_10gb
    MediaCacheLimit.UNLIMITED -> R.string.settings_cache_unlimited
}
