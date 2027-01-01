package dev.inaki.app.ui.servers

import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerRepository
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.ServerStatus
import dev.inaki.core.tls.Fingerprint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** [ServerActions] on the [manager]; [deviceName] tells how the server lists this device. */
class ManagerActions(
    private val servers: ServerRepository,
    private val manager: ServerManager,
    private val hub: ServerHub,
    private val scope: CoroutineScope,
    private val deviceName: suspend () -> String,
) : ServerActions {
    override suspend fun get(id: String): Server? = servers.get(id)

    override suspend fun add(alias: String, url: String, port: Int?) = manager.add(alias, url, port)

    override suspend fun edit(id: String, alias: String, url: String, port: Int?) = manager.edit(id, alias, url, port)

    override suspend fun pair(id: String, code: String, confirmed: Fingerprint?): ServerResult<Server> =
        manager.pair(id, code, deviceName(), confirmed).also { result ->
            // Load its sessions in the background: the form is done once the pairing is.
            if (result is ServerResult.Ok) scope.launch { hub.paired(id) }
        }

    override suspend fun remove(id: String) = manager.remove(id)

    override suspend fun check(id: String): ServerStatus = hub.refresh(id)
}
