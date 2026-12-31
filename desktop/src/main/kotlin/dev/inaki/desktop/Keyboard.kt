package dev.inaki.desktop

import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import dev.inaki.desktop.mac.onMac

/** The key of the shortcuts: Command on the Mac, Control on the rest. */
internal val KeyEvent.isCommandPressed get() = if (onMac) isMetaPressed else isCtrlPressed
