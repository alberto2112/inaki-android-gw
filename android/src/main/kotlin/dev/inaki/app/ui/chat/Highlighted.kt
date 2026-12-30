package dev.inaki.app.ui.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val HighlightShape = RoundedCornerShape(18.dp)

/**
 * The message "Ir al mensaje" opened on: a primary-container background with a primary outline
 * while [on], fading out once it goes off. Only the [enabled] message is wrapped, so the other
 * bubbles keep their layout.
 */
@Composable
internal fun Highlighted(on: Boolean, enabled: Boolean, content: @Composable () -> Unit) {
    if (!enabled) return content()
    val scheme = MaterialTheme.colorScheme
    val fill by animateColorAsState(if (on) scheme.primaryContainer.copy(alpha = 0.55f) else Color.Transparent, tween(700), label = "highlight-fill")
    val line by animateColorAsState(if (on) scheme.primary else Color.Transparent, tween(700), label = "highlight-line")
    Box(Modifier.fillMaxWidth().clip(HighlightShape).background(fill).border(1.5.dp, line, HighlightShape).padding(6.dp)) {
        content()
    }
}
