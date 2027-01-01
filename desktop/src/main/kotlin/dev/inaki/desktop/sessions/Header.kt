package dev.inaki.desktop.sessions

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.app.ui.sessions.NewSessionChoice
import dev.inaki.app.ui.sessions.OverallStatus
import dev.inaki.app.ui.sessions.SessionsUiState
import dev.inaki.app.ui.sessions.SessionsViewModel
import dev.inaki.core.servers.ServerStatus
import dev.inaki.desktop.ActionButton
import dev.inaki.desktop.Tip
import dev.inaki.desktop.chat.AddIcon
import dev.inaki.desktop.chat.CloseIcon
import dev.inaki.desktop.chat.ConnectedIcon
import dev.inaki.desktop.chat.MaskIcon
import dev.inaki.desktop.chat.OfflineIcon
import dev.inaki.desktop.chat.PartlyConnectedIcon
import dev.inaki.desktop.chat.ReloadIcon
import dev.inaki.desktop.chat.SearchIcon
import dev.inaki.desktop.chat.ServersIcon
import dev.inaki.desktop.chat.SettingsIcon
import dev.inaki.desktop.chat.UnpairedIcon
import dev.inaki.desktop.chat.WarningIcon
import dev.inaki.desktop.library.LibraryIcon
import dev.inaki.desktop.resources.*
import dev.inaki.desktop.servers.color
import org.jetbrains.compose.resources.stringResource

/** One line over the list: what can be started and where to go, or the search while there is one. */
@Composable
internal fun Header(
    state: SessionsUiState,
    servers: List<ServerView>,
    actions: SessionsViewModel,
    commands: SessionCommands,
    onServers: () -> Unit,
    onLibrary: () -> Unit,
    onSettings: () -> Unit,
) {
    // Open with nothing written the list is still whole: for the sessions there is no search yet.
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(commands.asked) { if (commands.asked == SessionCommands.Ask.SEARCH) open = true }
    // All of them fit in the narrowest list, which they would not with the room a finger needs.
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides BUTTON) {
        NewSession(state, commands, onCreate = actions::create) { can, start ->
            if (open || state.searching) {
                Search(state.query, actions, commands, onClose = {
                    open = false
                    actions.closeSearch()
                })
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    val new = stringResource(Res.string.new_session)
                    Tip(new) { FilledIconButton(onClick = { start(false) }, enabled = can) { Icon(AddIcon, contentDescription = new) } }
                    Spacer(Modifier.width(2.dp))
                    val ephemeral = stringResource(Res.string.new_ephemeral)
                    Tip(ephemeral) { OutlinedIconButton(onClick = { start(true) }, enabled = can) { Icon(MaskIcon, contentDescription = ephemeral) } }
                    Spacer(Modifier.weight(1f))
                    ActionButton(SearchIcon, stringResource(Res.string.sessions_search), onClick = { commands.asked = SessionCommands.Ask.SEARCH })
                    ActionButton(LibraryIcon, stringResource(Res.string.library_title), enabled = state.libraryServer != null, onLibrary)
                    ActionButton(SettingsIcon, stringResource(Res.string.settings_title), onClick = onSettings)
                    ServersButton(state.overall, servers.filter { it.status == ServerStatus.OFFLINE }.map { it.server.alias }, onServers)
                }
            }
        }
    }
}

@Composable
private fun Search(query: String, actions: SessionsViewModel, commands: SessionCommands, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(commands.asked) {
        if (commands.asked != SessionCommands.Ask.SEARCH) return@LaunchedEffect
        focus.requestFocus()
        commands.asked = null
    }
    val name = stringResource(Res.string.sessions_search)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().height(BUTTON).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(SearchIcon, contentDescription = null, Modifier.size(20.dp), tint = muted)
        BasicTextField(
            value = query,
            onValueChange = {
                // A search looks in every folder, so they step aside while there is one.
                if (it.isEmpty()) actions.closeSearch() else {
                    actions.openSearch()
                    actions.setQuery(it)
                }
            },
            modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = name }.onPreviewKeyEvent {
                (it.key == Key.Escape).also { escape -> if (escape && it.type == KeyEventType.KeyDown) onClose() }
            },
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            singleLine = true,
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text(name, style = MaterialTheme.typography.bodyMedium, color = muted, maxLines = 1)
                    field()
                }
            },
        )
        ActionButton(CloseIcon, stringResource(Res.string.sessions_search_close), onClick = onClose)
    }
}

