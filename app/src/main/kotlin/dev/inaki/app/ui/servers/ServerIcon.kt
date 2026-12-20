package dev.inaki.app.ui.servers

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.common.ConnectionColors
import dev.inaki.app.ui.common.Tone
import dev.inaki.app.ui.common.tone
import dev.inaki.core.servers.ServerStatus

/** The color of a server's status dot. */
@Composable
internal fun ServerStatus?.toneColor(): Color = when (tone()) {
    Tone.GOOD -> ConnectionColors.connected
    Tone.BAD -> MaterialTheme.colorScheme.error
    Tone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
}

/**
 * The same generic mark for every server (per-agent-device-tools S13): a server is a
 * connection, the avatar belongs to its agents. Its status is a dot on the corner.
 */
@Composable
fun ServerIcon(status: ServerStatus?, size: Dp, modifier: Modifier = Modifier) {
    val container = MaterialTheme.colorScheme.secondaryContainer
    val content = MaterialTheme.colorScheme.onSecondaryContainer
    Box(modifier.size(size)) {
        Box(Modifier.size(size).background(container, RoundedCornerShape(size * 0.28f)), contentAlignment = Alignment.Center) {
            // Two rack units, each with its light: drawn, so it needs no icon pack.
            Canvas(Modifier.size(size * 0.56f)) {
                val gap = this.size.height * 0.16f
                val unit = (this.size.height - gap) / 2
                repeat(2) { i ->
                    val top = i * (unit + gap)
                    drawRoundRect(content, Offset(0f, top), Size(this.size.width, unit), CornerRadius(unit * 0.3f), alpha = 0.9f)
                    drawCircle(container, radius = unit * 0.16f, center = Offset(this.size.width - unit * 0.45f, top + unit / 2))
                }
            }
        }
        StatusDot(status, size, Modifier.align(Alignment.BottomEnd))
    }
}

/** A server's status as a dot for the corner of a mark [markSize] wide: the server icon's, or an agent's avatar. */
@Composable
fun StatusDot(status: ServerStatus?, markSize: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size((markSize * 0.3f).coerceAtLeast(8.dp))
            .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape)
            .background(status.toneColor(), CircleShape),
    )
}
