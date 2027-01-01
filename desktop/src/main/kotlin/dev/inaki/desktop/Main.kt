package dev.inaki.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.inaki.desktop.artifacts.LocalPageLayer
import dev.inaki.desktop.artifacts.MenuOverPage
import dev.inaki.desktop.artifacts.PageLayer
import dev.inaki.desktop.artifacts.takesKeyboard
import dev.inaki.desktop.audio.SystemMediaCenter
import dev.inaki.desktop.linux.InTray
import dev.inaki.desktop.linux.WayBack
import dev.inaki.desktop.linux.X11Page
import dev.inaki.desktop.linux.onLinux
import dev.inaki.desktop.mac.Dock
import dev.inaki.desktop.mac.MenuBar
import dev.inaki.desktop.mac.Presence
import dev.inaki.desktop.mac.onMac
import dev.inaki.desktop.menu.AppMenu
import dev.inaki.desktop.menu.OpenMenu
import dev.inaki.desktop.menu.Shortcuts
import dev.inaki.desktop.menu.WindowMenu
import dev.inaki.desktop.menu.appMenu
import dev.inaki.desktop.menu.windowMenus
import dev.inaki.desktop.notices.LinuxNotices
import dev.inaki.desktop.notices.MacNotices
import dev.inaki.desktop.notices.NoNotices
import dev.inaki.desktop.resources.Res
import dev.inaki.desktop.resources.tray
import dev.inaki.desktop.tools.SystemCommandRunner
import dev.nucleusframework.application.LocalNucleusWindow
import dev.nucleusframework.application.nucleusApplication
import dev.nucleusframework.window.material.MaterialDecoratedWindow
import dev.nucleusframework.window.material.MaterialTitleBar
import dev.nucleusframework.window.tao.LocalTaoWindow
import dev.nucleusframework.window.tao.TaoMonitors
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.painterResource
import java.util.concurrent.atomic.AtomicReference
import kotlin.system.exitProcess

private const val APP_NAME = "Iñaki"

fun main(args: Array<String>) {
    // Set by the launcher of a packaged app. Nucleus' own `ExecutableRuntime.isDev()` also calls
    // "development" an app that did not come out of an installer.
    val version: String? = System.getProperty("jpackage.app-version")
    answerTo(args, version)?.let { return println(it) }
    val packaged = version != null
    // Under it Nucleus keeps what the pages of the artifacts save, and the lock that leaves a single copy of
    // the app open. It would be the name of the package, which was this one in 1.0.0.
    if (onLinux) System.setProperty("nucleus.app.id", "Inaki")
    val computer = ThisComputer(development = !packaged)
    val opened = AtomicReference<DesktopGraph>()
    val window = MainWindow()
    val place = WindowPlace(computer.dataDirectory.resolve("window.properties"))
    val notices = when {
        onMac && packaged -> MacNotices(onOpen = window::show)
        onLinux -> LinuxNotices(onOpen = window::show)
        else -> NoNotices
    }
    // A second copy ends in here, showing the window of the first: only one opens the data.
    nucleusApplication(args = args, enableSingleInstance = packaged, exitProcessOnExit = false) {
        val state = remember { place.restore(TaoMonitors.all().map { it.workAreaDp() }) }
        LaunchedEffect(state) { place.follow(state, fullScreen = { window.isFullScreen }) }
        // An app outlives its window where there is a way back to it: the Dock, or the tray if there is one.
        val closing = rememberCoroutineScope()
        val wayBack = remember { WayBack() }
        // Known before it is needed, in case the desktop does not answer then.
        if (onLinux) LaunchedEffect(Unit) { wayBack.isThere() }
        val close = {
            when {
                opened.get() == null || isQuitting -> exitApplication()
                onMac -> window.hide()
                onLinux -> closing.launch { if (wayBack.isThere()) window.hide() else exitApplication() }
                else -> exitApplication()
            }
            Unit
        }
        // Where the system has no bar for it, the window shows the menu and takes its keys.
        var menus by remember { mutableStateOf<OpenMenu?>(null) }
        val shortcuts = remember(menus) { menus?.let { Shortcuts(it.menus) } }
        if (onLinux) InTray(APP_NAME, onShow = window::show, onQuit = ::exitApplication)
        InakiTheme {
            MaterialDecoratedWindow(
                onCloseRequest = close,
                title = APP_NAME,
                state = state,
                // On the Mac it is the one of the app, which macOS already knows.
                icon = if (onMac) null else painterResource(Res.drawable.tray),
                onPreviewKeyEvent = { menus?.take(it) == true || shortcuts?.take(it) == true },
            ) {
                val here = LocalNucleusWindow.current
                LaunchedEffect(here) { window.follow(here) }
                LaunchedEffect(Unit) {
                    val menu = appMenu(window)
                    if (onMac) stayOnTheMac(window, menu) else menus = OpenMenu(windowMenus(menu, onClose = close, onQuit = ::exitApplication, onFullScreen = window::switchFullScreen))
                }
                LaunchedEffect(menus) { window.inSight.collect { if (!it) menus?.close() } }
                val system = LocalTaoWindow.current
                val pageLayer = remember(system) { if (onLinux) X11Page { system?.x11WindowId } else PageLayer.Under }
                MaterialTitleBar(Modifier.takesKeyboard(from = pageLayer)) {
                    menus?.let { open ->
                        MenuOverPage { WindowMenu(open, Modifier.align(Alignment.Start).padding(start = 4.dp), takes = { titleBarClickable(it) }) }
                    }
                    Text(APP_NAME)
                }
                Surface(Modifier.fillMaxSize().takesKeyboard(from = pageLayer)) {
                    CompositionLocalProvider(LocalPageLayer provides pageLayer) {
                        App(window) {
                            keepPrivate(computer.dataDirectory)
                            keepPrivate(computer.cacheDirectory)
                            val name = computer.name()
                            DesktopGraph.create(
                                computer.dataDirectory, computer.cacheDirectory, computer.secrets, name,
                                inSight = window.inSight, notices = notices, mediaCenter = SystemMediaCenter,
                                // On Linux, once it can be told which computer of several an agent means.
                                runner = if (onMac) SystemCommandRunner(name) else null,
                            ).also(opened::set)
                        }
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
private fun stayOnTheMac(window: MainWindow, menu: AppMenu) {
    Dock.onClick(open = window::show)
    Presence.watch(window::away, window::fullScreenLeft)
    Presence.stayAwake()
    MenuBar.install(menu)
}
