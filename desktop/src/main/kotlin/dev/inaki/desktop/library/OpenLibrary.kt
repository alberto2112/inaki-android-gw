package dev.inaki.desktop.library

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.inaki.app.ui.library.LibraryViewModel

/** Which library: the one of a server, or the files of one of its sessions. Each one asked for is another. */
internal class Shelf(val server: String, val session: String?)

/** A library kept while the person goes to a message and comes back: its filters, and where it was. */
internal class OpenLibrary(val shelf: Shelf, val viewModel: LibraryViewModel) {
    private var shown: Pair<Any, LazyGridState>? = null

    /** Where the list [of] these files is: another one starts at its beginning. */
    fun place(of: Any): LazyGridState = shown?.takeIf { it.first == of }?.second ?: LazyGridState().also { shown = of to it }
}

/** What the menu of the app and its keys do with the library. On the main thread. */
internal class LibraryCommands(
    /** Whether it may be opened now, and the way to do it. */
    private val mayOpen: () -> Boolean,
    val open: () -> Unit,
    /** Opens the files of a session. */
    val openOf: (Pair<String, String>) -> Unit,
    private val onScreen: () -> Boolean,
) {
    val canOpen get() = mayOpen()

    /** Searching looks for files, not for sessions. */
    val isOnScreen get() = onScreen()

    /** The search has to take the keyboard, until it does. */
    var searching by mutableStateOf(false)
}
