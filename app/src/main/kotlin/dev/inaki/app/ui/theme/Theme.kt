package dev.inaki.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Mockup palette: persistent sessions use the light scheme. */
private val InakiLight = lightColorScheme(
    primary = Color(0xFF3B5BA9),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDAE2FF),
    onPrimaryContainer = Color(0xFF00174B),
    background = Color(0xFFFAF8FF),
    surface = Color(0xFFFAF8FF),
)

/** Ephemeral sessions use a dark scheme with an amber accent. */
private val InakiEphemeral = darkColorScheme(
    primary = Color(0xFFF2BF48),
    onPrimary = Color(0xFF17171C),
    background = Color(0xFF17171C),
    surface = Color(0xFF17171C),
)

@Composable
fun InakiTheme(ephemeral: Boolean = false, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (ephemeral) InakiEphemeral else InakiLight,
        content = content,
    )
}
