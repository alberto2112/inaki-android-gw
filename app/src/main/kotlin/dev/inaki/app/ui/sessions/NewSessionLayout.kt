package dev.inaki.app.ui.sessions

import dev.inaki.app.data.view.SessionGrouping
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.Agent
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.servers.ServerStatus

/** An agent a new session can start with. [serverAlias] only where the sheet has to tell servers apart. */
data class NewSessionChoice(
    val key: AgentKey,
    val name: String,
    val description: String?,
    val serverAlias: String?,
    val status: ServerStatus?,
)

/** Agents shown together, under their server's name when the sessions are grouped by server. */
data class NewSessionSection(val title: String?, val choices: List<NewSessionChoice>)

/** What the new session sheet shows; [featured] is the agent of the tab on screen, set apart from the rest. */
data class NewSessionLayout(
    val sections: List<NewSessionSection> = emptyList(),
    val featured: NewSessionChoice? = null,
) {
    val choices: List<NewSessionChoice> get() = sections.flatMap { it.choices } + listOfNotNull(featured)
}

/**
 * The agents of [targets] laid out like the session list: one list, a section per server in the
 * order of [targets], or the agents in their saved [agentOrder] with [tabAgent] set apart.
 */
fun newSessionLayout(
    targets: List<ServerView>,
    grouping: SessionGrouping,
    agentOrder: List<AgentKey> = emptyList(),
    tabAgent: AgentKey? = null,
): NewSessionLayout {
    val several = targets.size > 1
    fun choice(view: ServerView, agent: Agent, named: Boolean) = NewSessionChoice(
        AgentKey(view.server.id, agent.id),
        agent.name,
        agent.description?.takeIf { it.isNotBlank() },
        view.server.alias.takeIf { named },
        view.status,
    )
    if (grouping == SessionGrouping.SERVER && several) {
        return NewSessionLayout(targets.map { view -> NewSessionSection(view.server.alias, view.agents.map { choice(view, it, named = false) }) })
    }
    val ordered = if (grouping == SessionGrouping.AGENT) agentsInSavedOrder(targets, agentOrder) else targets.flatMap { view -> view.agents.map { view to it } }
    val choices = ordered.map { (view, agent) -> choice(view, agent, named = several) }
    val featured = choices.firstOrNull { grouping == SessionGrouping.AGENT && it.key == tabAgent }
    val rest = choices - setOfNotNull(featured)
    return NewSessionLayout(if (rest.isEmpty()) emptyList() else listOf(NewSessionSection(null, rest)), featured)
}
