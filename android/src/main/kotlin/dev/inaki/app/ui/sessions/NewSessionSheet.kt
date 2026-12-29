package dev.inaki.app.ui.sessions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import dev.inaki.app.ui.agents.AgentAvatarOf
import dev.inaki.app.ui.common.label
import dev.inaki.app.ui.servers.StatusDot
import dev.inaki.app.ui.theme.InakiTheme
import dev.inaki.core.servers.ServerStatus

/** Up to this many agents are rows with their description; more of them, a grid. */
private const val MAX_ROWS = 4

/** The least width of an agent in the grid, at the normal text size. */
private val TILE_WIDTH = 80.dp

/** The avatar's size in a grid tile. */
internal val TILE_AVATAR = 52.dp

/**
 * Starts a session with one tap on an agent. The type is chosen above, and the sheet takes the
 * ephemeral colors with it. There is no button to confirm, so nothing can end up out of sight;
 * the agent of the tab on screen stays at the bottom, by the thumb.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewSessionSheet(
    layout: NewSessionLayout,
    onCreate: (serverId: String, agentId: String, ephemeral: Boolean) -> Unit,
    onDismiss: () -> Unit,
    initiallyEphemeral: Boolean = false,
    /** A session is on its way: no agent answers until it is known how it went. */
    busy: Boolean = false,
    /** Where a server is paired, offered when there is no agent to talk to. */
    onServers: (() -> Unit)? = null,
) {
    var ephemeral by rememberSaveable { mutableStateOf(initiallyEphemeral) }
    val choices = layout.choices
    val only = choices.singleOrNull()
    val start = { choice: NewSessionChoice, kind: Boolean -> onCreate(choice.key.serverId, choice.key.agentId, kind) }
    // With one agent each type is its own button, so the sheet itself has none.
    InakiTheme(ephemeral = ephemeral && choices.size > 1) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = if (ephemeral && choices.size > 1) MaterialTheme.colorScheme.surface else BottomSheetDefaults.ContainerColor,
        ) {
            when {
                choices.isEmpty() -> NoTargets(onServers)
                only != null -> OnlyAgent(only, !busy) { kind -> start(only, kind) }
                else -> Agents(layout, ephemeral, onEphemeral = { ephemeral = it }, enabled = !busy) { start(it, ephemeral) }
            }
        }
    }
}

@Composable
private fun NoTargets(onServers: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.new_session), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.new_session_no_targets))
        onServers?.let { Button(onClick = it, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.open_servers)) } }
    }
}

/** One agent to talk to: what is left to choose is the type, so each one starts the session. */
@Composable
private fun OnlyAgent(choice: NewSessionChoice, enabled: Boolean, onStart: (ephemeral: Boolean) -> Unit) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.new_session_with, choice.name), style = MaterialTheme.typography.titleLarge)
        for (ephemeral in listOf(false, true)) {
            InakiTheme(ephemeral = ephemeral) {
                BigChoice(
                    choice,
                    title = stringResource(ephemeral.kindName()),
                    detail = stringResource(ephemeral.kindBody()),
                    filled = !ephemeral,
                    enabled = enabled,
                ) { onStart(ephemeral) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Agents(
    layout: NewSessionLayout,
    ephemeral: Boolean,
    onEphemeral: (Boolean) -> Unit,
    enabled: Boolean,
    onStart: (NewSessionChoice) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text(stringResource(R.string.new_session), style = MaterialTheme.typography.titleLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                for (kind in listOf(false, true)) {
                    SegmentedButton(
                        selected = ephemeral == kind,
                        onClick = { onEphemeral(kind) },
                        shape = SegmentedButtonDefaults.itemShape(if (kind) 1 else 0, 2),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = if (ephemeral) colors.primary else colors.primaryContainer,
                            activeContentColor = if (ephemeral) colors.onPrimary else colors.onPrimaryContainer,
                        ),
                    ) { Text(stringResource(kind.kindName()), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
            // Room for the longer text of the two: switching must not move the agents under the finger.
            Box(Modifier.padding(top = 6.dp)) {
                for (kind in listOf(false, true)) {
                    Text(
                        stringResource(kind.kindBody()),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = if (kind == ephemeral) Modifier else Modifier.alpha(0f).clearAndSetSemantics {},
                    )
                }
            }
        }
        // Only the agents scroll: the type above and the tab's agent below stay in sight.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp)) {
            val grid = layout.choices.size > MAX_ROWS
            layout.sections.forEach { section ->
                section.title?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp),
                    )
                }
                if (grid) {
                    AgentGrid(section.choices, enabled, onStart)
                } else {
                    section.choices.forEach { AgentRow(it, enabled) { onStart(it) } }
                }
            }
        }
        layout.featured?.let { featured ->
            Box(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 16.dp)) {
                BigChoice(featured, featured.name, listOfNotNull(featured.serverAlias, featured.description).joinToString(" · "), filled = true, enabled = enabled) {
                    onStart(featured)
                }
            }
        }
    }
}

