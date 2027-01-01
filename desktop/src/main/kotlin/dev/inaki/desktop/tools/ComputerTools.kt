package dev.inaki.desktop.tools

import dev.inaki.app.data.devicetools.AgentToolGrantStore
import dev.inaki.app.devicetools.ConfirmationBroker
import dev.inaki.app.devicetools.DeviceToolsRuntime
import dev.inaki.app.devicetools.InakiDeviceToolsApi
import dev.inaki.app.devicetools.PendingConfirmation
import dev.inaki.app.ui.journal.JournalViewModel
import dev.inaki.app.ui.servers.ServerHub
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.devicetools.AgentToolGrant
import dev.inaki.core.devicetools.CommandRunner
import dev.inaki.core.devicetools.ComputerToolDispatcher
import dev.inaki.core.devicetools.Confirmation
import dev.inaki.core.devicetools.DeviceTool
import dev.inaki.core.devicetools.DeviceToolCatalog
import dev.inaki.core.devicetools.DeviceToolset
import dev.inaki.core.journal.Journal
import dev.inaki.core.servers.LiveUpdate
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerRepository
import dev.inaki.desktop.mac.onMac
import dev.inaki.desktop.notices.Notices
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Whether an agent may run commands here. */
internal data class CommandAccess(
    val on: Boolean,
    /** Without asking before each one. */
    val silent: Boolean,
    /** Its server does not know how to ask for them. */
    val serverOutdated: Boolean,
)

/** What the agents may do on this computer, and what they did. A change is kept though its screen is left. */
class ComputerTools internal constructor(
    private val grants: AgentToolGrantStore,
    private val confirmations: ConfirmationBroker,
    private val runtime: DeviceToolsRuntime,
    private val journal: Journal,
    private val scope: CoroutineScope,
) {
    /** What waits for the answer of the person, the oldest first. */
    internal val asking: StateFlow<List<PendingConfirmation>> get() = confirmations.pending

    internal fun answer(id: Long, answer: Confirmation) {
        confirmations.answer(id, answer)
    }

    internal fun accessOf(agent: AgentKey): Flow<CommandAccess> = combine(grants.grants, runtime.outdated, runtime.unknownTools) { all, outdated, unknown ->
        val grant = all[agent] ?: AgentToolGrant()
        CommandAccess(
            on = grant.isEnabled(DeviceTool.RUN_ON_USER_COMPUTER),
            silent = grant.commandSilent,
            serverOutdated = agent.serverId in outdated || DeviceTool.RUN_ON_USER_COMPUTER in unknown[agent.serverId].orEmpty(),
        )
    }

    /** Off, it forgets that it did not ask: on again, it asks. */
    internal fun allow(agent: AgentKey, on: Boolean) = change(agent) {
        it.with(DeviceTool.RUN_ON_USER_COMPUTER, on).copy(commandSilent = on && it.commandSilent)
    }

    internal fun allowSilent(agent: AgentKey, on: Boolean) = change(agent) { it.copy(commandSilent = on) }

    /** What was asked here in the last weeks. Whoever asks for it clears it. */
    internal fun journal() = JournalViewModel(journal, Clock.systemDefaultZone())

    private fun change(agent: AgentKey, what: (AgentToolGrant) -> AgentToolGrant) {
        scope.launch { grants.update(agent, what) }
    }
}

/** Offers this computer to the agents of every server from now on, until [scope] ends. */
internal fun computerTools(
    runner: CommandRunner,
    grants: AgentToolGrantStore,
    servers: ServerRepository,
    manager: ServerManager,
    hub: ServerHub,
    updates: Flow<LiveUpdate>,
    journal: Journal,
    inSight: StateFlow<Boolean>,
    notices: Notices,
    scope: CoroutineScope,
): ComputerTools {
    val confirmations = ConfirmationBroker()
    val dispatcher = ComputerToolDispatcher({ grants.grants.first()[it] ?: AgentToolGrant() }, runner, confirmations, Instant::now)
    val toolset = DeviceToolset(if (onMac) "macos" else "linux", DeviceToolCatalog.computer)
    val runtime = DeviceToolsRuntime(
        updates = updates,
        grants = grants.grants,
        // Paired servers only: an unpaired one lists nothing, and must not lose its grants for that.
        agents = hub.servers.filterNotNull().map { views ->
            views.filter { it.server.pairing != null }.associate { view -> view.server.id to view.agents.map { it.id }.toSet() }
        },
        prune = grants::prune,
        apiFor = { id -> servers.get(id)?.let(manager::api)?.let { InakiDeviceToolsApi(it, toolset) } },
        serverName = { id -> servers.get(id)?.alias },
        dispatch = dispatcher::handle,
        journal = journal,
        clock = Instant::now,
    )
    // Listening before any server is connected to: the first one that is must not be missed.
    scope.launch(start = CoroutineStart.UNDISPATCHED) { runtime.run() }
    scope.launch { noticesOfQuestions(confirmations.pending, inSight, notices) }
    return ComputerTools(grants, confirmations, runtime, journal, scope)
}