/** Goes to the servers, and tells how they are with a small drawing on it; [away] are the ones without connection. */
@Composable
internal fun ServersButton(status: OverallStatus, away: List<String>, onClick: () -> Unit) {
    // With some server connected it says so: the ones that are not have to be told.
    val partly = status == OverallStatus.CONNECTED && away.isNotEmpty()
    val name = stringResource(Res.string.servers_title)
    val told = listOfNotNull(
        stringResource(status.label()),
        if (partly) stringResource(Res.string.sessions_offline, away.joinToString()) else null,
    ).joinToString(" · ")
    Tip("$name · $told") {
        IconButton(onClick) {
            Box(Modifier.size(BUTTON), contentAlignment = Alignment.Center) {
                Icon(ServersIcon, contentDescription = name)
                // As far in the corner as the round button lets it be seen whole.
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(end = 3.dp, bottom = 3.dp).size(18.dp).background(MaterialTheme.colorScheme.surface, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    val turning = if (status == OverallStatus.CHECKING) Modifier.turning() else Modifier
                    Icon(if (partly) PartlyConnectedIcon else status.icon(), contentDescription = told, Modifier.size(14.dp).then(turning), tint = status.color())
                }
            }
        }
    }
}

@Composable
private fun Modifier.turning(): Modifier {
    val angle by rememberInfiniteTransition().animateFloat(0f, 360f, infiniteRepeatable(tween(1_200, easing = LinearEasing)))
    return graphicsLayer { rotationZ = angle }
}

/** Starts a session, or an ephemeral, with an agent. */
internal fun SessionsViewModel.create(with: NewSessionChoice, ephemeral: Boolean) =
    if (ephemeral) createEphemeral(with.key.serverId, with.key.agentId) else create(with.key.serverId, with.key.agentId)

/**
 * Starts a session or an ephemeral: at once with the only agent there is, or with the one chosen from a menu.
 * The menu of the app may ask for it whatever the [line] shows.
 */
@Composable
private fun NewSession(
    state: SessionsUiState,
    commands: SessionCommands,
    onCreate: (NewSessionChoice, ephemeral: Boolean) -> Unit,
    line: @Composable (can: Boolean, start: (ephemeral: Boolean) -> Unit) -> Unit,
) {
    val choices = state.newSession.choices
    // Which of both is being started.
    var ephemeral by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    fun choose(isEphemeral: Boolean) {
        ephemeral = isEphemeral
        choosing = true
    }
    LaunchedEffect(commands.asked) {
        when (commands.asked) {
            SessionCommands.Ask.NEW -> choose(isEphemeral = false)
            SessionCommands.Ask.NEW_EPHEMERAL -> choose(isEphemeral = true)
            else -> return@LaunchedEffect
        }
        commands.asked = null
    }
    Box {
        line(choices.isNotEmpty() && !state.creating) { isEphemeral -> choices.singleOrNull()?.let { onCreate(it, isEphemeral) } ?: choose(isEphemeral) }
        DropdownMenu(choosing, onDismissRequest = { choosing = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(
                    text = { Text(listOfNotNull(choice.name, choice.serverAlias).joinToString(" · ")) },
                    onClick = {
                        choosing = false
                        onCreate(choice, ephemeral)
                    },
                )
            }
        }
    }
}

private fun OverallStatus.label() = when (this) {
    OverallStatus.CONNECTED -> Res.string.status_connected
    OverallStatus.CHECKING -> Res.string.status_checking
    OverallStatus.OFFLINE -> Res.string.status_offline
    OverallStatus.ATTENTION -> Res.string.status_attention
    OverallStatus.UNPAIRED -> Res.string.status_unpaired
}

/** Each has its own shape: the color is not all there is to tell them by. */
private fun OverallStatus.icon(): ImageVector = when (this) {
    OverallStatus.CONNECTED -> ConnectedIcon
    OverallStatus.CHECKING -> ReloadIcon
    OverallStatus.OFFLINE -> OfflineIcon
    OverallStatus.ATTENTION -> WarningIcon
    OverallStatus.UNPAIRED -> UnpairedIcon
}

/** The color of a server in that state. */
private fun OverallStatus.color(): Color = when (this) {
    OverallStatus.CONNECTED -> ServerStatus.ONLINE.color()
    OverallStatus.CHECKING, OverallStatus.OFFLINE -> ServerStatus.OFFLINE.color()
    OverallStatus.ATTENTION -> ServerStatus.REVOKED.color()
    // The yellow of its dot is too light for lines this thin.
    OverallStatus.UNPAIRED -> Color(0xFF8A5A00)
}

private val BUTTON = 40.dp
