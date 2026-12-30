package dev.inaki.app.data.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The default network as its callbacks report it. A switch (wifi to cellular) may bring the new
 * network before the old one is lost: losing a network that is no longer the default changes nothing.
 */
class DefaultNetwork<N>(private var current: N?) {
    val online: Boolean get() = current != null

    fun available(network: N) {
        current = network
    }

    fun lost(network: N) {
        if (network == current) current = null
    }
}

/** Whether the device has a usable internet connection, now and whenever it changes. */
fun onlineFlow(context: Context): Flow<Boolean> = callbackFlow {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    fun current(): Boolean = manager.getNetworkCapabilities(manager.activeNetwork)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

    // Asking for the active network inside onLost can still return the lost one: the callbacks
    // are followed instead, and a new default arrives through onAvailable.
    val default = DefaultNetwork(manager.activeNetwork.takeIf { current() })
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            default.available(network)
            trySend(default.online)
        }

        override fun onLost(network: Network) {
            default.lost(network)
            trySend(default.online)
        }
    }
    trySend(current())
    manager.registerDefaultNetworkCallback(callback)
    awaitClose { manager.unregisterNetworkCallback(callback) }
}.distinctUntilChanged()
