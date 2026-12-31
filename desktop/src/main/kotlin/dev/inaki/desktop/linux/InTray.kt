package dev.inaki.desktop.linux

import androidx.compose.runtime.Composable
import dev.inaki.desktop.resources.Res
import dev.inaki.desktop.resources.menu_quit
import dev.inaki.desktop.resources.menu_show
import dev.inaki.desktop.resources.tray
import dev.nucleusframework.tray.Tray
import org.jetbrains.compose.resources.stringResource

/** The app's icon in the tray, the way back to its window once closed and the way to end the app. */
@Composable
internal fun InTray(name: String, onShow: () -> Unit, onQuit: () -> Unit) {
    val show = stringResource(Res.string.menu_show)
    val quit = stringResource(Res.string.menu_quit)
    Tray(icon = Res.drawable.tray, tooltip = name, primaryAction = onShow) {
        Item(show, onClick = onShow)
        Divider()
        Item(quit, onClick = onQuit)
    }
}
