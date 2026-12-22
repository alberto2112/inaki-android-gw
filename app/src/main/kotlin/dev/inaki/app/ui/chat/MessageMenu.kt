package dev.inaki.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import dev.inaki.app.R

/** One entry of a message's menu. */
internal class MessageAction(
    val label: String,
    val icon: ImageVector,
    /** Has a gesture of its own, so a screen reader gets it without opening the menu too. */
    val shortcut: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * A message that opens a menu of [actions] when it is held (message-menu S2). The menu floats over
 * the conversation, so nothing moves; under a [MessageMenuHost] everything but the message dims.
 * [content] gets what opens the menu, for the parts that handle their own touches (a photo); null
 * when there is nothing to offer.
 */
@Composable
internal fun MessageMenu(
    actions: List<MessageAction>,
    /** The message's outline, left lit while the rest dims. */
    shape: Shape,
    modifier: Modifier = Modifier,
    /** How far the lit part reaches around the message: room for a text without a bubble. */
    litMargin: Dp = 0.dp,
    content: @Composable (openMenu: (() -> Unit)?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val label = stringResource(R.string.chat_message_options)
    val enabled = actions.isNotEmpty()
    LaunchedEffect(enabled) { if (!enabled) open = false }

    val spotlight = LocalMenuSpotlight.current
    var place by remember { mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy()) }
    if (open && spotlight != null) {
        DisposableEffect(spotlight, place) {
            spotlight.show(place, shape, litMargin)
            onDispose { }
        }
        DisposableEffect(spotlight) { onDispose { spotlight.hide() } }
    }

    // It gives a little under the finger while the hold counts; the delay keeps a scroll from showing it.
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, tween(200, delayMillis = if (pressed) 120 else 0), label = "hold")
    Box(modifier.onGloballyPositioned { place = it }) {
        Box(
            if (!enabled) Modifier else Modifier
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .semantics(mergeDescendants = true) {
                    onLongClick(label) { open = true; true }
                    customActions = actions.filter { it.shortcut }
                        .map { CustomAccessibilityAction(it.label) { it.onClick(); true } }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = {
                            pressed = true
                            tryAwaitRelease()
                            pressed = false
                        },
                        onLongPress = {
                            pressed = false
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            open = true
                        },
                    )
                },
        ) { content(if (enabled) ({ open = true }) else null) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, offset = DpOffset(0.dp, 8.dp)) {
            actions.forEach { action ->
                DropdownMenuItem(
                    text = { Text(action.label) },
                    leadingIcon = { Icon(action.icon, contentDescription = null) },
                    onClick = {
                        open = false
                        action.onClick()
                    },
                )
            }
        }
    }
}

/** Which message has its menu open, so the screen can dim around it. */
internal class MenuSpotlight {
    var place by mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy())
        private set
    var shape by mutableStateOf<Shape?>(null)
        private set
    var margin by mutableStateOf(0.dp)
        private set
    var lit by mutableStateOf(false)
        private set

    fun show(place: LayoutCoordinates?, shape: Shape, margin: Dp) {
        this.place = place
        this.shape = shape
        this.margin = margin
        lit = true
    }

    fun hide() {
        lit = false
    }
}

internal val LocalMenuSpotlight = staticCompositionLocalOf<MenuSpotlight?> { null }

/** Wraps a whole chat screen: it dims while a [MessageMenu] is open, except for that message. */
@Composable
internal fun MessageMenuHost(content: @Composable () -> Unit) {
    val spotlight = remember { MenuSpotlight() }
    val dim = remember { Animatable(0f) }
    LaunchedEffect(spotlight.lit) { dim.animateTo(if (spotlight.lit) 0.32f else 0f, tween(150)) }
    val scrim = MaterialTheme.colorScheme.scrim
    var host by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box(
        Modifier.onGloballyPositioned { host = it }.drawWithContent {
            drawContent()
            if (dim.value == 0f) return@drawWithContent
            val hole = Path()
            val within = host?.takeIf { it.isAttached }
            val message = spotlight.place?.takeIf { it.isAttached }
            if (within != null && message != null) {
                val bounds: Rect = within.localBoundingBoxOf(message, clipBounds = true).inflate(spotlight.margin.toPx())
                val outline: Outline? = spotlight.shape?.createOutline(bounds.size, layoutDirection, this)
                if (outline != null) hole.addOutline(outline)
                hole.translate(bounds.topLeft)
            }
            clipPath(hole, ClipOp.Difference) { drawRect(scrim, alpha = dim.value) }
        },
    ) {
        CompositionLocalProvider(LocalMenuSpotlight provides spotlight, content = content)
    }
}

/** A message's text on its own, to select a part of it: in the chat, holding it opens the menu. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SelectTextSheet(onDismiss: () -> Unit, text: @Composable () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.chat_select_text), style = MaterialTheme.typography.titleMedium)
            SelectionContainer(Modifier.fillMaxWidth().testTag("select-text")) { text() }
        }
    }
}

/** Material's "text_fields" glyph (Apache 2.0); the icon set the app ships does not include it. */
internal val SelectTextIcon: ImageVector by lazy {
    ImageVector.Builder("SelectText", 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes("M2.5,4v3h5v12h3L10.5,7h5L15.5,4h-13zM21.5,9h-9v3h3v7h3v-7h3L21.5,9z"), fill = SolidColor(Color.Black))
        .build()
}

/** Material's "notes" glyph (Apache 2.0): text with nothing but its lines. */
internal val PlainTextIcon: ImageVector by lazy {
    ImageVector.Builder("PlainText", 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes("M3,18h12v-2H3v2zM3,6v2h18V6H3zM3,13h18v-2H3v2z"), fill = SolidColor(Color.Black))
        .build()
}
