package dev.inaki.app.ui.common

import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import dev.inaki.app.ui.sessions.OverallStatus

/** The colors of the connection icon (server-tabs S5): the shape tells the state, the color backs it. */
object ConnectionColors {
    val connected = Color(0xFF2E7D32)
    val unpaired = Color(0xFFF9A825)
}

@Composable
fun OverallStatus.color(): Color = when (this) {
    OverallStatus.CONNECTED -> ConnectionColors.connected
    OverallStatus.ATTENTION -> MaterialTheme.colorScheme.error
    OverallStatus.UNPAIRED -> ConnectionColors.unpaired
    OverallStatus.CHECKING, OverallStatus.OFFLINE -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** What the long press explains (S6). */
@StringRes
fun OverallStatus.detail(): Int = when (this) {
    OverallStatus.CONNECTED -> R.string.status_detail_connected
    OverallStatus.CHECKING -> R.string.status_detail_checking
    OverallStatus.OFFLINE -> R.string.status_detail_offline
    OverallStatus.ATTENTION -> R.string.status_detail_attention
    OverallStatus.UNPAIRED -> R.string.status_detail_unpaired
}

/** The states only the person can fix, from the Servers screen. */
val OverallStatus.needsServers: Boolean
    get() = this == OverallStatus.ATTENTION || this == OverallStatus.UNPAIRED

/**
 * The header's connection state as one icon (S5): tap for the word, long press for the
 * explanation (S6). Checking is a spinner: the app does not guess a state it has not heard.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConnectionIcon(status: OverallStatus, onClick: () -> Unit, onLongClick: () -> Unit) {
    val label = stringResource(status.label())
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        val tint = status.color()
        when (status) {
            OverallStatus.CHECKING -> CircularProgressIndicator(Modifier.size(18.dp), color = tint, strokeWidth = 2.dp)
            else -> Icon(status.icon(), contentDescription = null, tint = tint)
        }
    }
}

private fun OverallStatus.icon(): ImageVector = when (this) {
    OverallStatus.CONNECTED, OverallStatus.CHECKING -> PlugIcons.plug
    OverallStatus.OFFLINE -> PlugIcons.plugOff
    OverallStatus.ATTENTION -> Icons.Filled.Warning
    OverallStatus.UNPAIRED -> PlugIcons.linkOff
}

/** Drawn here: the Material plug and link icons live in material-icons-extended, not a dependency. */
internal object PlugIcons {
    /** Material "power": a plug with its two prongs. */
    val plug: ImageVector by lazy {
        ImageVector.Builder("Plug", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black)) { plugPath() }
        }.build()
    }

    /** The plug crossed out: no server answers. */
    val plugOff: ImageVector by lazy {
        ImageVector.Builder("PlugOff", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black), fillAlpha = 0.55f) { plugPath() }
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
                moveTo(3.5f, 3.5f)
                lineTo(20.5f, 20.5f)
            }
        }.build()
    }

    /** Material "link_off": a broken chain link. */
    val linkOff: ImageVector by lazy {
        ImageVector.Builder("LinkOff", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black)) {
                // Right half of the link.
                moveTo(17f, 7f); horizontalLineToRelative(-4f); verticalLineToRelative(1.9f); horizontalLineToRelative(4f)
                curveToRelative(1.71f, 0f, 3.1f, 1.39f, 3.1f, 3.1f)
                curveToRelative(0f, 1.43f, -0.98f, 2.63f, -2.31f, 2.98f)
                lineToRelative(1.46f, 1.46f)
                curveTo(20.88f, 15.61f, 22f, 13.95f, 22f, 12f)
                curveToRelative(0f, -2.76f, -2.24f, -5f, -5f, -5f); close()
                moveTo(16f, 11f); horizontalLineToRelative(-2.19f); lineToRelative(2f, 2f); horizontalLineTo(16f); close()
                // Left half and the slash.
                moveTo(2f, 4.27f); lineToRelative(3.11f, 3.11f)
                curveTo(3.29f, 8.12f, 2f, 9.91f, 2f, 12f)
                curveToRelative(0f, 2.76f, 2.24f, 5f, 5f, 5f); horizontalLineToRelative(4f); verticalLineToRelative(-1.9f); horizontalLineTo(7f)
                curveToRelative(-1.71f, 0f, -3.1f, -1.39f, -3.1f, -3.1f)
                curveToRelative(0f, -1.59f, 1.21f, -2.9f, 2.76f, -3.07f)
                lineTo(8.73f, 11f); horizontalLineTo(8f); verticalLineToRelative(2f); horizontalLineToRelative(2.73f)
                lineTo(13f, 15.27f); verticalLineTo(17f); horizontalLineToRelative(1.73f)
                lineToRelative(4.01f, 4f); lineTo(20f, 19.74f); lineTo(3.27f, 3f); lineTo(2f, 4.27f); close()
            }
        }.build()
    }

    private fun androidx.compose.ui.graphics.vector.PathBuilder.plugPath() {
        moveTo(16.01f, 7f); lineTo(16f, 3f); horizontalLineToRelative(-2f); verticalLineToRelative(4f); horizontalLineToRelative(-4f)
        verticalLineTo(3f); horizontalLineTo(8f); verticalLineToRelative(4f); horizontalLineToRelative(-0.01f)
        curveTo(7f, 6.99f, 6f, 7.99f, 6f, 8.99f); verticalLineToRelative(5.49f)
        lineTo(9.5f, 18f); verticalLineToRelative(3f); horizontalLineToRelative(5f); verticalLineToRelative(-3f)
        lineToRelative(3.5f, -3.51f); verticalLineToRelative(-5.5f)
        curveToRelative(0f, -1f, -1f, -2f, -1.99f, -1.99f); close()
    }
}
