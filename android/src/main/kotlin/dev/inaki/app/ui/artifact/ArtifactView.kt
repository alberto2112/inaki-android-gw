package dev.inaki.app.ui.artifact

import androidx.compose.ui.platform.LocalWindowInfo
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

/** Where artifacts are unpacked (artifacts-iart): the app's cache, which the system may clear. */
fun artifactStore(context: Context): ArtifactStore = ArtifactStore(File(context.cacheDir, "artifacts"))

/**
 * The virtual https origin artifacts are served from: never `file://`. Every artifact shares it,
 * so with DOM storage on one artifact can read another's localStorage. Accepted: the agent writes
 * them all; a path prefix would not isolate storage, only a distinct origin per artifact would.
 */
internal const val ArtifactHost = WebViewAssetLoader.DEFAULT_DOMAIN
internal const val ArtifactStartUrl = "https://$ArtifactHost/index.html"

/** The height of the chat list's visible area, keyboard closed; unspecified outside a chat. */
internal val LocalChatViewport = staticCompositionLocalOf { Dp.Unspecified }

/**
 * The chat's message area: a box that tells the artifacts in it how tall the visible list is. The
 * tallest height seen (per orientation) counts, so the keyboard opening does not resize them.
 */
@Composable
internal fun ChatViewportBox(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val density = LocalDensity.current
    val orientation = LocalConfiguration.current.orientation
    var tallest by remember(orientation) { mutableStateOf(Dp.Unspecified) }
    Box(
        modifier.onSizeChanged { size ->
            val height = with(density) { size.height.toDp() }
            if (tallest == Dp.Unspecified || height > tallest) tallest = height
        },
    ) {
        CompositionLocalProvider(LocalChatViewport provides tallest) { content() }
    }
}

/** An inline artifact's height: 2/3 of the chat's visible area; half the screen when that is unknown. */
internal fun artifactInlineHeight(viewport: Dp, screenHeight: Dp): Dp =
    if (viewport == Dp.Unspecified || viewport <= 0.dp) screenHeight / 2 else viewport * 2f / 3f

/**
 * How much of a finger's move ([dx], [dy], in pixels, down positive) goes on to scroll the chat: all
 * of [dy] when the move is vertical and the page cannot scroll that way any more; none otherwise.
 */
internal fun chainedDelta(dx: Float, dy: Float, pageCanScroll: (direction: Int) -> Boolean): Float {
    if (dy == 0f || abs(dx) > abs(dy)) return 0f
    // A finger moving up scrolls the page down (+1), and the other way round.
    val direction = if (dy < 0f) 1 else -1
    return if (pageCanScroll(direction)) 0f else dy
}

/**
 * An artifact's page in a WebView, its files served from [root] by a [WebViewAssetLoader].
 * Hardened as the plan says, the price of letting the page reach the network: no JavaScript
 * interface, no file or content access, no mixed content, and nothing of the app's (token,
 * cookies) inside. The view lives while this is composed: in the chat, while its message is on
 * screen; it is destroyed when it leaves.
 *
 * A drag on the page scrolls the page; where the page can scroll no further that way, it goes on
 * to the list around it (the chat), fling included.
 */
@Composable
// EdgeChainer never consumes the touch (it returns false), so the WebView still performs its own clicks.
@SuppressLint("ClickableViewAccessibility")
internal fun ArtifactWebView(root: File, modifier: Modifier = Modifier) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val dispatcher = remember { NestedScrollDispatcher() }
    val scope = rememberCoroutineScope()
    // Plain holder, not state: the view is made during layout, where state writes do not belong.
    val observer = remember { arrayOfNulls<LifecycleEventObserver>(1) }
    AndroidView(
        factory = { context ->
            artifactWebView(context, root).also { web ->
                web.setOnTouchListener(EdgeChainer(context, dispatcher, scope))
                // Timers and media stop while the app is in the background.
                observer[0] = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_PAUSE -> web.onPause()
                        Lifecycle.Event.ON_RESUME -> web.onResume()
                        else -> Unit
                    }
                }.also(lifecycle::addObserver)
            }
        },
        onRelease = { web ->
            observer[0]?.let(lifecycle::removeObserver)
            observer[0] = null
            web.destroy()
        },
        modifier = modifier.nestedScroll(NoConnection, dispatcher),
    )
}

private object NoConnection : NestedScrollConnection

/**
 * Owns a gesture that starts on the page (the list does not take it over), and hands the chat the
 * part of it the page cannot use: [chainedDelta] past the touch slop, and the fling at the end.
 * Screen coordinates: the page moves with the list it scrolls.
 */
