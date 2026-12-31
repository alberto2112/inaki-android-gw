package dev.inaki.desktop.artifacts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.artifact.ArtifactVersion
import dev.inaki.core.api.Attachment
import dev.inaki.core.artifacts.ArtifactResult
import dev.inaki.desktop.chat.CloseIcon
import dev.inaki.desktop.chat.ReloadIcon
import dev.inaki.desktop.chat.RetryAfterCut
import dev.inaki.desktop.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jetbrains.compose.resources.stringResource
import java.io.IOException

private sealed interface Shown {
    data object Loading : Shown

    /** Its file cannot be fetched now. */
    data object Missing : Shown

    /** It is not an artifact that can be shown. */
    data object Invalid : Shown

    class Ready(val server: ArtifactServer) : Shown
}

/**
 * The artifact [file], with its page alive while this is on screen. [version] says a later one
 * replaced it, and [onLatest] goes to that one. [open] fetches and unpacks it.
 */
@Composable
internal fun ArtifactPanel(
    file: Attachment,
    version: ArtifactVersion?,
    port: Int,
    open: suspend (Attachment) -> ArtifactResult?,
    online: Boolean,
    onLatest: () -> Unit,
    onClose: () -> Unit,
) {
    var attempt by remember(file.fileId) { mutableStateOf(0) }
    var reloads by remember(file.fileId) { mutableStateOf(0) }
    val shown by produceState<Shown>(Shown.Loading, file.fileId, attempt) {
        value = Shown.Loading
        var server: ArtifactServer? = null
        try {
            value = when (val result = open(file)) {
                null -> Shown.Missing
                is ArtifactResult.Invalid -> Shown.Invalid
                is ArtifactResult.Ready -> withContext(Dispatchers.IO) { ArtifactServer(result.root, port).also { server = it } }.let(Shown::Ready)
            }
            awaitCancellation()
        } catch (_: IOException) {
            value = Shown.Missing
        } finally {
            // At once: the next version is served at the same address.
            server?.close()
        }
    }
    RetryAfterCut(online, missing = shown == Shown.Missing, file.fileId to attempt) { attempt += 1 }

    Surface(Modifier.fillMaxSize()) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    artifactTitle(file, version),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                IconButton(onClick = { reloads += 1 }, enabled = shown is Shown.Ready) {
                    Icon(ReloadIcon, contentDescription = stringResource(Res.string.artifact_reload))
                }
                IconButton(onClick = onClose) { Icon(CloseIcon, contentDescription = stringResource(Res.string.artifact_close)) }
            }
            if (version != null) {
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(replacedBy(version), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onLatest) {
                        Text(version.latestNumber?.let { stringResource(Res.string.artifact_go_to, it) } ?: stringResource(Res.string.artifact_go_to_latest))
                    }
                }
            }
            HorizontalDivider()
            when (val now = shown) {
                Shown.Loading -> Middle { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
                Shown.Missing -> Middle {
                    Trouble(stringResource(Res.string.file_unavailable, file.name))
                    TextButton(onClick = { attempt += 1 }) { Text(stringResource(Res.string.chat_retry)) }
                }
                Shown.Invalid -> Middle { Trouble(stringResource(Res.string.artifact_invalid)) }
                is Shown.Ready -> {
                    if (!now.server.atItsAddress) Aside(stringResource(Res.string.artifact_address_taken))
                    key(now.server, reloads) { Page(now.server) }
                }
            }
        }
    }
}

/** Pixels to one side, more than any window has. */
private const val ASIDE = 20_000

/** The page, and under it the address outside it wants to go to, if the person agrees. */
@Composable
private fun Page(server: ArtifactServer) {
    var wanted by remember { mutableStateOf<WebAddress?>(null) }
    val browser = LocalUriHandler.current
    val layer = LocalPageLayer.current
    val aside = LocalDialogs.current.any && layer.isOver
    // Someone may have clicked on it since the dialog was asked for: it is the dialog that is written in.
    LaunchedEffect(aside) { if (aside) layer.takeKeyboard() }
    Column(Modifier.fillMaxSize()) {
        LocalWebPage.current.Show(
            server.start,
            mayGo = { url ->
                staysIn(server.origin, url).also { stays -> if (!stays) webAddress(url)?.let { wanted = it } }
            },
            // Out of the window, and not out of the screen: it goes on as it was, and with its size.
            Modifier.weight(1f).fillMaxWidth().background(Color.White).offset { if (aside) IntOffset(ASIDE, 0) else IntOffset.Zero },
        )
        wanted?.let { web ->
            HorizontalDivider()
            // The view does not tell a click from a script: it is the person who opens the browser.
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(start = 16.dp, top = 8.dp, end = 4.dp)) {
                Text(stringResource(Res.string.artifact_link_ask), style = MaterialTheme.typography.bodySmall)
                // Its site apart and whole: a long address could hide it.
                Text(web.host, Modifier.padding(end = 12.dp), style = MaterialTheme.typography.titleSmall)
                Text(web.address, Modifier.padding(end = 12.dp), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(Modifier.align(Alignment.End)) {
                    TextButton(onClick = { wanted = null }) { Text(stringResource(Res.string.artifact_link_not_now)) }
                    TextButton(onClick = {
                        wanted = null
                        runCatching { browser.openUri(web.address) }
                    }) { Text(stringResource(Res.string.artifact_link_open)) }
                }
            }
        }
    }
}

/** Whether [url] is still the page served at [origin], or something it made itself. */
internal fun staysIn(origin: String, url: String): Boolean =
    url == origin || url.startsWith("$origin/") || url.startsWith("blob:$origin/") || url == "about:blank" || url == "about:srcdoc"

/** An address of the web, written in the one way every program reads the same, and the site it leads to. */
internal data class WebAddress(val host: String, val address: String)

/** [url] as an address the browser can open, or null when it is not of the web. */
internal fun webAddress(url: String): WebAddress? {
    val web = url.toHttpUrlOrNull() ?: return null
    val port = if (web.port == HttpUrl.defaultPort(web.scheme)) "" else ":${web.port}"
    return WebAddress(web.host + port, web.toUri().toString())
}

/** Its name, and its place among its versions when a later one replaced it. */
@Composable
internal fun artifactTitle(file: Attachment, version: ArtifactVersion?): String =
    version?.number?.let { stringResource(Res.string.artifact_version_title, file.name, it) } ?: file.name

@Composable
internal fun replacedBy(version: ArtifactVersion): String =
    version.latestNumber?.let { stringResource(Res.string.artifact_replaced_by, it) } ?: stringResource(Res.string.artifact_replaced)

/** Something to know about the page, over it. */
@Composable
private fun Aside(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 16.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun Middle(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) { content() }
    }
}

@Composable
internal fun Trouble(text: String) {
    Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
}
