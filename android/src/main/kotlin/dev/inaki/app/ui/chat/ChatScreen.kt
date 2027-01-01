package dev.inaki.app.ui.chat

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.BorderStroke
import android.annotation.SuppressLint
import android.widget.Toast
import dev.inaki.app.ui.agents.AgentAvatarOf
import dev.inaki.core.devicetools.AgentKey
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import android.content.ClipData
import android.content.Intent
import dev.inaki.app.ui.sessions.RenameSessionDialog
import androidx.compose.foundation.combinedClickable
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.background
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import dev.inaki.app.ui.share.ShareViewModel
import dev.inaki.app.ui.share.SharedFile
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MenuDefaults
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import dev.inaki.app.ui.common.DismissibleSnackbarHost
import dev.inaki.app.ui.common.showTimed
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R
import dev.inaki.app.ui.player.MiniPlayerStrip
import dev.inaki.app.data.voice.NoteRecorder
import dev.inaki.app.ui.library.LibraryIcon
import dev.inaki.core.outbox.QueuedFile
import dev.inaki.core.outbox.QueuedMessage
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Attachment
import dev.inaki.core.artifacts.isArtifact
import dev.inaki.app.ui.artifact.artifactVersions
import dev.inaki.app.ui.artifact.ChatViewportBox
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.foundation.clickable
import dev.inaki.core.api.Upload
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import dev.inaki.app.ui.common.SmsIcon
import dev.inaki.app.ui.common.renewalText
import dev.inaki.app.ui.common.listeningState
import androidx.compose.ui.platform.LocalResources
import dev.inaki.core.devicetools.ListenedSession
import dev.inaki.core.devicetools.SmsRenewal

private val UserBubble = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp)

