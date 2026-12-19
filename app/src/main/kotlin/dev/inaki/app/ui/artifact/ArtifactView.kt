package dev.inaki.app.ui.artifact

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.WebViewAssetLoader
import dev.inaki.app.R
import dev.inaki.app.ui.chat.Loaded
import dev.inaki.app.ui.chat.MediaShape
import dev.inaki.core.api.Attachment
import dev.inaki.core.artifacts.ArtifactResult
import dev.inaki.core.artifacts.ArtifactStore
import java.io.File

/** Where artifacts are unpacked (artifacts-iart): the app's cache, which the system may clear. */
fun artifactStore(context: Context): ArtifactStore = ArtifactStore(File(context.cacheDir, "artifacts"))

/**
 * The virtual https origin artifacts are served from: never `file://`. Every artifact shares it,
 * so with DOM storage on one artifact can read another's localStorage. Accepted: the agent writes
 * them all; a path prefix would not isolate storage, only a distinct origin per artifact would.
 */
internal const val ArtifactHost = WebViewAssetLoader.DEFAULT_DOMAIN
internal const val ArtifactStartUrl = "https://$ArtifactHost/index.html"

/**
 * An artifact's page in a WebView, its files served from [root] by a [WebViewAssetLoader].
 * Hardened as the plan says, the price of letting the page reach the network: no JavaScript
 * interface, no file or content access, no mixed content, and nothing of the app's (token,
 * cookies) inside. The view lives while this is composed: in the chat, while its message is on
 * screen; it is destroyed when it leaves.
 */
@Composable
internal fun ArtifactWebView(root: File, modifier: Modifier = Modifier) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var view by remember { mutableStateOf<WebView?>(null) }
    // Timers and media stop while the app is in the background.
    DisposableEffect(lifecycle, view) {
        val web = view ?: return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> web.onPause()
                Lifecycle.Event.ON_RESUME -> web.onResume()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    AndroidView(
        factory = { context -> artifactWebView(context, root).also { view = it } },
        onRelease = { it.destroy() },
        modifier = modifier,
    )
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
private fun artifactWebView(context: Context, root: File): WebView {
    val loader = WebViewAssetLoader.Builder()
        .setDomain(ArtifactHost)
        .addPathHandler("/", WebViewAssetLoader.InternalStoragePathHandler(context, root))
        .build()
    return WebView(context).apply {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setGeolocationEnabled(false)
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
        }
        webViewClient = ArtifactClient(loader)
        // A gesture that starts on the page is the page's: the chat list does not take it over
        // halfway (the list scrolls from outside the artifact; 1/4 of the screen at least is left).
        setOnTouchListener { v, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) v.parent?.requestDisallowInterceptTouchEvent(true)
            false
        }
        loadUrl(ArtifactStartUrl)
    }
}

/** Serves the artifact's files; a link out of it opens in the browser instead of replacing it. */
private class ArtifactClient(private val loader: WebViewAssetLoader) : WebViewClient() {
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
        loader.shouldInterceptRequest(request.url)

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url
        if (url.host == ArtifactHost || !request.isForMainFrame) return false
        if (request.hasGesture() && url.scheme in setOf("http", "https")) {
            runCatching {
                view.context.startActivity(
                    Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
        return true
    }
}

/**
 * An artifact in a chat bubble: as wide as there is room, up to 3/4 of the screen's height, with
 * a button to open it full screen. Fetched and unpacked by [open]; a package that cannot be shown
 * says so instead.
 */
@Composable
internal fun ArtifactAttachment(file: Attachment, open: suspend (Attachment) -> ArtifactResult?) {
    val state by produceState<Loaded<ArtifactResult>>(Loaded.Loading, file.fileId) {
        value = open(file)?.let { Loaded.Ready(it) } ?: Loaded.Failed
    }
    var fullscreen by rememberSaveable(file.fileId) { mutableStateOf(false) }
    val height = (LocalConfiguration.current.screenHeightDp * 3 / 4).dp
    val ready = ((state as? Loaded.Ready)?.value as? ArtifactResult.Ready)?.root
    Surface(
        Modifier.fillMaxWidth().height(height).testTag("artifact:${file.fileId}"),
        shape = MediaShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    file.name,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { fullscreen = true }, enabled = ready != null) {
                    Icon(FullscreenIcon, contentDescription = stringResource(R.string.artifact_fullscreen))
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f).clip(MediaShape).background(Color.White)) {
                // Full screen, the dialog has the page: one WebView alive for it, not two.
                ArtifactContent(state, file.name, show = { if (!fullscreen) ArtifactWebView(it, Modifier.fillMaxSize()) })
            }
        }
    }
    if (fullscreen && ready != null) ArtifactViewer(file.name, ready, onClose = { fullscreen = false })
}

/** The artifact [root] full screen over the chat; back or the close button leave it. */
@Composable
internal fun ArtifactViewer(title: String, root: File, onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        ArtifactScreen(title, Loaded.Ready(ArtifactResult.Ready(root)), onClose)
    }
}

/** A whole screen for an artifact: a bar with its name and a close button, the page under it. */
@Composable
internal fun ArtifactScreen(title: String, state: Loaded<ArtifactResult>, onClose: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.artifact_close))
                }
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
            }
            Box(Modifier.fillMaxWidth().weight(1f).background(Color.White).testTag("artifact:screen")) {
                ArtifactContent(state, title, show = { ArtifactWebView(it, Modifier.fillMaxSize()) })
            }
        }
    }
}

/** The page once it is unpacked; a spinner before, a message when it cannot be fetched or shown. */
@Composable
private fun ArtifactContent(state: Loaded<ArtifactResult>, name: String, show: @Composable (File) -> Unit) {
    when (state) {
        Loaded.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        Loaded.Failed -> ArtifactMessage(stringResource(R.string.chat_media_unavailable, name))
        is Loaded.Ready -> when (val result = state.value) {
            is ArtifactResult.Ready -> show(result.root)
            is ArtifactResult.Invalid -> ArtifactMessage(stringResource(R.string.artifact_invalid))
        }
    }
}

@Composable
private fun ArtifactMessage(text: String) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant).padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
    }
}

private val FullscreenIcon: ImageVector by lazy {
    ImageVector.Builder("Fullscreen", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            addPathNodes("M7,14H5v5h5v-2H7V14zM5,10h2V7h3V5H5V10zM17,17h-3v2h5v-5h-2V17zM14,5v2h3v3h2V5H14z"),
            fill = SolidColor(Color.Black),
        )
        .build()
}
