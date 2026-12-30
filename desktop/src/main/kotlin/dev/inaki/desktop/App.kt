package dev.inaki.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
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
import dev.inaki.desktop.resources.Res
import dev.inaki.desktop.resources.key_body
import dev.inaki.desktop.resources.key_retry
import dev.inaki.desktop.resources.key_title
import dev.inaki.desktop.secrets.SecretStoreException
import dev.inaki.desktop.servers.Servers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

private sealed interface Start {
    data object Opening : Start
    data class Ready(val graph: DesktopGraph) : Start
    data class NoKey(val reason: String?) : Start
}

/** Opens the app's data with [open], off the main thread, and shows it; or says why it cannot. */
@Composable
fun App(open: () -> DesktopGraph) {
    var attempt by remember { mutableIntStateOf(0) }
    var start by remember { mutableStateOf<Start>(Start.Opening) }
    LaunchedEffect(attempt) {
        start = try {
            Start.Ready(withContext(Dispatchers.IO) { open() })
        } catch (error: SecretStoreException) {
            Start.NoKey(error.message)
        }
    }
    when (val now = start) {
        // Usually an instant; it waits as long as a Keychain prompt is open.
        Start.Opening -> Unit
        is Start.Ready -> Servers(now.graph)
        is Start.NoKey -> KeyNeeded(now.reason) {
            start = Start.Opening
            attempt++
        }
    }
}

@Composable
private fun KeyNeeded(reason: String?, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(Res.string.key_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(Res.string.key_body), Modifier.widthIn(max = 440.dp), textAlign = TextAlign.Center)
        Button(onClick = onRetry) { Text(stringResource(Res.string.key_retry)) }
        reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
