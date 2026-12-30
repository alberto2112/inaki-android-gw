package dev.inaki.desktop.artifacts

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import dev.nucleusframework.webview.request.RequestInterceptor
import dev.nucleusframework.webview.request.WebRequest
import dev.nucleusframework.webview.request.WebRequestInterceptResult
import dev.nucleusframework.webview.web.NativeWebView
import dev.nucleusframework.webview.web.WebView
import dev.nucleusframework.webview.web.WebViewNavigator
import dev.nucleusframework.webview.web.rememberWebViewNavigator
import dev.nucleusframework.webview.web.rememberWebViewState
import kotlinx.coroutines.delay

/** The system's view of a web page. */
internal fun interface WebPage {
    /** The page at [url]; [mayGo] is asked before it goes to another address, on any thread. */
    @Composable
    fun Show(url: String, mayGo: (String) -> Boolean, modifier: Modifier)
}

internal val LocalWebPage = staticCompositionLocalOf<WebPage> { SystemWebPage }

/** Only asked about the page itself, not about the frames in it. Nothing the page says reaches the app. */
private object SystemWebPage : WebPage {
    @Composable
    override fun Show(url: String, mayGo: (String) -> Boolean, modifier: Modifier) {
        // Rather an empty panel than a page that can listen to the person.
        val guarded = remember { runCatching(PageGuard::install).onFailure { it.printStackTrace() }.isSuccess }
        if (!guarded) return Box(modifier)
        val ask by rememberUpdatedState(mayGo)
        val interceptor = remember {
            object : RequestInterceptor {
                override fun onInterceptUrlRequest(request: WebRequest, navigator: WebViewNavigator) =
                    if (ask(request.url)) WebRequestInterceptResult.Allow else WebRequestInterceptResult.Reject
            }
        }
        var view by remember { mutableStateOf<NativeWebView?>(null) }
        WebView(rememberWebViewState(url), modifier, rememberWebViewNavigator(requestInterceptor = interceptor), onCreated = { view = it })
        // The view keeps what a page says to the app, which nobody here listens to: thrown away, it cannot pile up.
        LaunchedEffect(view) {
            while (true) {
                view?.drainIpcMessages()
                delay(100)
            }
        }
    }
}