private class EdgeChainer(
    context: Context,
    private val dispatcher: NestedScrollDispatcher,
    private val scope: CoroutineScope,
) : View.OnTouchListener {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var lastX = 0f
    private var lastY = 0f
    private var travelled = 0f
    private var chained = false
    private var tracker: VelocityTracker? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                v.parent?.requestDisallowInterceptTouchEvent(true)
                lastX = event.rawX
                lastY = event.rawY
                travelled = 0f
                chained = false
                tracker?.recycle()
                tracker = VelocityTracker.obtain()
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - lastX
                val dy = event.rawY - lastY
                lastX = event.rawX
                lastY = event.rawY
                travelled += abs(dy)
                if (travelled > slop) {
                    val delta = chainedDelta(dx, dy) { v.canScrollVertically(it) }
                    if (delta != 0f) {
                        chained = true
                        dispatcher.dispatchPostScroll(Offset.Zero, Offset(0f, delta), NestedScrollSource.UserInput)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                track(event)
                val velocity = tracker?.let {
                    it.computeCurrentVelocity(1000)
                    it.yVelocity
                } ?: 0f
                if (chained && velocity != 0f) {
                    scope.launch { dispatcher.dispatchPostFling(Velocity.Zero, Velocity(0f, velocity)) }
                }
                release()
                return false
            }
            MotionEvent.ACTION_CANCEL -> {
                release()
                return false
            }
        }
        track(event)
        return false
    }

    /** The velocity on screen, as the moves were counted. */
    private fun track(event: MotionEvent) {
        val tracker = tracker ?: return
        val onScreen = MotionEvent.obtain(event).apply { setLocation(event.rawX, event.rawY) }
        tracker.addMovement(onScreen)
        onScreen.recycle()
    }

    private fun release() {
        tracker?.recycle()
        tracker = null
        chained = false
    }
}

@SuppressLint("SetJavaScriptEnabled")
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
 * An artifact in a chat bubble. The newest version of it is its page; one a later message replaced
 * ([version]) is a stub that leads there with [onGoTo], and unfolds into its own page on demand.
 */
@Composable
internal fun ArtifactAttachment(
    file: Attachment,
    open: suspend (Attachment) -> ArtifactResult?,
    version: ArtifactVersion? = null,
    onGoTo: (Long) -> Unit = {},
) {
    if (version == null) return ArtifactCard(file, open)
    var unfolded by rememberSaveable(file.fileId) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("artifact-stub:${file.fileId}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(Modifier.fillMaxWidth(), shape = MediaShape, color = MaterialTheme.colorScheme.surfaceVariant) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    Text(
                        version.number?.let { stringResource(R.string.artifact_version_title, file.name, it) } ?: file.name,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                    Text(
                        version.latestNumber?.let { stringResource(R.string.artifact_replaced_by, it) }
                            ?: stringResource(R.string.artifact_replaced),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                version.latestId?.let { id ->
                    TextButton(onClick = { onGoTo(id) }) {
                        Text(
                            version.latestNumber?.let { stringResource(R.string.artifact_go_to, it) }
                                ?: stringResource(R.string.artifact_go_to_latest),
                        )
                    }
                }
                IconButton(onClick = { unfolded = !unfolded }) {
                    Icon(
                        if (unfolded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = stringResource(if (unfolded) R.string.artifact_hide_version else R.string.artifact_show_version),
                    )
                }
            }
        }
        if (unfolded) ArtifactCard(file, open)
    }
}

/**
 * An artifact's page in a bubble: as wide as there is room, 2/3 of the chat's visible height, with
 * buttons to reload it and to open it full screen in its own screen. Fetched and unpacked by
 * [open]; a package that cannot be shown says so instead.
 */
@Composable
private fun ArtifactCard(file: Attachment, open: suspend (Attachment) -> ArtifactResult?) {
    val state by produceState<Loaded<ArtifactResult>>(Loaded.Loading, file.fileId) {
        value = open(file)?.let { Loaded.Ready(it) } ?: Loaded.Failed
    }
    val context = LocalContext.current
    val height = artifactInlineHeight(LocalChatViewport.current, with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() })
    val ready = ((state as? Loaded.Ready)?.value as? ArtifactResult.Ready)?.root
    var reloads by remember { mutableIntStateOf(0) }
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
                ReloadButton(enabled = ready != null, onClick = { reloads++ })
                IconButton(
                    onClick = { ready?.let { context.startActivity(ArtifactViewerActivity.intent(context, it, file.name)) } },
                    enabled = ready != null,
                ) {
                    Icon(FullscreenIcon, contentDescription = stringResource(R.string.artifact_fullscreen))
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f).clip(MediaShape).background(Color.White)) {
                ArtifactContent(state, file.name, reloads)
            }
        }
    }
}

/** A whole screen for an artifact: a bar with its name and a close button, the page under it. */
@Composable
internal fun ArtifactScreen(title: String, state: Loaded<ArtifactResult>, onClose: () -> Unit) {
    var reloads by remember { mutableIntStateOf(0) }
    val ready = (state as? Loaded.Ready)?.value is ArtifactResult.Ready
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
                ReloadButton(enabled = ready, onClick = { reloads++ })
            }
            Box(Modifier.fillMaxWidth().weight(1f).background(Color.White).testTag("artifact:screen")) {
                ArtifactContent(state, title, reloads)
            }
        }
    }
}

/**
 * The page once it is unpacked; a spinner before, a message when it cannot be fetched or shown. A
 * new [reloads] count builds the page again from its first file, as if it were just opened.
 */
@Composable
private fun ArtifactContent(state: Loaded<ArtifactResult>, name: String, reloads: Int) {
    when (state) {
        Loaded.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        Loaded.Failed -> ArtifactMessage(stringResource(R.string.chat_media_unavailable, name))
        is Loaded.Ready -> when (val result = state.value) {
            is ArtifactResult.Ready -> key(reloads) { ArtifactWebView(result.root, Modifier.fillMaxSize()) }
            is ArtifactResult.Invalid -> ArtifactMessage(stringResource(R.string.artifact_invalid))
        }
    }
}

/** Builds the page again: whatever the page kept in memory is gone, what it saved in storage stays. */
@Composable
private fun ReloadButton(enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag("artifact:reload")) {
        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.artifact_reload))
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
