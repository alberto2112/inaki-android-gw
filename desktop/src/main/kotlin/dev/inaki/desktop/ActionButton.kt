package dev.inaki.desktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/** Says [text] when the pointer stays on what is in it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Tip(text: String, content: @Composable () -> Unit) = TooltipArea(
    tooltip = {
        Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.inverseSurface) {
            Text(text, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
        }
    },
    content = content,
)

/** A drawing that is pressed, and says what it does when the pointer stays on it. */
@Composable
internal fun ActionButton(icon: ImageVector, name: String, enabled: Boolean = true, onClick: () -> Unit) = Tip(name) {
    IconButton(onClick, enabled = enabled) { Icon(icon, contentDescription = name) }
}
