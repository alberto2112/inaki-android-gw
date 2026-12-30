package dev.inaki.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory

/** A view model that lives while this is on screen with the same [key], and is cleared after. */
@Composable
internal inline fun <reified VM : ViewModel> rememberViewModel(key: Any, crossinline create: () -> VM): VM {
    val store = remember(key) { ViewModelStore() }
    DisposableEffect(store) { onDispose(store::clear) }
    return remember(store) {
        ViewModelProvider.create(store, viewModelFactory { initializer { create() } })[VM::class]
    }
}
