package dev.inaki.app.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import dev.inaki.app.ui.common.MaskIcon
import dev.inaki.app.ui.common.DismissibleSnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R
import dev.inaki.app.ui.player.MiniPlayerStrip
import dev.inaki.app.ui.theme.InakiTheme

/** An ephemeral session, as in the mockup's Efimera artboard: dark, amber, kept on this phone only. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EphemeralChatScreen(
    viewModel: EphemeralChatViewModel,
    agentName: String,
    onBack: () -> Unit,
    onClosed: () -> Unit,
) = InakiTheme(ephemeral = true) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = rememberAttachmentPicker()
    // A refused send gives its files back, like its text goes back to the draft (R3-003).
    LaunchedEffect(state.returnedFiles) {
        if (state.returnedFiles.isNotEmpty()) {
            picker.restore(state.returnedFiles)
            viewModel.filesReturned()
        }
    }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.closed) { if (state.closed) onClosed() }
    var choosingDevices by rememberSaveable { mutableStateOf(false) }
    val openDevices = {
        viewModel.refreshDevices()
        choosingDevices = true
    }
    if (choosingDevices) DevicesSheet(state.devices, agentName, viewModel::chooseDevice, onDismiss = { choosingDevices = false })

    val problem = state.problem
    val problemText = problem?.let { problemMessage(it, agentName) }
    LaunchedEffect(problem) {
        if (problem == null || problemText == null) return@LaunchedEffect
        snackbar.showSnackbar(problemText)
        viewModel.problemShown()
    }

    Scaffold(
        topBar = { Column {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                title = {
                    Column {
                        Text(
                            state.title ?: stringResource(R.string.ephemeral_untitled),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Icon(MaskIcon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
                            Text(
                                stringResource(R.string.ephemeral_kind),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                },
                actions = {
                    // This chat has no menu.
                    if (state.devices.others.isNotEmpty()) {
                        IconButton(onClick = openDevices) { Icon(DevicesIcon, contentDescription = stringResource(R.string.chat_devices)) }
                    }
                    OutlinedButton(onClick = viewModel::askClose, modifier = Modifier.padding(end = 8.dp)) {
                        Text(stringResource(R.string.ephemeral_close), color = MaterialTheme.colorScheme.primary)
                    }
                },
            )
            MiniPlayerStrip()
        } },
        snackbarHost = { DismissibleSnackbarHost(snackbar) },
        bottomBar = {
            Column {
                Text(
                    stringResource(R.string.ephemeral_footer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
                DevicesInUse(state.devices, onOpen = openDevices)
                Composer(
                    draft = state.draft,
                    working = state.turn != null,
                    onDraft = viewModel::setDraft,
                    onSend = { picker.send(state.draft, viewModel::send, viewModel::sendShared, viewModel::setDraft) },
                    onStop = viewModel::stop,
                    onVoice = viewModel::sendVoice,
                    hint = stringResource(R.string.ephemeral_message_hint),
                    attachments = picker.files,
                    onAttach = picker::pick,
                    onDetach = picker::remove,
                )
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (state.loading) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                } else if (state.messages.isEmpty() && state.queued.isEmpty() && state.turn == null) {
                    Box(Modifier.align(Alignment.Center)) { Notice(agentName) }
                } else {
                    EphemeralConversation(state, agentName, onCancelQueued = viewModel::cancelQueued)
                }
            }
        }
    }

    if (state.confirmClose) {
        AlertDialog(
            onDismissRequest = viewModel::dismissClose,
            title = { Text(stringResource(R.string.ephemeral_close_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.ephemeral_close_body))
                    if (state.turn != null) Text(stringResource(R.string.ephemeral_close_running, agentName))
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmClose) { Text(stringResource(R.string.ephemeral_close)) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissClose) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

/** "Not kept on the server or in its memory": shown centred while the chat is empty. */
@Composable
private fun Notice(agentName: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.ephemeral_notice, agentName), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun EphemeralConversation(state: EphemeralChatState, agentName: String, onCancelQueued: (String) -> Unit) {
    val list = rememberLazyListState()
    // Newest at the bottom: the list is reversed, so item 0 is the last thing said.
    val newestFirst = state.messages.asReversed()
    val marks = remember(state.messages) { timeMarks(state.messages, java.time.ZoneId.systemDefault()) }
    val peek = rememberToolPeek()
    ToolPeekSheet(peek) { state.turn?.items.orEmpty() + state.messages }
    LaunchedEffect(state.messages.size, state.queued.size, state.turn != null) { list.animateScrollToItem(0) }

    LazyColumn(
        state = list,
        reverseLayout = true,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Bottom),
    ) {
        // Waiting for the network: below everything already said, the newest last.
        items(state.queued.asReversed(), key = { it.key }) { queued ->
            QueuedMessageItem(queued.text, failure = null, onCancel = { onCancelQueued(queued.key) })
        }
        state.turn?.let { turnTrail(it, peek) }
        newestFirst.forEach { bubble ->
            item(key = bubble.key) {
                when (bubble.role) {
                    ChatRole.USER -> UserMessage(bubble)
                    ChatRole.AGENT -> AgentMessage(bubble)
                    ChatRole.TOOLS -> ToolGroup(bubble, running = false, peek)
                }
            }
            // Reversed list: emitted after the bubble, the mark shows above it.
            marks[bubble.key]?.let { mark -> item(key = "mark-${bubble.key}") { TimeMarkRow(mark) } }
        }
    }
}
