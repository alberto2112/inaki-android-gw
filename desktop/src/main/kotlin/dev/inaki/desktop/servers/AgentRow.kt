package dev.inaki.desktop.servers

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.desktop.Tip
import dev.inaki.desktop.agents.Avatar
import dev.inaki.desktop.chat.NextIcon
import dev.inaki.desktop.chat.ToolsIcon
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.stringResource

/** How many of the [offered] tools of this computer an agent may use. */
internal data class ToolCount(val allowed: Int, val offered: Int)

/** One agent, which opens; [tools] is null where this computer offers none. */
@Composable
internal fun AgentRow(key: AgentKey, name: String, tools: ToolCount?, onAgent: (AgentKey) -> Unit) = BoxWithConstraints {
    val wide = maxWidth >= WITH_WORDS
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { onAgent(key) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(key, name, 28.dp)
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        tools?.let { Tools(it, wide) }
        Icon(NextIcon, contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Without room for the word, the drawing stands for it. */
@Composable
private fun Tools(count: ToolCount, wide: Boolean) {
    val some = count.allowed > 0
    val colors = MaterialTheme.colorScheme
    val color = if (some) colors.onPrimaryContainer else colors.onSurfaceVariant
    val whole = stringResource(Res.string.agent_tools, count.allowed, count.offered)
    Tip(stringResource(Res.string.agent_tools_detail, count.allowed, count.offered)) {
        Row(
            Modifier.background(if (some) colors.primaryContainer else colors.surfaceVariant, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(ToolsIcon, contentDescription = null, Modifier.size(14.dp), tint = color)
            Text(
                if (wide) whole else "${count.allowed}/${count.offered}",
                if (wide) Modifier else Modifier.semantics { contentDescription = whole },
                color = color,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
            )
        }
    }
}

private val WITH_WORDS = 480.dp
