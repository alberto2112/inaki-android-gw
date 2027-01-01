package dev.inaki.desktop.tools

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.devicetools.DeviceTool
import dev.inaki.desktop.Check
import dev.inaki.desktop.Question
import dev.inaki.desktop.Title
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What [agent] may do on this computer. Each switch says what it means before it is turned on. */
@Composable
internal fun ToolSwitches(tools: ComputerTools, agent: AgentKey, name: String, server: String, onJournal: () -> Unit) {
    Title(Res.string.computer_tools)
    ToolSwitch(tools, agent, name, server, COMMAND)
    ToolSwitch(tools, agent, name, server, SCREENSHOT, onAllowed = tools.screen::askToAllow) {
        // Looked at again on coming back from the settings of the system.
        val inFront = LocalWindowInfo.current.isWindowFocused
        if (!remember(inFront) { tools.screen.isAllowed() }) Text(stringResource(Res.string.screenshot_not_allowed), color = MaterialTheme.colorScheme.error)
    }
    ShareSwitch(tools, agent, name)
    TextButton(onClick = onJournal) { Text(stringResource(Res.string.journal_open)) }
}

/** Whether the other operators may use what is on above. The notice comes each time it is turned on. */
@Composable
private fun ShareSwitch(tools: ComputerTools, agent: AgentKey, name: String) {
    val shared = remember(tools, agent) { tools.isShared(agent) }.collectAsState(null).value ?: return
    var warning by remember { mutableStateOf(false) }
    Check(stringResource(Res.string.share_switch), stringResource(Res.string.share_switch_detail, name), shared) { on ->
        if (on) warning = true else tools.share(agent, false)
    }
    if (!warning) return
    Question(
        onDismissRequest = { warning = false },
        title = { Text(stringResource(Res.string.share_warning_title)) },
        text = { Text(stringResource(Res.string.share_warning_body, name)) },
        confirmButton = {
            TextButton(onClick = {
                warning = false
                tools.share(agent, true)
            }) { Text(stringResource(Res.string.share_warning_accept), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { warning = false }) { Text(stringResource(Res.string.cancel)) } },
    )
}

/** One tool, and under it, while it is on, whether it asks and [more]. */
@Composable
private fun ToolSwitch(tools: ComputerTools, agent: AgentKey, name: String, server: String, texts: Texts, onAllowed: () -> Unit = {}, more: @Composable () -> Unit = {}) {
    val access = remember(tools, agent) { tools.accessOf(agent, texts.tool) }.collectAsState(null).value ?: return
    var warning by remember { mutableStateOf<Warning?>(null) }
    Check(stringResource(texts.switch), stringResource(texts.detail), access.on) { on ->
        if (on) warning = texts.warning else tools.allow(agent, texts.tool, false)
    }
    if (access.on) {
        Check(stringResource(texts.silent), stringResource(texts.silentDetail), access.silent) { on ->
            if (on) warning = texts.silentWarning else tools.allowSilent(agent, texts.tool, false)
        }
        if (access.serverOutdated) Text(stringResource(texts.serverOutdated, server), color = MaterialTheme.colorScheme.error)
        more()
    }
    warning?.let { about ->
        Question(
            onDismissRequest = { warning = null },
            title = { Text(stringResource(about.title, name)) },
            text = { Text(stringResource(about.body, name)) },
            confirmButton = {
                TextButton(onClick = {
                    warning = null
                    if (about == texts.silentWarning) {
                        tools.allowSilent(agent, texts.tool, true)
                    } else {
                        tools.allow(agent, texts.tool, true)
                        onAllowed()
                    }
                }) { Text(stringResource(Res.string.command_warning_allow), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { warning = null }) { Text(stringResource(Res.string.cancel)) } },
        )
    }
}

private data class Warning(val title: StringResource, val body: StringResource)

private class Texts(
    val tool: DeviceTool,
    val switch: StringResource,
    val detail: StringResource,
    val warning: Warning,
    val silent: StringResource,
    val silentDetail: StringResource,
    val silentWarning: Warning,
    val serverOutdated: StringResource,
)

private val COMMAND = Texts(
    DeviceTool.RUN_ON_USER_COMPUTER,
    Res.string.command_switch, Res.string.command_switch_detail,
    Warning(Res.string.command_warning_title, Res.string.command_warning_body),
    Res.string.command_silent, Res.string.command_silent_detail,
    Warning(Res.string.command_silent_warning_title, Res.string.command_silent_warning_body),
    Res.string.command_server_outdated,
)

private val SCREENSHOT = Texts(
    DeviceTool.TAKE_SCREENSHOT,
    Res.string.screenshot_switch, Res.string.screenshot_switch_detail,
    Warning(Res.string.screenshot_warning_title, Res.string.screenshot_warning_body),
    Res.string.screenshot_silent, Res.string.screenshot_silent_detail,
    Warning(Res.string.screenshot_silent_warning_title, Res.string.screenshot_silent_warning_body),
    Res.string.screenshot_server_outdated,
)
