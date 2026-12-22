package dev.inaki.app.ui.chat

import dev.inaki.core.api.Message
import kotlinx.serialization.json.Json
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
    return copy(items = items + ChatBubble("live-$startedAt-$nextKey", ChatRole.AGENT, text), nextKey = nextKey + 1)
}

/** A tool call of the live turn: joins the group under the latest message, or opens a new one, also when it goes [apart]. */
internal fun TurnActivity.withToolStarted(name: String, apart: Boolean = false): TurnActivity {
    val last = items.lastOrNull()
    if (last?.role == ChatRole.TOOLS && !apart) {
        return copy(items = items.dropLast(1) + last.copy(tools = last.tools + ToolRun(name, null)))
    }
    return copy(items = items + ChatBubble("live-$startedAt-$nextKey", ChatRole.TOOLS, "", tools = listOf(ToolRun(name, null))), nextKey = nextKey + 1)
}

/** Marks the oldest running call of [name] as finished. */
internal fun TurnActivity.withToolFinished(name: String, ok: Boolean?): TurnActivity {
    for (i in items.indices) {
        val group = items[i]
        if (group.role != ChatRole.TOOLS) continue
        val index = group.tools.indexOfFirst { it.name == name && it.ok == null }
        if (index < 0) continue
        val tools = group.tools.toMutableList().also { it[index] = it[index].copy(ok = ok) }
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
 * bubbles of their own: each goes with its call, which is marked as failed when the result says so.
 * While a turn is [running], its calls without a result are still going on.
 */
internal fun List<Message>.toTrail(running: Boolean = false, bubble: (Message) -> ChatBubble?): List<ChatBubble> {
    val results = toolResults()
    val answered = answered()
    val out = mutableListOf<ChatBubble>()
    for ((index, message) in withIndex()) {
        bubble(message)?.let { out += it }
        val calls = message.toolCalls.orEmpty()
        if (message.role != "assistant" || calls.isEmpty()) continue
        val runs = calls.map { it.toolRun(results) }.map { if (running && index > answered && it.output == null) it.copy(ok = null) else it }
        val last = out.lastOrNull()
        if (last?.role == ChatRole.TOOLS) {
            out[out.lastIndex] = last.copy(tools = last.tools + runs)
        } else {
            out += ChatBubble("g${message.id ?: "${message.timestamp}-${message.hashCode()}"}", ChatRole.TOOLS, "", tools = runs)
        }
    }
    return out
}

/** A live call, number [position] of the group [key], that is the one stored as number [call] of the message [id]. */
internal class StoredCall(val key: String, val position: Int, val id: Long, val call: Int)

/**
 * The live calls with what the device copy already holds of them: their arguments, and the result
 * of the ones that ended. [turn] are the messages kept since the turn is followed, oldest first.
 * Both are the same calls in the same order, but either may miss some: each live call is the next
 * stored one of its name. The state stays the live events'. [found] is told each match.
 */
internal fun TurnActivity.withToolDetail(turn: List<Message>, found: (StoredCall) -> Unit = {}): TurnActivity {
    val results = turn.toolResults()
    val known = turn.flatMap { row -> row.toolCalls.orEmpty().mapIndexed { call, it -> Triple(row.id, call, it.toolRun(results)) } }
    if (known.isEmpty()) return this
    var from = 0
    val filled = items.map { group ->
        if (group.role != ChatRole.TOOLS) return@map group
        group.copy(
            tools = group.tools.mapIndexed { position, live ->
                val at = (from until known.size).firstOrNull { known[it].third.name == live.name } ?: return@mapIndexed live
                from = at + 1
                val (id, call, run) = known[at]
                if (id != null) found(StoredCall(group.key, position, id, call))
                live.copy(args = run.args, output = run.output ?: live.output)
            },
        )
    }
    return copy(items = filled)
}

/** The messages after the last finished answer: what the turn that is running stored so far. */
internal fun List<Message>.sinceAnswer(): List<Message> = drop(answered() + 1)

private fun List<Message>.answered() = indexOfLast { it.role == "assistant" && it.toolCalls.isNullOrEmpty() }

/** What a stored message still has to show when some of its calls ([live]) show live: its other calls that ended, and its text unless it is [said] live. */
internal fun Message.besides(live: Set<Int>, said: Boolean, ended: Set<String>): Message = copy(
    content = if (said) "" else content,
    toolCalls = toolCalls?.filterIndexed { index, call -> index !in live && call.string("id") in ended },
)

/** The ids of the calls that have a result here. */
internal fun List<Message>.endedCalls(): Set<String> = toolResults().keys

/** The calls still without a result, by name. Only the last message with calls can have any: the next one waits for them. */
internal fun List<Message>.openCalls(): List<String> {
    val results = toolResults()
    val last = lastOrNull { !it.toolCalls.isNullOrEmpty() } ?: return emptyList()
    return last.toolCalls.orEmpty().filter { it.toolRun(results).output == null }.map { it.toolName() }
}

// The history stores results as "tool"; "tool_result" is kept for older servers.
private fun List<Message>.toolResults(): Map<String, String> =
    filter { (it.role == "tool" || it.role == "tool_result") && it.toolCallId != null }.associate { it.toolCallId!! to it.content }

private fun JsonObject.toolRun(results: Map<String, String>): ToolRun {
    val output = string("id")?.let(results::get)
    return ToolRun(toolName(), output?.looksFailed() != true, toolArgs(), output)
}

private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.toolName(): String =
    (get("function") as? JsonObject)?.string("name") ?: string("name") ?: "?"

/** The arguments of a call, as OpenAI-style `function.arguments` (a JSON string or an object). */
private fun JsonObject.toolArgs(): List<ToolArg>? {
    val raw = (get("function") as? JsonObject)?.get("arguments") ?: get("arguments") ?: get("args") ?: return null
    val parsed = when {
        raw is JsonObject -> raw
        raw is JsonPrimitive && raw.isString -> runCatching { Json.parseToJsonElement(raw.content) }.getOrNull() as? JsonObject
            ?: return raw.content.takeIf { it.isNotBlank() }?.let { listOf(ToolArg("", it)) }
        else -> return listOf(ToolArg("", raw.toString()))
    }
    return parsed.takeIf { it.isNotEmpty() }?.map { (key, value) -> ToolArg(key, value.toString()) }
}

/** The call as one line: `name(key=value, …)`. */
internal fun ToolRun.callLine(): String =
    args.orEmpty().joinToString(", ", prefix = "$name(", postfix = ")") { if (it.key.isEmpty()) it.value else "${it.key}=${it.value}" }

/** A text cut to a length, and how many characters were left out. */
data class TruncatedText(val text: String, val omitted: Int)

internal fun String.truncatedTo(limit: Int): TruncatedText =
    if (length <= limit) TruncatedText(this, 0) else TruncatedText(take(limit), length - limit)

private fun String.looksFailed(): Boolean {
    val head = trimStart().take(80).lowercase()
    return head.startsWith("error") || head.startsWith("{\"error\"") || head.startsWith("{\"ok\":false") || head.startsWith("{\"ok\": false")
}