/** A persistent session, as in the mockup's Chat artboard. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    agentName: String,
    kindLabel: String,
    /** What to call the session while it has no title ("Inbox", "New session"). */
    untitled: String,
    /** The inbox keeps its title: no rename for it. */
    renamable: Boolean,
    /** Opens the session's instructions in their own screen. */
    onOpenInstructions: () -> Unit,
    onBack: () -> Unit,
    onDeleted: () -> Unit,
    /** Opens this chat's media library (media-library S7); no button without it. */
    onOpenLibrary: (() -> Unit)? = null,
    /** The session's auto-play (audio-autoplay S1, S2, S5); none without it. */
    autoPlay: AutoPlayViewModel? = null,
    /** The session's agent: its avatar leads the title and opens [onOpenAgent] (per-agent-device-tools S13). */
    agent: AgentKey? = null,
    onOpenAgent: () -> Unit = {},
    /** The session's SMS subscription, over or not (listen-sms S9). */
    sms: ListenedSession? = null,
    onRenewSms: suspend () -> SmsRenewal = { SmsRenewal.NotAllowed },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val autoPlayState = autoPlay?.state?.collectAsStateWithLifecycle()?.value
    // "Activar" asks what background mode needs, one system request at a time, as Settings does (S5).
    val askPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        autoPlay?.permissionsAnswered(result.filterValues { it }.keys)
    }
    LaunchedEffect(autoPlayState?.asking) { autoPlayState?.asking?.let { askPermissions.launch(it.toTypedArray()) } }
    val picker = rememberAttachmentPicker()
    // A refused send gives its files back, like its text goes back to the draft (R3-003).
    LaunchedEffect(state.returnedFiles) {
        if (state.returnedFiles.isNotEmpty()) {
            picker.restore(state.returnedFiles)
            viewModel.filesReturned()
        }
    }
    // RF-O2: a file is saved where the user picks, through the system's save dialog.
    var saving by remember { mutableStateOf<Attachment?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val file = saving
        saving = null
        if (uri != null && file != null) viewModel.saveAttachment(file, uri.toString())
    }
    // S6: the session's images, in message order, for the full-screen viewer; open at the file id tapped.
    val images = remember(state.messages) {
        state.messages.flatMap { it.attachments }
            .filter { it.fileId.isNotEmpty() && it.mime.startsWith("image/") }
            .distinctBy { it.fileId }
    }
    // Each caption goes with its message's first file, here as in the bubble.
    val captions = remember(state.messages) {
        state.messages.mapNotNull { bubble -> bubble.caption?.let { c -> captionOwner(bubble.attachments)?.let { it.fileId to c } } }.toMap()
    }
    var viewing by rememberSaveable { mutableStateOf<String?>(null) }
    // What the audio notification says under the file's name: the session, or the agent while it has no title.
    val subtitle = state.title ?: agentName
    val context = LocalContext.current
    val actions = AttachmentActions(
        file = viewModel::attachmentFile,
        pin = viewModel::pinAttachment,
        playing = state.voice,
        onAudio = { viewModel.toggleAudio(it, subtitle) },
        audio = remember(viewModel) {
            AudioControls(viewModel::playbackProgress, viewModel::seekPlayback, viewModel::stopPlayback)
        },
        onSave = {
            saving = it
            save.launch(it.name)
        },
        image = viewModel::mediaImage,
        imageLoader = remember(context) { MediaImageLoader.get(context) },
        onOpenImage = { viewing = it.fileId },
        onOpen = viewModel::openAttachment,
        opening = state.opening,
        onShare = viewModel::shareAttachment,
        artifact = viewModel::artifact.takeIf { viewModel.showsArtifacts },
        artifactVersions = remember(state.messages, state.olderCursor == null) {
            artifactVersions(state.messages, complete = state.olderCursor == null)
        },
        onGoToMessage = viewModel::focusOn,
        filePaths = remember(state.messages) { filePaths(state.messages) },
    )
    // S9: the cached file is handed to the system's default app; if there is none, the person is told.
    LaunchedEffect(state.openRequest) {
        val request = state.openRequest ?: return@LaunchedEffect
        val intent = if (request.share) Intent.createChooser(shareIntent(context, request), null) else viewIntent(context, request)
        val started = runCatching { context.startActivity(intent) }.isSuccess
        viewModel.openHandled(noApp = !started)
    }
    val snackbar = remember { SnackbarHostState() }
    val renewScope = rememberCoroutineScope()
    val resources = LocalResources.current
    val title = state.title ?: untitled

    LaunchedEffect(state.deleted) { if (state.deleted) onDeleted() }
    var choosingDevices by rememberSaveable { mutableStateOf(false) }
    val openDevices = {
        viewModel.refreshDevices()
        choosingDevices = true
    }
    if (choosingDevices) DevicesSheet(state.devices, agentName, viewModel::chooseDevice, onDismiss = { choosingDevices = false })

    val problem = state.problem
    val problemText = problem?.let { problemMessage(it, agentName) }
    val retryLabel = stringResource(R.string.chat_retry)
    LaunchedEffect(problem) {
        if (problem == null || problemText == null) return@LaunchedEffect
        val action = if (problem == ChatProblem.LoadFailed) retryLabel else null
        val result = snackbar.showTimed(problemText, action)
        if (result == SnackbarResult.ActionPerformed) viewModel.retry() else viewModel.problemShown()
    }

    Scaffold(
        topBar = { Column {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                title = { Row(verticalAlignment = Alignment.CenterVertically) {
                    if (agent != null) {
                        val open = stringResource(R.string.chat_open_agent, agentName)
                        Box(
                            Modifier
                                .padding(end = 12.dp)
                                .clip(CircleShape)
                                .clickable(onClickLabel = open, onClick = onOpenAgent)
                                .semantics { contentDescription = open },
                        ) { AgentAvatarOf(agent, agentName, 36.dp) }
                    }
                    Column(
                        if (renamable) {
                            Modifier.combinedClickable(
                                onClickLabel = null,
                                onLongClickLabel = stringResource(R.string.chat_rename),
                                onLongClick = viewModel::askRename,
                                onClick = {},
                            )
                        } else {
                            Modifier
                        },
                    ) {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(R.string.chat_subtitle, agentName, kindLabel),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } },
                actions = {
                    onOpenLibrary?.let { open ->
                        IconButton(onClick = open) {
                            Icon(LibraryIcon, contentDescription = stringResource(R.string.library_chat_title))
                        }
                    }
                    if (state.markingUnread) {
                        CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                    } else ChatMenu(
                        onRename = viewModel::askRename.takeIf { renamable },
                        onInstructions = onOpenInstructions,
                        onMarkUnread = viewModel::markUnread,
                        onDelete = viewModel::askDelete,
                        autoPlay = autoPlayState?.on,
                        onAutoPlay = { autoPlay?.toggle() },
                        sms = sms,
                        onRenewSms = {
                            sms?.let { session -> renewScope.launch { snackbar.showTimed(resources.renewalText(session, onRenewSms()), null) } }
                        },
                        onDevices = openDevices.takeIf { state.devices.others.isNotEmpty() },
                    )
                },
            )
            MiniPlayerStrip()
            if (autoPlay != null && autoPlayState?.on == true) {
                AutoPlayStrip(autoPlayState.minutesLeft, onTurnOff = autoPlay::turnOff)
            }
        } },
        snackbarHost = { DismissibleSnackbarHost(snackbar) },
        bottomBar = {
            val editing = state.rewind != null || state.edit?.open == true
            Column {
                DevicesInUse(state.devices, onOpen = openDevices)
                Composer(
                    draft = state.draft,
                    working = state.turn != null,
                    stopping = state.turn?.stopping == true,
                    onDraft = viewModel::setDraft,
                    onSend = {
                        // A message sent opens the listening window again (audio-autoplay S3).
                        autoPlay?.messageSent()
                        // An edit is text only: the picked files stay out of it.
                        if (editing) viewModel.send()
                        else picker.send(state.draft, viewModel::send, viewModel::sendShared, viewModel::setDraft)
                    },
                    onStop = viewModel::stop,
                    onVoice = {
                        autoPlay?.messageSent()
                        viewModel.sendVoice(it)
                    },
                    attachments = if (editing) emptyList() else picker.files,
                    onAttach = picker::pick.takeIf { !editing },
                    onDetach = picker::remove,
                    rewindCount = state.rewind?.let { state.rewindCount() },
                    onCancelRewind = viewModel::cancelRewind,
                    editingQueued = state.edit?.open == true,
                    onCancelEdit = viewModel::cancelEdit,
                    commands = state.commands,
                )
            }
        },
    ) { padding ->
        ChatViewportBox(Modifier.padding(padding).fillMaxSize()) {
            when {
                state.loading && state.messages.isEmpty() ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                state.showsEmptyHint() ->
                    Text(
                        stringResource(R.string.chat_empty),
                        Modifier.align(Alignment.Center).padding(32.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                else -> Conversation(
                    state,
                    agentName,
                    onOlder = viewModel::loadOlder,
                    onNewer = viewModel::loadNewer,
                    onNewest = viewModel::goToNewest,
                    onFocusHandled = viewModel::focusHandled,
                    onUnreadHandled = viewModel::unreadHandled,
                    onCancelQueued = viewModel::cancelQueued,
                    onRetryQueued = viewModel::retryQueued,
                    onVoice = { viewModel.toggleVoice(it, subtitle) },
                    actions = actions,
                    onRewind = viewModel::startRewind,
                    onEdit = viewModel::startEdit,
                )
            }
        }
    }

    viewing?.let { id ->
        val start = images.indexOfFirst { it.fileId == id }
        // The image is gone (a rewind erased its message): nothing to show.
        if (start < 0) viewing = null
        else ImageViewer(
            images,
            start,
            actions,
            onClose = { viewing = null },
            captions = captions,
            // The same older-history paging the chat list uses: its images are put in front.
            olderCursor = state.olderCursor,
            loadingOlder = state.loadingOlder,
            onLoadOlder = viewModel::loadOlder,
        )
    }

    if (autoPlay != null && autoPlayState?.offering == true) {
        BackgroundOfferDialog(
            onOnlyInApp = autoPlay::playOnlyInApp,
            onBackground = autoPlay::playInBackground,
            onDismiss = autoPlay::dismissOffer,
        )
    }
    if (autoPlay != null && autoPlayState?.locationNote == true) {
        AlertDialog(
            onDismissRequest = autoPlay::dismissLocationNote,
            text = { Text(stringResource(R.string.device_tools_location_note)) },
            confirmButton = {
                TextButton(onClick = autoPlay::dismissLocationNote) { Text(stringResource(R.string.chat_auto_play_location_ok)) }
            },
        )
    }

    state.rename?.let { dialog ->
        RenameSessionDialog(
            current = state.title,
            busy = dialog.busy,
            onConfirm = viewModel::confirmRename,
            onDismiss = viewModel::dismissRename,
        )
    }

    LaunchedEffect(state.markedUnread) {
        if (state.markedUnread) onBack()
    }

    state.delete?.let { dialog ->
        DeleteSessionDialog(
            title = title,
            agentName = agentName,
            dialog = dialog,
            working = state.turn != null,
            onConfirm = viewModel::confirmDelete,
            onDismiss = viewModel::dismissDelete,
        )
    }
}

@Composable
internal fun ChatMenu(
    onRename: (() -> Unit)?,
    onInstructions: () -> Unit,
    onMarkUnread: () -> Unit,
    onDelete: () -> Unit,
    /** The session's auto-play switch (audio-autoplay S1); no item without it. */
    autoPlay: Boolean? = null,
    onAutoPlay: () -> Unit = {},
    /** Its SMS subscription, over or not; no renew item without it (listen-sms S9). */
    sms: ListenedSession? = null,
    onRenewSms: () -> Unit = {},
    /** Opens the devices of the chat (client-declared-tools S5); no item when there is no other. */
    onDevices: (() -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.chat_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            autoPlay?.let { on ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_auto_play), style = MaterialTheme.typography.bodyLarge) },
                    leadingIcon = { Icon(HeadphonesIcon, contentDescription = null) },
                    trailingIcon = { Switch(checked = on, onCheckedChange = null) },
                    modifier = Modifier.semantics {
                        role = Role.Switch
                        toggleableState = ToggleableState(on)
                    },
                    onClick = {
                        open = false
                        onAutoPlay()
                    },
                )
            }
            sms?.let { session ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(stringResource(R.string.sms_listen_renew), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                LocalResources.current.listeningState(session),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    leadingIcon = { Icon(SmsIcon, contentDescription = null) },
                    onClick = {
                        open = false
                        onRenewSms()
                    },
                )
            }
            onRename?.let { rename ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_rename), style = MaterialTheme.typography.bodyLarge) },
                    leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                    onClick = {
                        open = false
                        rename()
                    },
                )
            }
            onDevices?.let { devices ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_devices), style = MaterialTheme.typography.bodyLarge) },
                    leadingIcon = { Icon(DevicesIcon, contentDescription = null) },
                    onClick = {
                        open = false
                        devices()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_instructions), style = MaterialTheme.typography.bodyLarge) },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                onClick = {
                    open = false
                    onInstructions()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_mark_unread), style = MaterialTheme.typography.bodyLarge) },
                leadingIcon = { Icon(Icons.Filled.MailOutline, contentDescription = null) },
                onClick = {
                    open = false
                    onMarkUnread()
                },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_delete), style = MaterialTheme.typography.bodyLarge) },
                leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                colors = MenuDefaults.itemColors(
                    textColor = MaterialTheme.colorScheme.error,
                    leadingIconColor = MaterialTheme.colorScheme.error,
                ),
                onClick = {
                    open = false
                    onDelete()
                },
            )
        }
    }
}

