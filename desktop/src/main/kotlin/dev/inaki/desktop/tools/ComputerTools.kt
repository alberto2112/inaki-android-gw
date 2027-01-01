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
import dev.inaki.core.devicetools.DeviceToolErrors
import dev.inaki.core.devicetools.DeviceToolOutcome
import dev.inaki.core.devicetools.DeviceToolset
import dev.inaki.core.journal.Journal
import dev.inaki.core.servers.LiveUpdate
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerRepository
import dev.inaki.desktop.notices.Notices
import dev.inaki.desktop.servers.ToolCount
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Whether an agent may use one of the tools of this computer. */
internal data class ToolAccess(
    val on: Boolean,
    /** Without asking each time. */
    val silent: Boolean,
    /** Its server does not know how to ask for it. */
    val serverOutdated: Boolean,
)

/** What the agents may do on this computer, and what they did. A change is kept though its screen is left. */
class ComputerTools internal constructor(
    private val grants: AgentToolGrantStore,
    private val confirmations: ConfirmationBroker,
    private val runtime: DeviceToolsRuntime,
    private val journal: Journal,
    /** The screen the agents may ask for. */
    internal val screen: Screen,
    private val scope: CoroutineScope,
) {
    /** What waits for the answer of the person, the oldest first. */
    internal val asking: StateFlow<List<PendingConfirmation>> get() = confirmations.pending

    internal fun answer(id: Long, answer: Confirmation) {
        confirmations.answer(id, answer)
    }

    internal fun accessOf(agent: AgentKey, tool: DeviceTool): Flow<ToolAccess> = combine(grants.grants, runtime.outdated, runtime.unknownTools) { all, outdated, unknown ->
        val grant = all[agent] ?: AgentToolGrant()
        ToolAccess(
            on = grant.isEnabled(tool),
            silent = if (tool == DeviceTool.TAKE_SCREENSHOT) grant.screenshotSilent else grant.commandSilent,
            serverOutdated = agent.serverId in outdated || tool in unknown[agent.serverId].orEmpty(),
        )
    }

    /** How many of the tools of this computer each agent may use. */
    internal val counts: Flow<(AgentKey) -> ToolCount> = grants.grants.map { all ->
        { agent -> ToolCount(allowed = OFFERED.count { all[agent]?.isEnabled(it) == true }, offered = OFFERED.size) }
    }

    /** Off, it forgets that it did not ask: on again, it asks. */
    internal fun allow(agent: AgentKey, tool: DeviceTool, on: Boolean) = change(agent) {
        val changed = it.with(tool, on)
        if (on) changed else changed.silent(tool, false)
    }

    internal fun allowSilent(agent: AgentKey, tool: DeviceTool, on: Boolean) = change(agent) { it.silent(tool, on) }

    /** Whether the other operators may use here what [agent] may (share-devices S2). */
    internal fun isShared(agent: AgentKey): Flow<Boolean> = grants.grants.map { it[agent]?.sharedWithOperators == true }

    internal fun share(agent: AgentKey, on: Boolean) = change(agent) { it.copy(sharedWithOperators = on) }

    private fun AgentToolGrant.silent(tool: DeviceTool, on: Boolean) =
        if (tool == DeviceTool.TAKE_SCREENSHOT) copy(screenshotSilent = on) else copy(commandSilent = on)

    /** What was asked here in the last weeks. Whoever asks for it clears it. */
    internal fun journal() = JournalViewModel(journal, Clock.systemDefaultZone())

    private fun change(agent: AgentKey, what: (AgentToolGrant) -> AgentToolGrant) {
        scope.launch { grants.update(agent, what) }
    }
}

private val OFFERED = DeviceToolCatalog.computer.mapNotNull { DeviceTool.fromWire(it.name) }

/** Offers this computer to the agents of every server from now on, until [scope] ends. */
internal fun computerTools(
    runner: CommandRunner,
    screen: Screen,
    name: Flow<String>,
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
    val dispatcher = ComputerToolDispatcher({ grants.grants.first()[it] ?: AgentToolGrant() }, runner, screen, { name.first() }, confirmations, Instant::now)
    val toolset = DeviceToolset(platform, DeviceToolCatalog.computer)
    val runtime = DeviceToolsRuntime(
        updates = updates,
        name = name,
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
    return ComputerTools(grants, confirmations, runtime, journal, screen, scope)
}

/** Tells every server what this computer is and how it is called, though it offers the agents nothing. */
internal fun introduceComputer(name: Flow<String>, servers: ServerRepository, manager: ServerManager, updates: Flow<LiveUpdate>, journal: Journal, scope: CoroutineScope) {
    val toolset = DeviceToolset(platform, emptyList())
    val runtime = DeviceToolsRuntime(
        updates = updates,
        name = name,
        grants = flowOf(emptyMap()),
        agents = flowOf(emptyMap()),
        prune = { _, _ -> },
        apiFor = { id -> servers.get(id)?.let(manager::api)?.let { InakiDeviceToolsApi(it, toolset) } },
        serverName = { id -> servers.get(id)?.alias },
        dispatch = { _, _, _ -> DeviceToolOutcome.Error(DeviceToolErrors.TOOL_DISABLED, "This computer offers no tools.") },
        journal = journal,
        clock = Instant::now,
    )
    scope.launch(start = CoroutineStart.UNDISPATCHED) { runtime.run() }
}

private val platform get() = platformOf(System.getProperty("os.name"))

/** How a server is told which system [os] is. */
internal fun platformOf(os: String) = when {
    os.startsWith("Mac") -> "macos"
    os.startsWith("Windows") -> "windows"
    else -> "linux"
}
