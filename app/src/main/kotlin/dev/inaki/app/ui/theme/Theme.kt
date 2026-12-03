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
    onPrimary = Color(0xFF2A1E00),
    // Mockup "Efimera": the person's bubbles, the notice and the composer field.
    primaryContainer = Color(0xFF3A3A44),
    onPrimaryContainer = Color(0xFFE6E4EC),
    tertiaryContainer = Color(0xFF2A2418),
    onTertiaryContainer = Color(0xFFE6E4EC),
    background = Color(0xFF17171C),
    onBackground = Color(0xFFE6E4EC),
    surface = Color(0xFF17171C),
    onSurface = Color(0xFFE6E4EC),
    surfaceVariant = Color(0xFF26262D),
    onSurfaceVariant = Color(0xFFB9B8C4),
    errorContainer = Color(0xFF3A2020),
    onErrorContainer = Color(0xFFFFDAD6),
)

@Composable
fun InakiTheme(ephemeral: Boolean = false, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (ephemeral) InakiEphemeral else InakiLight,
        content = content,
    )
}