/** How long "Ir al mensaje" keeps the message aligned while its bubble settles (images decoding). */
private const val FOCUS_SETTLE_MS = 1_500L

/** How close to the newest the list counts as at the end: within it the way down hides. */
private val NEAR_END = 96.dp

/** Room kept above the first new item when following stops at it. */
private val FOLLOW_TOP_MARGIN = 8.dp

/** Space between two items of the conversation. */
private val ITEM_SPACING = 14.dp

/** Above this many unread messages the badge shows "99+". */
private const val MAX_BADGE = 99

/**
 * Where the bubble with server id [ChatState.focusId] sits in the reversed conversation list:
 * after the queued messages and the live trail, counting the time marks emitted with each bubble.
 * Null when the message is not shown.
 */
internal fun focusItemIndex(state: ChatState, marks: Map<String, TimeMark>): Int? {
    val id = state.focusId ?: return null
    return itemIndex(state, marks) { it.id == id }
}

/**
 * Where the "new messages" line sits in the reversed conversation list (first-unread S3): right
 * after the bubble it goes above. Null when there is no line.
 */
internal fun newLineItemIndex(state: ChatState, marks: Map<String, TimeMark>): Int? {
    val key = state.newFromKey ?: return null
    return itemIndex(state, marks) { it.key == key }?.plus(1)
}

/** The list index of the first bubble [match] takes, counting what [Conversation] emits before and around each bubble. */
private fun itemIndex(state: ChatState, marks: Map<String, TimeMark>, match: (ChatBubble) -> Boolean): Int? {
    var index = state.queued.size + (state.turn?.let { 1 + it.items.size } ?: 0) + if (state.newerCursor != null) 1 else 0
    for (bubble in state.messages.asReversed()) {
        if (match(bubble)) return index
        index += 1 + (if (marks[bubble.key] != null) 1 else 0) + if (bubble.key == state.newFromKey) 1 else 0
    }
    return null
}

/**
 * Where the bubble [key] sits in the reversed conversation list: in the live trail, after the
 * turn's status, or among the conversation's bubbles. Null when it is not shown.
 */
internal fun bubbleItemIndex(state: ChatState, marks: Map<String, TimeMark>, key: String): Int? {
    state.turn?.let { turn ->
        val inTrail = turn.items.asReversed().indexOfFirst { it.key == key }
        if (inTrail >= 0) return state.queued.size + (if (state.newerCursor != null) 1 else 0) + 1 + inTrail
    }
    return itemIndex(state, marks) { it.key == key }
}

/** What the person has sent from this screen so far: the newest bubble sent from here, and how many wait for the network. */
internal data class SentMark(val lastLocalKey: String?, val queued: Int)

internal fun ChatState.sentMark() =
    SentMark(newestFirst().firstOrNull { it.key.startsWith(LOCAL_KEY_PREFIX) }?.key, queued.size)

/** Every bubble on screen, newest first: the live trail (newer) then the conversation. */
private fun ChatState.newestFirst(): Sequence<ChatBubble> =
    (turn?.items.orEmpty().asReversed().asSequence()) + messages.asReversed().asSequence()

/** The newest bubble on screen, in the live trail or the conversation. */
internal fun ChatState.newestKey(): String? = newestFirst().firstOrNull()?.key

/** The bubble just older than [key]: the floor when [key] is what was just sent, so following stops with it at the top. */
internal fun ChatState.keyBefore(key: String): String? {
    val bubbles = newestFirst().toList()
    val at = bubbles.indexOfFirst { it.key == key }
    return if (at < 0) null else bubbles.getOrNull(at + 1)?.key
}

/**
 * Where the list goes when new content comes: plain holders, read when content changes and written by the
 * person's gestures, so nothing here recomposes.
 */
internal class Follower {
    /** New content moves the list down, up to the [floor]. */
    var following = true

    /** The newest bubble already read: what comes after it may not rise past the top edge unseen. Null: no limit. */
    var floor: String? = null

    /** A finger is on the list: nothing moves it but the finger. */
    var dragging = false

    /** The person moved the list (a drag, its fling, or the way down): reaching the end from there is reading it all. */
    var byHand = false

