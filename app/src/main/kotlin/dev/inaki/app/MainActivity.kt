package dev.inaki.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import dev.inaki.app.ui.InakiApp
import dev.inaki.app.ui.Loading
import dev.inaki.app.ui.theme.InakiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val graph = (application as InakiApplication).graph
        setContent {
            InakiTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val loaded by produceState<AppGraph?>(null) { value = graph.await() }
                    loaded?.let { InakiApp(it) } ?: Loading()
                }
            }
        }
    }
}
