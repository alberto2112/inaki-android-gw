package dev.inaki.desktop.tools

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.desktop.Check
import dev.inaki.desktop.Title
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What [agent] may do on this computer. Each switch says what it means before it is turned on. */
@Composable
internal fun CommandSwitches(tools: ComputerTools, agent: AgentKey, name: String, server: String, onJournal: () -> Unit) {
    val access = remember(tools, agent) { tools.accessOf(agent) }.collectAsState(null).value ?: return
    var warning by remember { mutableStateOf<Warning?>(null) }
    Title(Res.string.computer_tools)
    Check(stringResource(Res.string.command_switch), stringResource(Res.string.command_switch_detail), access.on) { on ->
        if (on) warning = Warning.ON else tools.allow(agent, false)
    }
    if (access.on) {
        Check(stringResource(Res.string.command_silent), stringResource(Res.string.command_silent_detail), access.silent) { on ->
            if (on) warning = Warning.SILENT else tools.allowSilent(agent, false)
        }
        if (access.serverOutdated) Text(stringResource(Res.string.command_server_outdated, server), color = MaterialTheme.colorScheme.error)
    }
    TextButton(onClick = onJournal) { Text(stringResource(Res.string.journal_open)) }
    warning?.let { about ->
        AlertDialog(
            onDismissRequest = { warning = null },
            title = { Text(stringResource(about.title, name)) },
            text = { Text(stringResource(about.body, name)) },
            confirmButton = {
                TextButton(onClick = {
                    warning = null
                    if (about == Warning.ON) tools.allow(agent, true) else tools.allowSilent(agent, true)
                }) { Text(stringResource(Res.string.command_warning_allow), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { warning = null }) { Text(stringResource(Res.string.cancel)) } },
        )
    }
}

private enum class Warning(val title: StringResource, val body: StringResource) {
    ON(Res.string.command_warning_title, Res.string.command_warning_body),
    SILENT(Res.string.command_silent_warning_title, Res.string.command_silent_warning_body),
}