    /** What was said when the list last placed itself, and what had been sent then. */
    var said: Triple<List<ChatBubble>, List<ChatBubble>?, List<QueuedMessage>>? = null
    var sent: SentMark? = null

    fun follow(floor: String?) {
        following = true
        this.floor = floor
        byHand = false
    }

    fun takenByHand() {
        dragging = true
        hold()
    }

    /** The list stays where it is until the person is back at the end. */
    fun hold() {
        following = false
        byHand = true
    }
}

/** The agent's messages after the newest one that came into view: the badge on the way down. */
internal fun ChatState.unreadCount(seen: Set<Any>): Int {
    val said = newestFirst().filter { it.role == ChatRole.AGENT }.map { it.key }.toList()
    val newestSeen = said.indexOfFirst { it in seen }
    return if (newestSeen < 0) 0 else newestSeen
}

/** A message went out from here since [before]: the list goes down to it. What others say leaves the reading place alone. */
internal fun SentMark.sentSince(before: SentMark) =
    (lastLocalKey != null && lastLocalKey != before.lastLocalKey) || queued > before.queued

/** Keys of the bubbles the view models add for a message sent from this device. */
private const val LOCAL_KEY_PREFIX = "local-"

/** Nothing said yet and nothing waiting to be sent: the hint to start, instead of the conversation. */
internal fun ChatState.showsEmptyHint() =
    messages.isEmpty() && turn == null && problem == null && queued.isEmpty()

@Composable
internal fun Conversation(
    state: ChatState,
    agentName: String,
    onOlder: () -> Unit,
    onNewer: () -> Unit,
    onNewest: () -> Unit,
    onFocusHandled: () -> Unit,
    onUnreadHandled: () -> Unit,
    onCancelQueued: (Long) -> Unit,
    onRetryQueued: (Long) -> Unit,
    onVoice: (String) -> Unit,
    actions: AttachmentActions,
    onRewind: (String) -> Unit,
    /** Edits a message the agent has not read, by its client id. */
    onEdit: (String) -> Unit,
) {
    val list = rememberLazyListState()
    // Newest at the bottom: the list is reversed, so item 0 is the last thing said.
    val newestFirst = state.messages.asReversed()
    val marks = remember(state.messages) { timeMarks(state.messages, java.time.ZoneId.systemDefault()) }
    // One rule: while following, the list goes as far down as it can, but nothing new rises past the top edge
    // unseen. "New" is what came after the floor: the newest bubble already read. Only one place moves the list
    // for new content, before it is drawn; it never moves the list up.
    val follower = remember { Follower() }
    val current by rememberUpdatedState(state)
    val topRoom = with(LocalDensity.current) { (FOLLOW_TOP_MARGIN - ITEM_SPACING).roundToPx() }
    // Looking at a tool call holds the list where it is; once done, at the end, it follows again.
    val peek = rememberToolPeek()
    SideEffect {
        peek.onLook = follower::hold
        peek.onDone = { if (!list.canScrollBackward) follower.follow(current.newestKey()) }
    }
    ToolPeekSheet(peek) { state.turn?.items.orEmpty() + state.messages }
    val said = Triple(state.messages, state.turn?.items, state.queued)
    if (follower.said != said) {
        val before = follower.said
        follower.said = said
        val sent = state.sentMark()
        val sentNow = follower.sent?.let { sent.sentSince(it) } == true
        follower.sent = sent
        when {
            // Sent from here: following until what was sent reaches the top (one waiting for the network: the end).
            sentNow -> follower.follow(sent.lastLocalKey?.let(state::keyBefore) ?: state.newestKey())
            // Opened: what shows is read.
            before == null || before.first.isEmpty() -> follower.floor = state.newestKey()
        }
        if (before != null && follower.following && !follower.dragging) {
            // Read without observation on purpose: it must not recompose on every scroll frame.
            @SuppressLint("FrequentlyChangingValue")
            val info = Snapshot.withoutReadObservation { list.layoutInfo }
            val floor = follower.floor?.let { bubbleItemIndex(state, marks, it) }
            when {
                info.viewportSize.height == 0 -> Unit
                // The floor's bottom at the top edge, so what came after it starts there; the list stops at its
                // end when that all fits.
                floor != null -> list.requestScrollToItem(floor, topRoom - info.viewportEndOffset)
                else -> list.requestScrollToItem(0)
            }
        } else if (before?.second != null && state.turn == null && !follower.dragging) {
            // The list holds its place by its lowest item. When that was the turn's status, gone now, by the one above.
            @SuppressLint("FrequentlyChangingValue")
            val visible = Snapshot.withoutReadObservation { list.layoutInfo.visibleItemsInfo }
            if (visible.firstOrNull()?.key == "turn") {
                visible.firstNotNullOfOrNull { item -> (item.key as? String)?.let { bubbleItemIndex(state, marks, it) }?.let { it to item.offset } }
                    ?.let { (index, offset) -> list.requestScrollToItem(index, -offset) }
            }
        }
    }
    // The person takes the list by hand: it stays where they leave it, following again only at the end.
    LaunchedEffect(list) {
        list.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> follower.takenByHand()
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    follower.dragging = false
                    if (!list.canScrollBackward) follower.follow(current.newestKey())
                }
            }
        }
    }
    // A fling or the way down that ends at the end: everything on screen is read, following again.
    LaunchedEffect(list) {
        snapshotFlow { list.canScrollBackward }.collect { below ->
            if (!below && follower.byHand && !follower.dragging) follower.follow(current.newestKey())
        }
    }
    // What came into view: the agent's messages after the newest one seen are the unread ones.
    var seen by remember { mutableStateOf(emptySet<Any>()) }
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.map { it.key } }.collect { keys -> seen = seen + keys }
    }
    val unread = state.unreadCount(seen)
    // "Ir al mensaje": scrolled to the message, a third of the screen above the bottom edge so what follows shows too.
    // A message taller than the room left above that is aligned by its top instead: its file (a photo, an audio)
    // sits at the top of the bubble, and that is what the user came for.
    LaunchedEffect(state.focusId) {
        val id = state.focusId ?: return@LaunchedEffect
        follower.following = false
        focusItemIndex(state, marks)?.let { index ->
            val viewport = list.layoutInfo.viewportSize.height
            list.scrollToItem(index, -(viewport / 3))
            // The bubble may still grow (an image decoding into its slot), so it is aligned again while its size
            // settles, for a moment and only while the user is not scrolling.
            withTimeoutOrNull(FOCUS_SETTLE_MS) {
                snapshotFlow { list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.size }
                    .filterNotNull()
                    .distinctUntilChanged()
                    .collect { size ->
                        if (size > viewport - viewport / 3 && !list.isScrollInProgress) {
                            // Reversed list: the offset moves the item's bottom edge; this puts its top just under the top edge.
                            list.scrollToItem(index, size - viewport + viewport / 20)
                        }
                    }
            }
        }
        onFocusHandled()
    }
    // Opened on the first unread message: its line just under the top edge, what was read before it above.
    LaunchedEffect(state.unreadScroll) {
        if (!state.unreadScroll) return@LaunchedEffect
        follower.following = false
        newLineItemIndex(state, marks)?.let { index ->
            list.scrollToItem(index)
            val viewport = list.layoutInfo.viewportSize.height
            val size = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.size ?: 0
            // Reversed list: the offset moves the item's bottom edge; this puts its top an eighth of the screen down.
            list.scrollToItem(index, size - viewport + viewport / 8)
        }
        onUnreadHandled()
    }
    val scope = rememberCoroutineScope()
    // Scrolled up from the newest, past a short margin: the way down shows until the end is close again.
    val nearEnd = with(LocalDensity.current) { NEAR_END.roundToPx() }
    val awayFromNewest by remember {
        derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > nearEnd }
    }

    Box(Modifier.fillMaxSize()) {
    LazyColumn(
        state = list,
        reverseLayout = true,
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(ITEM_SPACING, Alignment.Bottom),
    ) {
        // Opened on a message: newer history is still to be paged in below the last one shown.
        if (state.newerCursor != null) {
            item(key = "newer") {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (state.loadingNewer) {
                        CircularProgressIndicator(Modifier.size(24.dp))
                    } else {
                        TextButton(onClick = onNewer) { Text(stringResource(R.string.chat_load_newer)) }
                    }
                }
            }
        }
        // Waiting for the network: below everything already said, the newest last.
        items(state.queued.asReversed(), key = { "queued-${it.id}" }) { queued ->
            QueuedMessageItem(
                queued.text,
                queued.failure,
                onCancel = { onCancelQueued(queued.id) },
                onRetry = { onRetryQueued(queued.id) },
                files = queued.files,
                sending = queued.sending,
                edited = state.edit?.let { it.clientMessageId == queued.clientMessageId } == true,
                paused = state.isPaused(queued),
                onEdit = if (state.canEdit(queued)) ({ onEdit(queued.clientMessageId!!) }) else null,
            )
        }
        // Messages sent during the turn show in its trail, where the agent was when they went.
        state.turn?.let { turn -> turnTrail(turn, peek) { bubble -> UserMessage(bubble, voice = state.voice, onVoice = onVoice, actions = actions, tellsRead = state.tellsRead) } }
        newestFirst.forEach { bubble -> item(key = bubble.key) {
            Highlighted(on = state.highlightOn, enabled = bubble.id != null && bubble.id == state.highlightId) {
            when (bubble.role) {
                ChatRole.USER -> UserMessage(
                    bubble,
                    voice = state.voice,
                    onVoice = onVoice,
                    actions = actions,
                    rewound = state.isRewound(bubble),
                    onRewind = if (state.canRewind(bubble)) ({ onRewind(bubble.key) }) else null,
                    onEdit = if (state.canEdit(bubble)) ({ onEdit(bubble.clientMessageId!!) }) else null,
                    edited = state.edit?.let { it.clientMessageId == bubble.clientMessageId } == true,
                    tellsRead = state.tellsRead,
                )
                ChatRole.AGENT -> AgentMessage(bubble, actions)
                ChatRole.TOOLS -> ToolGroup(bubble, running = false, peek)
            }
            }
        }
            // Reversed list: emitted after the bubble, the line and the mark show above it.
            if (bubble.key == state.newFromKey) item(key = "new-messages") { NewMessagesLine(state.newCount()) }
            marks[bubble.key]?.let { mark -> item(key = "mark-${bubble.key}") { TimeMarkRow(mark) } }
        }
        if (state.olderCursor != null) {
            item(key = "older") {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (state.loadingOlder) {
                        CircularProgressIndicator(Modifier.size(24.dp))
                    } else {
                        TextButton(onClick = onOlder) { Text(stringResource(R.string.chat_load_older)) }
                    }
                }
            }
        }
    }
    // The way down slides in while the newest is out of sight: scrolled up, or newer history still to be paged in.
    AnimatedVisibility(
        visible = state.newerCursor != null || awayFromNewest || unread > 0,
        enter = slideInVertically { it * 2 } + fadeIn(),
        exit = slideOutVertically { it * 2 } + fadeOut(),
        modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
    ) {
        BadgedBox(
            badge = {
                if (unread > 0) Badge { Text(if (unread > MAX_BADGE) "$MAX_BADGE+" else "$unread") }
            },
        ) {
            SmallFloatingActionButton(
                onClick = {
                    // The newest already loaded: scroll down to it; else the newest page replaces the window.
                    if (state.newerCursor == null) scope.launch { list.animateScrollToItem(0) }
                    follower.byHand = true
                    onNewest()
                },
                shape = CircleShape,
            ) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.chat_go_newest))
            }
        }
    }
    }
}

