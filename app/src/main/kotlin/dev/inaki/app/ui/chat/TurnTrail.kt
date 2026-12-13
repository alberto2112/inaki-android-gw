package dev.inaki.app.ui.chat

import dev.inaki.core.api.Message
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * The agent's trail inside a turn: what it said along the way and the tools it called, in order.
 * Consecutive tool calls form one group ([ChatRole.TOOLS]); a new message from the agent starts
 * a new group after it.
 */

/** An intermediate message of the live turn: a new bubble, or the growing text of the last one. */
internal fun TurnActivity.withIntermediate(text: String): TurnActivity {
    if (text.isBlank()) return this
    // A message the person sent meanwhile does not cut what the agent was writing.
    val at = items.indexOfLast { it.role != ChatRole.USER }
    val last = items.getOrNull(at)
    if (last?.role == ChatRole.AGENT && (text == last.text || text.startsWith(last.text))) {
        return copy(items = items.toMutableList().also { it[at] = last.copy(text = text) })
    }
    return copy(items = items + ChatBubble("live-$startedAt-${items.size}", ChatRole.AGENT, text))
}

/** A tool call of the live turn: joins the group under the latest message, or opens a new one. */
internal fun TurnActivity.withToolStarted(name: String): TurnActivity {
    val last = items.lastOrNull()
    if (last?.role == ChatRole.TOOLS) {
        return copy(items = items.dropLast(1) + last.copy(tools = last.tools + ToolRun(name, null)))
    }
    return copy(items = items + ChatBubble("live-$startedAt-${items.size}", ChatRole.TOOLS, "", tools = listOf(ToolRun(name, null))))
}

/** Marks the oldest running call of [name] as finished. */
internal fun TurnActivity.withToolFinished(name: String, ok: Boolean?): TurnActivity {
    for (i in items.indices) {
        val group = items[i]
        if (group.role != ChatRole.TOOLS) continue
        val index = group.tools.indexOfFirst { it.name == name && it.ok == null }
        if (index < 0) continue
        val tools = group.tools.toMutableList().also { it[index] = ToolRun(name, ok) }
        return copy(items = items.toMutableList().also { it[i] = group.copy(tools = tools) })
    }
    return this
}

/** Every tool the live turn called, in order. */
val TurnActivity.tools: List<ToolRun> get() = items.filter { it.role == ChatRole.TOOLS }.flatMap { it.tools }

/** The latest thing the agent said along the way. */
val TurnActivity.intermediate: String? get() = items.lastOrNull { it.role == ChatRole.AGENT }?.text

/**
 * Oldest-first server messages as what a person reads: their messages, the agent's (including
 * what it said between tool calls) and the tool calls grouped between them. Tool results are not
 * shown; a call whose result says it failed is marked as failed.
 */
internal fun List<Message>.toTrail(bubble: (Message) -> ChatBubble?): List<ChatBubble> {
    val failed = filter { it.role == "tool_result" && it.toolCallId != null && it.content.looksFailed() }.mapNotNull { it.toolCallId }.toSet()
    val out = mutableListOf<ChatBubble>()
    for (message in this) {
        bubble(message)?.let { out += it }
        val calls = message.toolCalls.orEmpty()
        if (message.role != "assistant" || calls.isEmpty()) continue
        val runs = calls.map { call -> ToolRun(call.toolName(), call.string("id") !in failed) }
        val last = out.lastOrNull()
        if (last?.role == ChatRole.TOOLS) {
            out[out.lastIndex] = last.copy(tools = last.tools + runs)
        } else {
            out += ChatBubble("g${message.id ?: "${message.timestamp}-${message.hashCode()}"}", ChatRole.TOOLS, "", tools = runs)
        }
    }
    return out
}

private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.toolName(): String =
    (get("function") as? JsonObject)?.string("name") ?: string("name") ?: "?"

private fun String.looksFailed(): Boolean {
    val head = trimStart().take(80).lowercase()
    return head.startsWith("error") || head.startsWith("{\"error\"") || head.startsWith("{\"ok\":false") || head.startsWith("{\"ok\": false")
}
