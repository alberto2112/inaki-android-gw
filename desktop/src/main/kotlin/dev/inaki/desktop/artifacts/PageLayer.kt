package dev.inaki.desktop.artifacts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import dev.inaki.desktop.linux.onLinux
import dev.nucleusframework.window.tao.NativePopupLayers

/** How the page of an artifact lies in the window: usually under what the app draws. */
internal interface PageLayer {
    /** It is another window, over whatever this one draws, and it keeps the keyboard once it has it. */
    val isOver: Boolean

    /** Gives the keyboard back to the app, if the page has it. */
    fun takeKeyboard()

    object Under : PageLayer {
        override val isOver = false
        override fun takeKeyboard() = Unit
    }
}

internal val LocalPageLayer = staticCompositionLocalOf<PageLayer> { PageLayer.Under }

/** The dialogs in sight, for which a page that would hide them steps aside. */
internal class Dialogs {
    private var count by mutableIntStateOf(0)
    val any get() = count > 0

    fun opened() { count += 1 }
    fun closed() { count -= 1 }
}

internal val LocalDialogs = staticCompositionLocalOf { Dialogs() }

/** To be called beside every dialog, for as long as it is there. */
@Composable
internal fun PageStepsAside() {
    val dialogs = LocalDialogs.current
    DisposableEffect(dialogs) {
        dialogs.opened()
        onDispose(dialogs::closed)
    }
}

/** For a menu that may fall on the page: on Linux it is a window too, over the one of the page. */
@Composable
internal fun MenuOverPage(menu: @Composable () -> Unit) = if (onLinux) NativePopupLayers(menu) else menu()

/** Whoever presses here goes on writing in the app, not in the page. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Modifier.takesKeyboard(from: PageLayer): Modifier =
    onPointerEvent(PointerEventType.Press, PointerEventPass.Initial) { from.takeKeyboard() }
