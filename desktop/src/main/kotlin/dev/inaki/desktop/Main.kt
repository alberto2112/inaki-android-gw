package dev.inaki.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.rememberWindowState
import dev.nucleusframework.application.nucleusApplication
import dev.nucleusframework.window.material.MaterialDecoratedWindow
import dev.nucleusframework.window.material.MaterialTitleBar
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicReference
import kotlin.system.exitProcess

private const val APP_NAME = "Iñaki"

fun main(args: Array<String>) {
    // Set by the launcher of a packaged app. Nucleus' own `ExecutableRuntime.isDev()` also calls
    // "development" an app that did not come out of an installer.
    val packaged = System.getProperty("jpackage.app-version") != null
    val computer = ThisComputer(development = !packaged)
    val opened = AtomicReference<DesktopGraph>()
    // A second copy ends in here, showing the window of the first: only one opens the data.
    nucleusApplication(args = args, enableSingleInstance = packaged, exitProcessOnExit = false) {
        InakiTheme {
            MaterialDecoratedWindow(
                onCloseRequest = ::exitApplication,
                title = APP_NAME,
                state = rememberWindowState(width = 1100.dp, height = 760.dp),
            ) {
                MaterialTitleBar { Text(APP_NAME) }
                Surface(Modifier.fillMaxSize()) {
                    App { DesktopGraph.create(computer.dataDirectory, computer.cacheDirectory, computer.secrets, computer.name()).also(opened::set) }
                }
            }
        }
    }
    // The window is gone: what was being written ends, and then the process, whatever threads are left.
    runBlocking { opened.get()?.close() }
    exitProcess(0)
}
