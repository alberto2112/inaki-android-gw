package dev.inaki.app.ui.common

import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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

    /** Nothing answers, or nothing heard yet: light, so it does not read as an alert. */
    val offline = Color(0xFF888888)
}

@Composable
fun OverallStatus.color(): Color = when (this) {
    OverallStatus.CONNECTED -> ConnectionColors.connected
    OverallStatus.ATTENTION -> MaterialTheme.colorScheme.error
    OverallStatus.UNPAIRED -> ConnectionColors.unpaired
    OverallStatus.CHECKING, OverallStatus.OFFLINE -> ConnectionColors.offline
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
 * The Servers button, carrying the overall connection state as a dot on its corner (S5):
 * tap opens Servers, long press explains the state (S6). While checking, the dot is a small
 * ring: the app does not guess a state it has not heard, and the glyph itself never changes.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ServersStatusButton(status: OverallStatus, onClick: () -> Unit, onLongClick: () -> Unit) {
    val description = stringResource(R.string.open_servers) + ", " + stringResource(status.label())
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(24.dp)) {
            Icon(ServerIcon, contentDescription = null)
            val surface = MaterialTheme.colorScheme.surface
            val corner = Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-3).dp).size(11.dp)
            if (status == OverallStatus.CHECKING) {
                Box(corner.background(surface, CircleShape).padding(1.dp)) {
                    CircularProgressIndicator(
                        Modifier.fillMaxSize(),
                        color = ConnectionColors.offline,
                        strokeWidth = 1.5.dp,
                    )
                }
            } else if (status == OverallStatus.OFFLINE) {
                // Hollow: nothing answers. A filled grey dot would read as "something new".
                Box(
                    corner.background(surface, CircleShape).padding(1.5.dp)
                        .border(1.5.dp, status.color(), CircleShape),
                )
            } else {
                Box(corner.border(2.dp, surface, CircleShape).padding(1.dp).background(status.color(), CircleShape))
            }
        }
    }
}
