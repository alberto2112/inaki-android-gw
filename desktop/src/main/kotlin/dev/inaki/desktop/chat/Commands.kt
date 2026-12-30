package dev.inaki.desktop.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.chat.SlashCommand
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.stringResource

/** The [commands] that begin like what is being written, with the [marked] one, which Enter chooses. */
@Composable
internal fun CommandList(commands: List<SlashCommand>, marked: Int, onChoose: (SlashCommand) -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(vertical = 4.dp)) {
            commands.forEachIndexed { index, command ->
                val chosen = index == marked
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (chosen) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .selectable(chosen) { onChoose(command) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(command.name)
                    command.description()?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}

/** What it does; null for one this app has no text for. */
@Composable
private fun SlashCommand.description(): String? = when (name) {
    "/model" -> Res.string.slash_model
    "/effort" -> Res.string.slash_effort
    "/temperature" -> Res.string.slash_temperature
    "/help" -> Res.string.slash_help
    "/scheduler" -> Res.string.slash_scheduler
    "/backup" -> Res.string.slash_backup
    "/reload" -> Res.string.slash_reload
    else -> null
}?.let { stringResource(it) }
