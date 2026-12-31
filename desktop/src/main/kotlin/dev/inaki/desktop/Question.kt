package dev.inaki.desktop

import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import dev.inaki.desktop.artifacts.PageStepsAside

/** An [AlertDialog] that no page hides: the ones of the app are all this one. */
@Composable
internal fun Question(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
) {
    PageStepsAside()
    AlertDialog(onDismissRequest, confirmButton, dismissButton = dismissButton, title = title, text = text)
}
