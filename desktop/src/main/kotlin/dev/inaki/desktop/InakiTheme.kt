package dev.inaki.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** The light palette of the Android app. */
private val InakiLight = lightColorScheme(
    primary = Color(0xFF3B5BA9),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDAE2FF),
    onPrimaryContainer = Color(0xFF00174B),
    background = Color(0xFFFAF8FF),
    surface = Color(0xFFFAF8FF),
)

@Composable
fun InakiTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = InakiLight, content = content)
