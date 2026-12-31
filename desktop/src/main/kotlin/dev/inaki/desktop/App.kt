package dev.inaki.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.inaki.desktop.linux.onLinux
import dev.inaki.desktop.resources.Res
import dev.inaki.desktop.resources.key_body
import dev.inaki.desktop.resources.key_body_linux
import dev.inaki.desktop.resources.key_retry
import dev.inaki.desktop.resources.key_title
import dev.inaki.desktop.resources.start_failed_body
import dev.inaki.desktop.resources.start_failed_title
import dev.inaki.desktop.secrets.SecretStoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private sealed interface Start {
    data object Opening : Start
    data class Ready(val graph: DesktopGraph) : Start
    data class NoKey(val reason: String?) : Start
    data class Failed(val reason: String) : Start
}

/** Opens the app's data with [open], off the main thread, and shows it in [window]; or says why it cannot. */
@Composable
fun App(window: MainWindow = remember { MainWindow() }, open: () -> DesktopGraph) {
    var attempt by remember { mutableIntStateOf(0) }
    var start by remember { mutableStateOf<Start>(Start.Opening) }
    LaunchedEffect(attempt) {
        start = try {
            Start.Ready(withContext(Dispatchers.IO) { open() })
        } catch (error: SecretStoreException) {
            Start.NoKey(error.message)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Start.Failed(error.toString())
        } catch (error: LinkageError) {
            // A native library that does not load.
            Start.Failed(error.toString())
        }
    }
    val retry: () -> Unit = {
        start = Start.Opening
        attempt += 1
    }
    when (val now = start) {
        // Usually an instant; it waits as long as a Keychain prompt is open.
        Start.Opening -> Unit
        is Start.Ready -> Home(now.graph, window)
        is Start.NoKey -> StartProblem(Res.string.key_title, if (onLinux) Res.string.key_body_linux else Res.string.key_body, now.reason, retry)
        is Start.Failed -> StartProblem(Res.string.start_failed_title, Res.string.start_failed_body, now.reason, retry)
    }
}

@Composable
private fun StartProblem(title: StringResource, body: StringResource, reason: String?, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(body), Modifier.widthIn(max = 440.dp), textAlign = TextAlign.Center)
        Button(onClick = onRetry) { Text(stringResource(Res.string.key_retry)) }
        reason?.let {
            SelectionContainer(Modifier.widthIn(max = 600.dp)) {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
