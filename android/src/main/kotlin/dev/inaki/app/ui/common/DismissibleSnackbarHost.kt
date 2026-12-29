package dev.inaki.app.ui.common

import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import kotlinx.coroutines.withTimeoutOrNull

/** How long a message with an action stays on screen before it goes away by itself. */
const val SNACKBAR_ACTION_TIMEOUT_MS = 5_000L

/**
 * A snackbar host whose messages can be swiped away to either side, so a message never stays
 * over the content the person wants to read.
 */
@Composable
fun DismissibleSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(state, modifier) { data ->
        key(data) {
            SwipeToDismissBox(
                state = rememberSwipeToDismissBoxState(),
                backgroundContent = {},
                onDismiss = { data.dismiss() },
            ) { Snackbar(data) }
        }
    }
}

/**
 * Shows a message with an action that goes away after [SNACKBAR_ACTION_TIMEOUT_MS] (a plain
 * action snackbar would stay until tapped). Returns null when it timed out.
 */
suspend fun SnackbarHostState.showTimed(message: String, actionLabel: String?): SnackbarResult? =
    withTimeoutOrNull(SNACKBAR_ACTION_TIMEOUT_MS) {
        showSnackbar(message, actionLabel = actionLabel, duration = SnackbarDuration.Indefinite)
    }
