package dev.inaki.desktop.agents

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.agents.AVATAR_COLORS
import dev.inaki.app.ui.agents.AvatarError
import dev.inaki.desktop.chat.PreviousIcon
import dev.inaki.desktop.files.LocalSystemFiles
import dev.inaki.desktop.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** An agent: how it looks here, what its server says of it, and the way to make a copy of it. */
@Composable
internal fun AgentPage(agent: AgentViewModel, onBack: () -> Unit, onExport: () -> Unit) {
    val state = agent.state.collectAsState().value
    Page(title = state?.info?.name.orEmpty(), subtitle = state?.info?.serverAlias?.let { stringResource(Res.string.agent_on_server, it) }, onBack) {
        when {
            state == null -> Unit
            state.info == null -> Text(stringResource(Res.string.agent_not_listed), color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> {
                state.info.description?.takeIf { it.isNotBlank() }?.let { Text(it) }
                Look(agent, state.info.name, state.operator)
                if (state.operator) {
                    Text(stringResource(Res.string.export_title), Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(Res.string.agent_export_detail), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = onExport) { Text(stringResource(Res.string.agent_export)) }
                }
            }
        }
    }
}

/** Its photo, for operators to change, and the color of its initial while there is no photo. */
@Composable
private fun Look(agent: AgentViewModel, name: String, operator: Boolean) {
    val avatars = LocalAvatars.current
    val hasPhoto = agent.key in avatars.photos
    val busy by agent.photo.busy.collectAsState()
    val error by agent.photo.error.collectAsState()
    val system = LocalSystemFiles.current
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Avatar(agent.key, name, 96.dp)
        if (operator) {
            OutlinedButton(
                onClick = {
                    choosing = true
                    scope.launch {
                        try {
                            val file = system.askForPicture() ?: return@launch
                            agent.photo.set(withContext(Dispatchers.IO) { avatarPhoto(file) })
                        } finally {
                            choosing = false
                        }
                    }
                },
                enabled = !busy && !choosing,
            ) { Text(stringResource(Res.string.avatar_pick_photo)) }
            if (hasPhoto) {
                TextButton(onClick = agent.photo::remove, enabled = !busy && !choosing) {
                    Text(stringResource(Res.string.avatar_remove_photo), color = MaterialTheme.colorScheme.error)
                }
            }
        }
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
    }
    error?.let { Text(it.text(), color = MaterialTheme.colorScheme.error) }
    if (!hasPhoto) Colors(avatars.colorOf(agent.key), agent::setColor)
}

@Composable
private fun Colors(current: Int, onChoose: (Int) -> Unit) {
    Text(stringResource(Res.string.avatar_color), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
    Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AVATAR_COLORS.forEachIndexed { i, (container, _) ->
            val label = stringResource(Res.string.avatar_color_n, i + 1)
            Box(
                Modifier.size(36.dp)
                    .clip(CircleShape)
                    .selectable(i == current, role = Role.RadioButton) { onChoose(i) }
                    .semantics { contentDescription = label }
                    .then(if (i == current) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape).padding(5.dp) else Modifier)
                    .background(Color(container), CircleShape),
            )
        }
    }
}

@Composable
private fun AvatarError.text() = stringResource(
    when (this) {
        AvatarError.NOT_OPERATOR -> Res.string.avatar_error_not_operator
        AvatarError.INVALID_IMAGE -> Res.string.avatar_error_invalid
        AvatarError.TOO_LARGE -> Res.string.avatar_error_too_large
        AvatarError.UNREADABLE -> Res.string.avatar_unreadable
        AvatarError.FAILED -> Res.string.avatar_error_failed
    },
)

/** A page over the whole window, with the way back. */
@Composable
internal fun Page(title: String, subtitle: String?, onBack: () -> Unit, content: @Composable () -> Unit) = Column(Modifier.fillMaxSize()) {
    PageHeader(title, subtitle, onBack) {}
    Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = PAGE_WIDTH).fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

@Composable
internal fun PageHeader(title: String, subtitle: String?, onBack: () -> Unit, actions: @Composable () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(start = 12.dp, end = 24.dp, top = 12.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    IconButton(onClick = onBack) { Icon(PreviousIcon, contentDescription = stringResource(Res.string.library_back)) }
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        subtitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
    actions()
}

private val PAGE_WIDTH = 640.dp