/** Above the first unread message the chat opened on (first-unread S3): a line in the primary color with how many are new. */
@Composable
internal fun NewMessagesLine(count: Int) {
    val color = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        HorizontalDivider(Modifier.weight(1f), thickness = 1.dp, color = color.copy(alpha = 0.45f))
        Text(
            pluralStringResource(R.plurals.chat_new_messages, count, count).uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = color,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp),
        )
        HorizontalDivider(Modifier.weight(1f), thickness = 1.dp, color = color.copy(alpha = 0.45f))
    }
}

@Composable
internal fun TimeMarkRow(mark: TimeMark) {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val pattern = when (mark) {
        is TimeMark.Day -> stringResource(R.string.chat_day_mark)
        is TimeMark.Hour -> "HH:mm"
    }
    val text = remember(mark, pattern, locale) {
        java.time.Instant.ofEpochMilli(mark.at).atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern(pattern, locale))
    }
    val color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
    val style = MaterialTheme.typography.labelSmall
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (mark is TimeMark.Day) HorizontalDivider(Modifier.weight(1f), thickness = 0.5.dp, color = color.copy(alpha = 0.4f))
        Text(text, style = style, color = color, modifier = Modifier.padding(horizontal = 8.dp))
        if (mark is TimeMark.Day) HorizontalDivider(Modifier.weight(1f), thickness = 0.5.dp, color = color.copy(alpha = 0.4f))
    }
}

