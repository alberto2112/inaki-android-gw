package dev.inaki.desktop.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.chat.ChatBubble
import dev.inaki.app.ui.chat.ChatRole
import dev.inaki.app.ui.chat.ChatState
import dev.inaki.app.ui.chat.ChatViewModel
import dev.inaki.core.outbox.QueuedMessage
import dev.inaki.desktop.resources.*
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * What was said, the newest at the bottom, with the running turn after it. The box may be [free]
 * to write a message again in it.
 */
@Composable
internal fun Conversation(state: ChatState, chat: ChatViewModel, files: FileActions, free: Boolean) {
    val list = rememberLazyListState()
    val items = remember(state) { state.items() }
    val follower = remember(list) { Follower(list) }
    // Looking at a call keeps the list where it is.
    val tools = remember(follower) { OpenTools(onLook = follower::hold, onDone = { follower.moved(false) }) }
    val scope = rememberCoroutineScope()
    val margin = with(LocalDensity.current) { (8.dp - SPACING).roundToPx() }

    fun correction(of: ChatBubble) = when {
        !free -> null
        state.canEdit(of) -> Correction(Res.string.chat_edit) { chat.startEdit(of.clientMessageId!!) }
        state.canRewind(of) -> Correction(Res.string.chat_edit_from_here) { chat.startRewind(of.key) }
        else -> null
    }
    fun correction(of: QueuedMessage) =
        if (free && state.canEdit(of)) Correction(Res.string.chat_edit) { chat.startEdit(of.clientMessageId!!) } else null
    fun edited(clientMessageId: String?) = clientMessageId != null && clientMessageId == state.edit?.clientMessageId

    follower.show(items, margin)
    LaunchedEffect(list) {
        var first = true
        snapshotFlow { list.isScrollInProgress }.collect { moving ->
            if (!first) follower.moved(moving)
            first = false
        }
    }
    suspend fun scrollNearTop(row: Int) {
        follower.hold()
        list.scrollToItem(row)
        val height = list.layoutInfo.viewportSize.height
        val size = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == row }?.size ?: 0
        // The list is reversed: the offset moves the bottom edge of the row.
        list.scrollToItem(row, size - height + height / 8)
        follower.hold()
    }
    // Opened on the first unread message: its line near the top, with a little of what was read above.
    LaunchedEffect(state.unreadScroll) {
        if (!state.unreadScroll) return@LaunchedEffect
        val line = items.indexOfFirst { it is ChatItem.NewLine }
        if (line >= 0) scrollNearTop(line)
        chat.unreadHandled()
    }

    // Opened on one message: near the top, whole if it fits.
    LaunchedEffect(state.focusId) {
        val id = state.focusId ?: return@LaunchedEffect
        val row = items.indexOfFirst { it is ChatItem.Said && it.bubble.id == id }
        if (row >= 0) scrollNearTop(row)
        chat.focusHandled()
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(SPACING, Alignment.Bottom),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items(items, key = { it.key }, contentType = { it::class }) { item ->
                val lit = state.highlightOn && item is ChatItem.Said && item.bubble.id != null && item.bubble.id == state.highlightId
                val light by animateColorAsState(if (lit) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                val erased = item is ChatItem.Said && state.isRewound(item.bubble)
                Box(Modifier.widthIn(max = 760.dp).fillMaxWidth().background(light, RoundedCornerShape(12.dp)).alpha(if (erased) ERASED_ALPHA else 1f)) {
                    when (item) {
                        ChatItem.Newer -> More(Res.string.chat_load_newer, state.loadingNewer, chat::loadNewer)
                        ChatItem.Older -> More(Res.string.chat_load_older, state.loadingOlder, chat::loadOlder)
                        is ChatItem.Waiting -> WaitingMessage(
                            item.message,
                            onRetry = { chat.retryQueued(item.message.id) },
                            onCancel = { chat.cancelQueued(item.message.id) },
                            correction(item.message),
                            edited(item.message.clientMessageId),
                            state.isPaused(item.message),
                        )
                        is ChatItem.Working -> WorkingLine(item.turn)
                        is ChatItem.NewLine -> NewMessagesLine(item.count)
                        is ChatItem.Time -> TimeLine(item.mark)
                        is ChatItem.Said -> when (item.bubble.role) {
                            ChatRole.USER -> UserMessage(item.bubble, state.tellsRead, files, correction(item.bubble), edited(item.bubble.clientMessageId))
                            ChatRole.AGENT -> AgentMessage(item.bubble, files)
                            ChatRole.TOOLS -> ToolGroup(item.bubble, item.filling, tools)
                        }
                    }
                }
            }
        }
        VerticalScrollbar(
            rememberScrollbarAdapter(list),
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(2.dp),
            reverseLayout = true,
        )
        val away by remember(list) { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > AWAY_PX } }
        if (away || state.newerCursor != null) {
            SmallFloatingActionButton(
                onClick = {
                    if (state.newerCursor == null) scope.launch { list.animateScrollToItem(0) }
                    chat.goToNewest()
                },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                shape = CircleShape,
            ) { Icon(DownIcon, contentDescription = stringResource(Res.string.chat_go_newest)) }
        }
    }
}

private val SPACING = 14.dp

/** How much is left to see of what a rewind is about to erase. */
private const val ERASED_ALPHA = 0.4f

/** How far from the end the button to go back to it shows. */
private const val AWAY_PX = 150

@Composable
private fun More(text: StringResource, loading: Boolean, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (loading) CircularProgressIndicator(Modifier.size(24.dp)) else TextButton(onClick) { Text(stringResource(text)) }
    }
}
