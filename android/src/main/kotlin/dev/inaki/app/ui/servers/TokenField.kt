package dev.inaki.app.ui.servers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.inaki.app.R

/**
 * The registration token in two blocks with the dash already there. It is ONE text field under the
 * drawing, so pasting, deleting across the dash, the arrows and a screen reader work as in any other.
 */
@Composable
fun TokenField(token: String, onChange: (String) -> Unit, label: String, enabled: Boolean, onDone: () -> Unit, modifier: Modifier = Modifier) {
    var selection by remember { mutableStateOf(TextRange(token.length)) }
    var focused by remember { mutableStateOf(false) }
    val from = selection.min.coerceAtMost(token.length)
    val to = selection.max.coerceAtMost(token.length)
    val colors = MaterialTheme.colorScheme
    val slots = remember { arrayOfNulls<Rect>(TokenInput.LENGTH) }

    // The field is invisible: its cursor, its selection and their handles would show out of place.
    CompositionLocalProvider(LocalTextSelectionColors provides TextSelectionColors(Color.Transparent, Color.Transparent)) {
        BasicTextField(
            value = TextFieldValue(token, TextRange(from, to)),
            onValueChange = { next ->
                if (next.text == token) {
                    selection = next.selection
                } else {
                    val text = TokenInput.edited(token, from, to, next.text)
                    val cursor = if (text == next.text) TokenInput.clean(text.take(next.selection.end)).length else TokenInput.LENGTH
                    selection = TextRange(cursor)
                    onChange(text)
                }
            },
            enabled = enabled,
            singleLine = true,
            cursorBrush = SolidColor(Color.Transparent),
            keyboardOptions = KeyboardOptions(
                // A code, not prose: no autocorrect or suggestions rewriting it.
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            modifier = modifier
                .fillMaxWidth()
                .semantics { contentDescription = label }
                .onFocusChanged {
                    // The token may have come from elsewhere, as from a QR: writing goes on after it.
                    if (it.isFocused && !focused) selection = TextRange(token.length)
                    focused = it.isFocused
                }
                // The field has its own idea of where a tap falls. This comes after it and only looks.
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                        var up: PointerInputChange
                        do up = awaitPointerEvent(PointerEventPass.Final).changes.first() while (up.pressed)
                        val tap = up.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis &&
                            (up.position - down.position).getDistance() < viewConfiguration.touchSlop
                        val slot = slots.indexOfLast { it != null && it.left <= up.position.x }
                        if (tap) selection = TextRange(slot.coerceAtLeast(0))
                    }
                },
            decorationBox = { field ->
                var origin by remember { mutableStateOf<LayoutCoordinates?>(null) }
                Box(Modifier.onGloballyPositioned { origin = it }) {
                    Box(Modifier.matchParentSize().alpha(0f)) { field() }
                    Row(Modifier.clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically) {
                        for (block in 0 until TokenInput.LENGTH step TokenInput.BLOCK) {
                            if (block > 0) Text("–", Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.headlineSmall, color = colors.onSurfaceVariant)
                            Row(
                                Modifier.weight(1f).height(56.dp)
                                    .background(colors.surface, MaterialTheme.shapes.small)
                                    .border(1.dp, if (focused) colors.primary else colors.outline, MaterialTheme.shapes.small)
                                    .padding(6.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                for (slot in block until block + TokenInput.BLOCK) {
                                    val here = focused && if (from == to) slot == from.coerceAtMost(TokenInput.LENGTH - 1) else slot in from until to
                                    Box(
                                        Modifier.weight(1f).fillMaxHeight()
                                            .onGloballyPositioned { at -> slots[slot] = origin?.takeIf { it.isAttached }?.localBoundingBoxOf(at) }
                                            .background(if (here) colors.primaryContainer else Color.Transparent, MaterialTheme.shapes.extraSmall),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        val written = token.getOrNull(slot)
                                        Text(
                                            (written ?: 'A' + slot).toString(),
                                            style = MaterialTheme.typography.titleLarge,
                                            fontFamily = FontFamily.Monospace,
                                            color = when {
                                                written == null -> colors.onSurfaceVariant.copy(alpha = 0.4f)
                                                here -> colors.onPrimaryContainer
                                                else -> colors.onSurface
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
        )
    }
}

/** The block of the form where the token is written, with what there is to know about it. */
@Composable
fun TokenSection(state: ServerFormState, onCode: (String) -> Unit, onDone: () -> Unit, more: @Composable () -> Unit = {}) {
    val label = stringResource(R.string.form_code)
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f), MaterialTheme.shapes.medium).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        TokenField(state.token, onCode, label, enabled = !state.busy, onDone = onDone)
        val status = state.tokenStatus
        Text(
            when (status) {
                TokenStatus.EMPTY -> stringResource(R.string.token_help)
                TokenStatus.PARTIAL -> stringResource(R.string.token_partial, state.token.length, TokenInput.LENGTH)
                TokenStatus.COMPLETE -> stringResource(R.string.token_complete)
                TokenStatus.NEVER_ONE_OR_NINE -> stringResource(R.string.token_one_or_nine)
                TokenStatus.QR -> stringResource(R.string.token_qr)
                TokenStatus.QR_WITHOUT_ADDRESS -> stringResource(R.string.token_qr_no_address)
            },
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodySmall,
            color = when (status) {
                TokenStatus.NEVER_ONE_OR_NINE -> MaterialTheme.colorScheme.error
                TokenStatus.COMPLETE, TokenStatus.QR -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        more()
    }
}

/** Two fields side by side where there is room, and one under the other where there is not. */
@Composable
fun AddressAndPort(address: @Composable (Modifier) -> Unit, port: @Composable (Modifier) -> Unit) =
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 440.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                address(Modifier.weight(1f))
                port(Modifier.width(184.dp))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                address(Modifier.fillMaxWidth())
                port(Modifier.fillMaxWidth())
            }
        }
    }