@Composable
internal fun UserMessage(
    bubble: ChatBubble,
    voice: VoicePlayback? = null,
    onVoice: ((String) -> Unit)? = null,
    actions: AttachmentActions? = null,
    /** Part of what an open rewind will erase: grayed out. */
    rewound: Boolean = false,
    /** Starts a rewind to this message; null when none is offered (S1). */
    onRewind: (() -> Unit)? = null,
    /** Edits it before the agent reads it; null when it cannot be (message-queue). */
    onEdit: (() -> Unit)? = null,
    /** It is the one being edited. */
    edited: Boolean = false,
    /** Whether the server says when the agent reads a message. */
    tellsRead: Boolean = true,
) {
    val text = bubble.rewindText()
    val tick = bubble.tick(tellsRead)
    var selecting by remember { mutableStateOf(false) }
    if (selecting) SelectTextSheet(onDismiss = { selecting = false }) { Text(text, style = MaterialTheme.typography.bodyLarge) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SwipeToEdit(onEdit ?: onRewind) {
            MessageMenu(userActions(text, onRewind, onEdit, onSelect = { selecting = true }), UserBubble) { openMenu ->
                Surface(
                    shape = UserBubble,
                    color = when {
                        rewound -> MaterialTheme.colorScheme.surfaceVariant
                        tick == MessageTick.WAITING -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = ON_DEVICE_ALPHA)
                        else -> MaterialTheme.colorScheme.primaryContainer
                    },
                    border = if (edited) editedBorder() else null,
                    contentColor = if (rewound) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.widthIn(max = 300.dp),
                ) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (bubble.voice) {
                            // Only the server's copy can be played: a note still on its way has no file yet.
                            val note = bubble.attachments.firstOrNull { it.mime.startsWith("audio/") }
                            val playable = onVoice != null && note != null
                            VoiceNote(
                                bubble.transcription,
                                // Marked by its file, also when a cascade started it (audio-cascade S8).
                                playback = voice?.takeIf { note != null && it.key == "file:${note.fileId}" },
                                onToggle = if (playable) ({ onVoice?.invoke(bubble.key) }) else null,
                                controls = actions?.audio,
                                durationMs = note?.durationMs,
                            )
                        }
                        // The note's own audio file is the voice row above.
                        Attachments(bubble.attachments.filterNot { bubble.voice && it.mime.startsWith("audio/") }, actions, onHold = openMenu)
                        MarkedBody(bubble.text) { if (tick != null) TickMark(tick) }
                    }
                }
            }
        }
    }
}

/** How strong the bubble of a message still on this device is. */
private const val ON_DEVICE_ALPHA = 0.6f

@Composable
private fun editedBorder() = BorderStroke(2.dp, MaterialTheme.colorScheme.primary)

/** What a bubble says with its [mark] in the corner, or the mark alone under its files or voice note. */
@Composable
private fun ColumnScope.MarkedBody(text: String, mark: @Composable () -> Unit) {
    if (text.isNotBlank()) MarkedText(text, mark) else Box(Modifier.align(Alignment.End)) { mark() }
}

/** What holding one of the user's messages offers: a photo without text has nothing to copy. */
@Composable
private fun userActions(text: String, onRewind: (() -> Unit)?, onEdit: (() -> Unit)?, onSelect: () -> Unit): List<MessageAction> {
    val clipboard = LocalClipboardManager.current
    return buildList {
        if (onEdit != null) add(MessageAction(stringResource(R.string.chat_edit), Icons.Filled.Edit, shortcut = true, onEdit))
        if (onRewind != null) add(MessageAction(stringResource(R.string.chat_edit_from_here), Icons.Filled.Edit, shortcut = true, onRewind))
        if (text.isNotBlank()) {
            add(MessageAction(stringResource(R.string.chat_copy), CopyIcon) { clipboard.setText(AnnotatedString(text)) })
            add(MessageAction(stringResource(R.string.chat_select_text), SelectTextIcon, onClick = onSelect))
        }
    }
}

/** A message waiting on this device for the network (S10), or refused by the server for good. */
@Composable
internal fun QueuedMessageItem(
    text: String,
    failure: String?,
    onCancel: () -> Unit,
    onRetry: (() -> Unit)? = null,
    files: List<QueuedFile> = emptyList(),
    /** On its way right now: too late to cancel it. */
    sending: Boolean = false,
    /** Being edited in the composer (message-queue). */
    edited: Boolean = false,
    /** It waits for the edit of one before it. */
    paused: Boolean = false,
    /** Edits it; null when it cannot be. */
    onEdit: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        SwipeToEdit(onEdit) {
            MessageMenu(queuedActions(text, onEdit), UserBubble) {
                Surface(
                    shape = UserBubble,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = ON_DEVICE_ALPHA),
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    border = if (edited) editedBorder() else null,
                    modifier = Modifier.widthIn(max = 300.dp),
                ) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        files.forEach { file ->
                            if (file.voice) VoiceNote(transcription = null) else AttachmentChip(Attachment("", file.name, file.mime, -1))
                        }
                        MarkedBody(text) {
                            when {
                                edited -> BubbleMark(Icons.Filled.Edit, stringResource(R.string.chat_editing_queued), MaterialTheme.colorScheme.primary)
                                // The note under it says it.
                                paused -> BubbleMark(PauseIcon, description = null)
                                failure == null -> TickMark(MessageTick.WAITING)
                            }
                        }
                    }
                }
            }
        }
        // The bar over the composer says it, and has its Cancel.
        if (edited) return@Column
        Row(verticalAlignment = Alignment.CenterVertically) {
            Note(
                when {
                    failure != null -> stringResource(R.string.chat_queued_failed, failure)
                    paused -> stringResource(R.string.chat_paused)
                    sending -> stringResource(R.string.chat_sending)
                    else -> stringResource(R.string.chat_queued)
                },
            )
            // A refused message (a revoked token, before re-pairing) can be tried again.
            if (failure != null && onRetry != null) {
                TextButton(onClick = onRetry) { Text(stringResource(R.string.chat_retry)) }
            }
            if (!sending) TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        }
    }
}

/** What holding a message still on this device offers. */
@Composable
private fun queuedActions(text: String, onEdit: (() -> Unit)?): List<MessageAction> {
    val clipboard = LocalClipboardManager.current
    return buildList {
        if (onEdit != null) add(MessageAction(stringResource(R.string.chat_edit), Icons.Filled.Edit, shortcut = true, onEdit))
        if (text.isNotBlank()) add(MessageAction(stringResource(R.string.chat_copy), CopyIcon) { clipboard.setText(AnnotatedString(text)) })
    }
}

