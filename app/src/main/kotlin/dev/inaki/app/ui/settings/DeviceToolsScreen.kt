package dev.inaki.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R
import dev.inaki.app.ui.player.MiniPlayerStrip

/** The permission rounds still to ask, and what the earlier rounds granted. */
private class PendingRequest(val steps: List<List<String>>, val granted: Set<String> = emptySet())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceToolsScreen(
    viewModel: DeviceToolsViewModel,
    onBack: () -> Unit,
    onOpenJournal: () -> Unit,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val locationNote by viewModel.locationNote.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf<PendingRequest?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val request = pending ?: return@rememberLauncherForActivityResult
        val granted = request.granted + result.filterValues { it }.keys
        val remaining = request.steps.drop(1)
        if (remaining.isEmpty()) {
            pending = null
            viewModel.resolved(granted)
        } else {
            pending = PendingRequest(remaining, granted)
        }
    }

    // Each permission round launches when it becomes the pending one; the result moves to the next.
    LaunchedEffect(pending) { pending?.let { launcher.launch(it.steps.first().toTypedArray()) } }

    Scaffold(
        topBar = { Column {
            TopAppBar(
                title = { Text(stringResource(R.string.device_tools_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = { TextButton(onClick = onOpenJournal) { Text(stringResource(R.string.device_tools_journal)) } },
            )
            MiniPlayerStrip()
        } },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.device_tools_phone_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ToolCard {
                ToolRow(
                    stringResource(R.string.device_tools_background),
                    stringResource(R.string.device_tools_background_detail),
                    settings.background,
                ) { on ->
                    val steps = viewModel.toggleBackground(on)
                    if (steps.isNotEmpty()) pending = PendingRequest(steps)
                }
                if (settings.background && state.locationUsed && locationNote) {
                    Text(
                        stringResource(R.string.device_tools_location_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun ToolCard(content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) { Column { content() } }
}

@Composable
internal fun ToolRow(
    title: String,
    detail: String,
    checked: Boolean,
    enabled: Boolean = true,
    indented: Boolean = false,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.38f)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(start = if (indented) 32.dp else 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
