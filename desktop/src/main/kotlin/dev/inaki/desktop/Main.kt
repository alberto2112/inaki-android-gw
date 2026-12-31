package dev.inaki.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.inaki.desktop.audio.SystemMediaCenter
import dev.inaki.desktop.mac.Dock
import dev.inaki.desktop.mac.MenuBar
import dev.inaki.desktop.mac.Presence
import dev.inaki.desktop.mac.onMac
import dev.inaki.desktop.menu.appMenu
import dev.inaki.desktop.notices.MacNotices
import dev.inaki.desktop.notices.NoNotices
import dev.nucleusframework.application.LocalNucleusWindow
import dev.nucleusframework.application.nucleusApplication
import dev.nucleusframework.window.material.MaterialDecoratedWindow
import dev.nucleusframework.window.material.MaterialTitleBar
import dev.nucleusframework.window.tao.TaoMonitors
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
    val window = MainWindow()
    val place = WindowPlace(computer.dataDirectory.resolve("window.properties"))
    val notices = if (onMac && packaged) MacNotices(onOpen = window::show) else NoNotices
    // A second copy ends in here, showing the window of the first: only one opens the data.
    nucleusApplication(args = args, enableSingleInstance = packaged, exitProcessOnExit = false) {
        val state = remember { place.restore(TaoMonitors.all().map { it.workAreaDp() }) }
        LaunchedEffect(state) { place.follow(state, fullScreen = { window.isFullScreen }) }
        InakiTheme {
            MaterialDecoratedWindow(
                // On the Mac an app outlives its window: it stays on the Dock, and tells what arrives.
                onCloseRequest = { if (onMac && opened.get() != null && !isQuitting) window.hide() else exitApplication() },
                title = APP_NAME,
                state = state,
            ) {
                val here = LocalNucleusWindow.current
                LaunchedEffect(here) { window.follow(here) }
                LaunchedEffect(Unit) { if (onMac) stayOnTheMac(window) }
                MaterialTitleBar { Text(APP_NAME) }
                Surface(Modifier.fillMaxSize()) {
                    App(window) {
                        keepPrivate(computer.dataDirectory)
                        keepPrivate(computer.cacheDirectory)
                        DesktopGraph.create(
                            computer.dataDirectory, computer.cacheDirectory, computer.secrets, computer.name(),
                            inSight = window.inSight, notices = notices, mediaCenter = SystemMediaCenter,
                        ).also(opened::set)
                    }
                }
            }
        }
    }
    // The app was quit: what was being written ends, and then the process, whatever threads are left.
    runBlocking { opened.get()?.close() }
    exitProcess(0)
}

/** What macOS has to know of the app: how to go on without a window in sight, and its menu. */
private suspend fun stayOnTheMac(window: MainWindow) {
    Dock.onClick(open = window::show)
    Presence.watch(window::away, window::fullScreenLeft)
    Presence.stayAwake()
    MenuBar.install(appMenu(window))
}
