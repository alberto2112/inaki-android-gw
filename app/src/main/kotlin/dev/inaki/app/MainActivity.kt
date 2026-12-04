package dev.inaki.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.inaki.app.data.share.sharedContent
import dev.inaki.app.ui.InakiApp
import dev.inaki.app.ui.Loading
import dev.inaki.app.ui.share.SharedContent
import dev.inaki.app.ui.theme.InakiTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** What another app shared with this one (S12), until it is handed to a chat or dismissed. */
    private var share by mutableStateOf<SharedContent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Recreated (rotation): the share is read again unless it was already handled.
        if (savedInstanceState?.getBoolean(SHARE_HANDLED) != true) share = sharedContent(intent, contentResolver)
        val graph = (application as InakiApplication).graph
        // Live events only while the app is visible: there is no push in v1 (S14).
        lifecycleScope.launch {
            val loaded = graph.await()
            repeatOnLifecycle(Lifecycle.State.STARTED) { loaded.live.run() }
        }
        setContent {
            InakiTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val loaded by produceState<AppGraph?>(null) { value = graph.await() }
                    loaded?.let {
                        InakiApp(
                            graph = it,
                            share = share,
                            onShareHandled = { share = null },
                            onShareClosed = ::closeShare,
                        )
                    } ?: Loading()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sharedContent(intent, contentResolver)?.let { share = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(SHARE_HANDLED, share == null)
    }

    /** Giving up a share goes back to the app it came from. */
    private fun closeShare() {
        share = null
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) finish()
    }

    private companion object {
        const val SHARE_HANDLED = "share_handled"
    }
}
