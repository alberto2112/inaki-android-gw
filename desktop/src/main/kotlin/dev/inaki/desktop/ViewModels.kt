package dev.inaki.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlin.reflect.KClass

/** A view model that lives while this is on screen with the same [key], and is cleared after. */
@Composable
internal inline fun <reified VM : ViewModel> rememberViewModel(key: Any, crossinline create: () -> VM): VM {
    val store = remember(key) { ViewModelStore() }
    DisposableEffect(store) { onDispose(store::clear) }
    return remember(store) {
        ViewModelProvider.create(store, viewModelFactory { initializer { create() } })[VM::class]
    }
}

/** View models that live until they are let go, on screen or not. On the main thread. */
internal class Kept<K, VM : ViewModel>(private val type: KClass<VM>, private val create: (K) -> VM) {
    private val stores = mutableMapOf<K, ViewModelStore>()

    operator fun get(key: K): VM =
        ViewModelProvider.create(stores.getOrPut(key, ::ViewModelStore), viewModelFactory { addInitializer(type) { create(key) } })[type]

    /** The one there was, or a new one when that is [spent]. */
    fun unless(key: K, spent: (VM) -> Boolean): VM {
        if (key in stores && spent(get(key))) letGo(key)
        return get(key)
    }

    fun letGo(key: K) {
        stores.remove(key)?.clear()
    }

    fun clear() = stores.keys.toList().forEach(::letGo)
}