@Composable
internal fun AgentMessage(bubble: ChatBubble, actions: AttachmentActions? = null) {
    // An artifact takes the whole width of the chat (artifacts-iart); the rest keeps the bubble's.
    val wide = actions?.artifact != null && bubble.attachments.any { it.fileId.isNotEmpty() && it.isArtifact }
    Column(Modifier.widthIn(max = if (wide) Dp.Infinity else 330.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Attachments(bubble.attachments, actions, bubble.caption)
        if (bubble.text.isNotBlank()) AgentText(bubble.text)
    }
}

/** An agent's words: holding them opens the menu (message-menu S4). Its files keep their own touches. */
@Composable
private fun AgentText(text: String) {
    var selecting by remember { mutableStateOf(false) }
    if (selecting) SelectTextSheet(onDismiss = { selecting = false }) { MarkdownText(text, selectable = false) }
    val clipboard = LocalClipboardManager.current
    val actions = listOf(
        // Rich text where it is understood; an app that takes only text gets the Markdown.
        MessageAction(stringResource(R.string.chat_copy_formatted), CopyIcon) {
            clipboard.setClip(ClipEntry(ClipData.newHtmlText(null, text, markdownToHtml(text))))
        },
        MessageAction(stringResource(R.string.chat_copy_plain), PlainTextIcon) { clipboard.setText(AnnotatedString(markdownToPlain(text))) },
        MessageAction(stringResource(R.string.chat_select_text), SelectTextIcon) { selecting = true },
    )
    MessageMenu(actions, RoundedCornerShape(12.dp), litMargin = 8.dp) { MarkdownText(text, selectable = false) }
}

/** A voice note in a bubble, with what it said under it (CA-9). */
@Composable
internal fun VoiceNote(
    transcription: String?,
    playback: VoicePlayback? = null,
    onToggle: (() -> Unit)? = null,
    controls: AudioControls? = null,
    durationMs: Long? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (onToggle == null) {
            // Still on its way: there is no file to play yet.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(MicIcon, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.chat_voice_note), style = MaterialTheme.typography.labelLarge)
            }
        } else {
            // The same player as an audio file, without a surface of its own: the bubble is its surface.
            AudioBubble(
                title = stringResource(R.string.chat_voice_note),
                durationMs = durationMs,
                playback = playback,
                onToggle = onToggle,
                controls = controls,
                contained = false,
                voice = true,
            )
        }
        if (transcription != null) {
            Text(transcription, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic)
        }
    }
}

@Composable
internal fun AttachmentChip(attachment: Attachment) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Text(
            attachment.name,
            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun Composer(
    draft: String,
    working: Boolean,
    onDraft: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onVoice: (Upload) -> Unit,
    hint: String = stringResource(R.string.chat_message_hint),
    /** Photos and files picked to go with the draft (S17); the draft is their caption. */
    attachments: List<SharedFile> = emptyList(),
    onAttach: ((AttachSource) -> Unit)? = null,
    onDetach: (SharedFile) -> Unit = {},
    /** How many messages an open rewind erases (S2); null when none is open. Attach and voice are hidden then. */
    rewindCount: Int? = null,
    onCancelRewind: () -> Unit = {},
    /** The draft is a queued message being edited (message-queue). Attach and voice are hidden then too. */
    editingQueued: Boolean = false,
    onCancelEdit: () -> Unit = {},
    /** The running turn was asked to stop: asking again does nothing. */
    stopping: Boolean = false,
    /** The slash commands offered while a `/` is being typed (gateway-slash-commands S6). */
    commands: List<SlashCommand> = emptyList(),
    /** Records voice notes; the device's microphone unless a test gives another. */
    recorder: NoteRecorder? = null,
) {
    val note = rememberVoiceNote(recorder)
    val recording = note.active
    // RF-I8: the server takes up to 50 MB a file; a bigger one is caught before it is sent.
    val tooLarge = attachments.filter { (it.size ?: 0) > ShareViewModel.MAX_UPLOAD_BYTES }.map { it.name }
    val hasContent = draft.isNotBlank() || attachments.isNotEmpty()
    val editing = rewindCount != null || editingQueued
    val field = rememberDraftField(draft, onDraft, editing)
    Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
        if (editing) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Away from Send, which is right under the other end: a hurried tap must not mix them up.
                TextButton(onClick = if (rewindCount != null) onCancelRewind else onCancelEdit) { Text(stringResource(R.string.cancel)) }
                Text(
                    if (rewindCount != null) pluralStringResource(R.plurals.chat_rewind_erases, rewindCount, rewindCount)
                    else stringResource(R.string.chat_editing_queued),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                )
            }
        }
        if (attachments.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                attachments.forEach { file -> PickedChip(file, onRemove = { onDetach(file) }) }
            }
        }
        val suggestions = SlashCommands.suggestions(draft, commands)
        if (suggestions.isNotEmpty() && !recording) {
            Surface(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Column {
                    suggestions.forEach { command ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onDraft("${command.name} ") }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(command.name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                command.description?.let { stringResource(it) }.orEmpty(),
                                Modifier.padding(start = 12.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        if (tooLarge.isNotEmpty()) {
            Text(
                stringResource(R.string.share_too_large, tooLarge.joinToString(", ")),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!recording && onAttach != null) AttachMenu(onAttach)
            // The field: the draft, or the note being recorded. The mic sits inside it, at the end,
            // and stays the same node through the swap so a held press is not lost.
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(24.dp)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (recording) {
                    RecordingBar(note, Modifier.weight(1f))
                } else {
                    TextField(
                        value = field.value,
                        onValueChange = field.onChange,
                        placeholder = { Text(hint) },
                        shape = RoundedCornerShape(24.dp),
                        maxLines = 5,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier.weight(1f).focusRequester(field.focus),
                    )
                }
                // A note goes alone: with text or files in the draft, or an edit open, there is no mic.
                if (recording || (!hasContent && !editing)) VoiceMic(note, onVoice, Modifier.padding(end = 4.dp))
            }
            Box(Modifier.size(48.dp)) {
                when {
                    note.mode == VoiceMode.HOLDING -> Unit
                    note.locked -> {
                        val context = LocalContext.current
                        val tapHint = stringResource(R.string.chat_record_hint)
                        FilledIconButton(
                            onClick = { note.finish()?.let(onVoice) ?: Toast.makeText(context, tapHint, Toast.LENGTH_SHORT).show() },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.chat_send_voice))
                        }
                    }
                    working && !hasContent -> FilledIconButton(onClick = onStop, enabled = !stopping, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.chat_stop))
                    }
                    else -> FilledIconButton(onClick = onSend, enabled = tooLarge.isEmpty() && hasContent, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.chat_send))
                    }
                }
            }
        }
    }
}

