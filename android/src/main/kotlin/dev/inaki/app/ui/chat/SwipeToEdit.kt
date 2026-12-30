package dev.inaki.app.ui.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** How far a message is dragged for a release to edit it, and how far it can go. */
private val EditAt = 64.dp
private val DragLimit = 88.dp

/**
 * Dragging the message left uncovers a pencil that fills once letting go will edit (message-menu S3).
 * The whole row takes the drag, so a short message is as easy to swipe as a long one and the finger
 * can start away from the screen's edge, where Android's Back gesture wins. Parts that take their own
 * horizontal drags (a voice note's slider) keep them. Null [onEdit]: the message stays put.
 */
@Composable
internal fun SwipeToEdit(onEdit: (() -> Unit)?, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val edit by rememberUpdatedState(onEdit)
    val offered = onEdit != null
    var shift by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableStateOf(false) }
    var settling by remember { mutableStateOf<Job?>(null) }
    fun settle() {
        armed = false
        settling?.cancel()
        settling = scope.launch { animate(shift, 0f) { value, _ -> shift = value } }
    }
    // Withdrawn halfway (a turn starts): the gesture is dropped without telling, so it goes back here.
    LaunchedEffect(offered) { if (!offered && shift != 0f) settle() }

    Box(
        Modifier.fillMaxWidth().then(
            if (!offered) Modifier else Modifier.pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { settling?.cancel() },
                    onDragEnd = {
                        val start = armed
                        settle()
                        if (start) edit?.invoke()
                    },
                    onDragCancel = { settle() },
                ) { change, amount ->
                    change.consume()
                    shift = (shift + amount).coerceIn(-DragLimit.toPx(), 0f)
                    val reached = shift <= -EditAt.toPx()
                    if (reached != armed) {
                        armed = reached
                        if (reached) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                    }
                }
            },
        ),
        contentAlignment = Alignment.CenterEnd,
    ) {
        if (shift < 0f) Pencil(armed) { (-shift / EditAt.toPx()).coerceIn(0f, 1f) }
        Box(Modifier.offset { IntOffset(shift.roundToInt(), 0) }) { content() }
    }
}

@Composable
private fun Pencil(armed: Boolean, progress: GraphicsLayerScope.() -> Float) {
    val colors = MaterialTheme.colorScheme
    val fill by animateColorAsState(if (armed) colors.primary else colors.surfaceContainerHighest, label = "pencil")
    val tint by animateColorAsState(if (armed) colors.onPrimary else colors.onSurfaceVariant, label = "pencil tint")
    Box(
        Modifier
            .graphicsLayer {
                val shown = progress()
                alpha = shown
                scaleX = 0.7f + 0.3f * shown
                scaleY = scaleX
            }
            .size(40.dp)
            .background(fill, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.Edit, contentDescription = null, Modifier.size(20.dp), tint = tint)
    }
}