@Composable
private fun AgentGrid(choices: List<NewSessionChoice>, enabled: Boolean, onStart: (NewSessionChoice) -> Unit) {
    TileGrid(choices) { choice, modifier -> AgentTile(choice, modifier.startsSession(choice, enabled) { onStart(choice) }) }
}

/** As many tiles per line as fit; larger text takes wider tiles, so names stay readable. */
@Composable
internal fun <T> TileGrid(items: List<T>, tile: @Composable (T, Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth / (TILE_WIDTH * LocalDensity.current.fontScale.coerceAtLeast(1f))).toInt().coerceAtLeast(2)
        Column {
            items.chunked(columns).forEach { line ->
                Row(Modifier.fillMaxWidth()) {
                    line.forEach { tile(it, Modifier.weight(1f)) }
                    repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** An agent in a grid: avatar, name and, where servers have to be told apart, its server. */
@Composable
internal fun AgentTile(choice: NewSessionChoice, modifier: Modifier) {
    Tile(choice.name, choice.serverAlias, modifier) { Avatar(choice, TILE_AVATAR) }
}

@Composable
internal fun Tile(name: String, detail: String?, modifier: Modifier, mark: @Composable () -> Unit) {
    Column(modifier.padding(horizontal = 4.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        mark()
        Text(
            name,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
        detail?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AgentRow(choice: NewSessionChoice, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().startsSession(choice, enabled, onClick).heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Avatar(choice, 40.dp)
        Column {
            Text(choice.name)
            val detail = listOfNotNull(choice.serverAlias, choice.description).joinToString(" · ")
            if (detail.isNotEmpty()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A wide button that starts a session: the tab's agent, or a type when there is one agent. */
@Composable
private fun BigChoice(choice: NewSessionChoice, title: String, detail: String, filled: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val state = choice.status.spoken()
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(22.dp),
        color = if (filled) colors.primary else colors.surfaceVariant,
        contentColor = if (filled) colors.onPrimary else colors.primary,
        modifier = Modifier.fillMaxWidth().semantics { state?.let { stateDescription = it } },
    ) {
        Row(
            Modifier.heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Avatar(choice, 40.dp)
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The agent's avatar with its server's status on the corner, as in the agent tabs. */
@Composable
private fun Avatar(choice: NewSessionChoice, size: Dp) {
    Box {
        AgentAvatarOf(choice.key, choice.name, size)
        StatusDot(choice.status, size, Modifier.align(Alignment.BottomEnd))
    }
}

/** A tap starts a session with [choice]; a server that is not answering is also said aloud. */
@Composable
private fun Modifier.startsSession(choice: NewSessionChoice, enabled: Boolean, onClick: () -> Unit): Modifier {
    val state = choice.status.spoken()
    return clip(RoundedCornerShape(16.dp))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { state?.let { stateDescription = it } }
}

/** The status dot in words, when there is something to say. */
@Composable
internal fun ServerStatus?.spoken(): String? = if (this == null || this == ServerStatus.ONLINE) null else stringResource(label())

private fun Boolean.kindName(): Int = if (this) R.string.new_session_ephemeral else R.string.new_session_persistent

private fun Boolean.kindBody(): Int = if (this) R.string.new_session_ephemeral_body else R.string.new_session_persistent_body