/** The composer's text field: the draft plus the cursor, which only the screen knows. */
private class DraftField(val value: TextFieldValue, val onChange: (TextFieldValue) -> Unit, val focus: FocusRequester)

/**
 * When [editing] a sent message starts, the field takes the focus with all its text selected: typing
 * replaces it, a tap places the cursor. Only then, so rebuilding the screen keeps the user's cursor.
 */
@Composable
private fun rememberDraftField(draft: String, onDraft: (String) -> Unit, editing: Boolean): DraftField {
    var typed by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(draft)) }
    var wasEditing by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val window = LocalWindowInfo.current
    val value = typed.copy(text = draft)
    LaunchedEffect(editing) {
        if (editing == wasEditing) return@LaunchedEffect
        wasEditing = editing
        typed = TextFieldValue(draft, if (editing) TextRange(0, draft.length) else TextRange(draft.length))
        if (editing) {
            // The menu that started this may still hold the window's focus, and the keyboard only opens with it.
            withTimeoutOrNull(WINDOW_FOCUS_WAIT_MS) { snapshotFlow { window.isWindowFocused }.first { it } }
            focus.requestFocus()
            keyboard?.show()
        }
    }
    return DraftField(
        value,
        onChange = {
            typed = it
            if (it.text != draft) onDraft(it.text)
        },
        focus,
    )
}

private const val WINDOW_FOCUS_WAIT_MS = 500L

/** Where the composer's attach menu picks from (S17). */
enum class AttachSource { PHOTOS, CAMERA, FILES }

@Composable
private fun AttachMenu(onAttach: (AttachSource) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(AttachIcon, contentDescription = stringResource(R.string.chat_attach))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf(
                AttachSource.PHOTOS to R.string.chat_attach_photos,
                AttachSource.CAMERA to R.string.chat_attach_camera,
                AttachSource.FILES to R.string.chat_attach_files,
            ).forEach { (source, label) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    onClick = {
                        open = false
                        onAttach(source)
                    },
                )
            }
        }
    }
}

@Composable
private fun PickedChip(file: SharedFile, onRemove: () -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                file.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.widthIn(max = 180.dp).padding(start = 12.dp),
            )
            IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.chat_attach_remove, file.name),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** Material's "attach_file" glyph (Apache 2.0); the icon set the app ships does not include it. */
private val AttachIcon: ImageVector by lazy {
    ImageVector.Builder("AttachFile", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            addPathNodes(
                "M16.5,6v11.5c0,2.21 -1.79,4 -4,4s-4,-1.79 -4,-4V5c0,-1.38 1.12,-2.5 2.5,-2.5s2.5,1.12 2.5,2.5v10.5" +
                    "c0,0.55 -0.45,1 -1,1s-1,-0.45 -1,-1V6H10v9.5c0,1.38 1.12,2.5 2.5,2.5s2.5,-1.12 2.5,-2.5V5" +
                    "c0,-2.21 -1.79,-4 -4,-4S7,2.79 7,5v12.5c0,3.04 2.46,5.5 5.5,5.5s5.5,-2.46 5.5,-5.5V6h-1.5z",
            ),
            fill = SolidColor(Color.Black),
        )
        .build()
}

@Composable
internal fun problemMessage(problem: ChatProblem, agentName: String): String = when (problem) {
    ChatProblem.LoadFailed -> stringResource(R.string.chat_load_failed)
    is ChatProblem.SendFailed -> stringResource(R.string.chat_send_failed)
    is ChatProblem.VoiceNotTranscribed -> when (problem.warning) {
        "voz_deshabilitada" -> stringResource(R.string.chat_voice_disabled, agentName)
        "audio_demasiado_grande" -> stringResource(R.string.chat_voice_too_long)
        else -> stringResource(R.string.chat_voice_not_transcribed)
    }
    is ChatProblem.TurnFailed -> problem.errorClass
        ?.let { stringResource(R.string.chat_turn_failed, agentName, it) }
        ?: stringResource(R.string.chat_turn_failed_unknown, agentName)
    ChatProblem.StopFailed -> stringResource(R.string.chat_stop_failed)
    ChatProblem.TurnInterrupted -> stringResource(R.string.chat_turn_interrupted, agentName)
    ChatProblem.VoicePlaybackFailed -> stringResource(R.string.chat_voice_play_failed)
    is ChatProblem.FileSaved -> stringResource(R.string.chat_file_saved, problem.name)
    is ChatProblem.SaveFailed -> stringResource(R.string.chat_file_save_failed, problem.name)
    is ChatProblem.OpenFailed -> stringResource(R.string.chat_media_unavailable, problem.name)
    is ChatProblem.NoAppToOpen -> stringResource(R.string.chat_file_no_app, problem.name)
    is ChatProblem.DeleteFailed -> when (problem.errorClass) {
        "turno_en_curso" -> stringResource(R.string.chat_delete_busy)
        "consolidacion_fallida" -> stringResource(R.string.chat_delete_learning_failed)
        "sesion_borrandose" -> stringResource(R.string.chat_delete_in_progress)
        else -> stringResource(R.string.chat_delete_failed)
    }
    is ChatProblem.RewindFailed -> when {
        problem.error is ApiResult.NetworkError -> stringResource(R.string.chat_rewind_offline)
        (problem.error as? ApiResult.HttpError)?.error == "turno_en_curso" -> stringResource(R.string.chat_rewind_busy)
        (problem.error as? ApiResult.HttpError)?.error == "rebobinado_invalido" -> stringResource(R.string.chat_rewind_invalid)
        else -> stringResource(R.string.chat_rewind_failed)
    }
    ChatProblem.EditTooLate -> stringResource(R.string.chat_edit_too_late)
    is ChatProblem.EditFailed ->
        stringResource(if (problem.error is ApiResult.NetworkError) R.string.chat_edit_offline else R.string.chat_edit_failed)
    ChatProblem.RewindUnconfirmed -> stringResource(R.string.chat_rewind_unconfirmed)
    ChatProblem.RenameFailed -> stringResource(R.string.chat_rename_failed)
    ChatProblem.DevicesNotKept -> stringResource(R.string.chat_devices_failed)
    ChatProblem.MarkUnreadFailed -> stringResource(R.string.unread_failed)
    ChatProblem.MessageNotFound -> stringResource(R.string.chat_message_not_found)
}

/** A plain square: material-icons-core has no stop icon. */
internal val StopIcon: ImageVector by lazy {
    ImageVector.Builder("Stop", 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes("M6,6h12v12H6z"), fill = SolidColor(Color.Black))
        .build()
}
