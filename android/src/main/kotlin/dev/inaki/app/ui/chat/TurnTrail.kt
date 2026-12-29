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
 * How a call ended is what its result says ([Message.toolOk]), else what was told as it ended ([outcomes]),
 * else how its result reads.
 * While a turn is [running], its calls without a result are still going on.
 */
internal fun List<Message>.toTrail(running: Boolean = false, outcomes: Map<CallRef, Boolean> = emptyMap(), bubble: (Message) -> ChatBubble?): List<ChatBubble> {
    val results = toolResults()
    val answered = answered()
    val out = mutableListOf<ChatBubble>()
    for ((index, message) in withIndex()) {
        bubble(message)?.let { out += it }
        val calls = message.toolCalls.orEmpty()
        if (message.role != "assistant" || calls.isEmpty()) continue
        val runs = calls.map { call ->
            val run = call.toolRun(results[index])
            val told = if (results[index]?.get(call.string("id"))?.toolOk != null) null else outcomes[CallRef(message.id, call.string("id"))]
            when {
                told != null -> run.copy(ok = told)
                running && index > answered && run.output == null -> run.copy(ok = null)
                else -> run
            }
        }
        val last = out.lastOrNull()
        if (last?.role == ChatRole.TOOLS) {
            out[out.lastIndex] = last.copy(tools = last.tools + runs)
        } else {
            out += ChatBubble(message.id?.let(::groupKey) ?: "g${message.timestamp}-${message.hashCode()}", ChatRole.TOOLS, "", tools = runs)
        }
    }
    return out
}

/** The key of the group that begins with the calls of the message [id]. */
internal fun groupKey(id: Long): String = "g$id"

/** A live call, number [position] of the group [key] and ended as [ok], that is the one stored as number [call] of the message [id], with the id [callId]. */
internal class StoredCall(val key: String, val position: Int, val ok: Boolean?, val id: Long, val call: Int, val callId: String?)

/**
 * The live calls with what the device copy already holds of them: their arguments, and the result
 * of the ones that ended. [turn] are the messages kept since the turn is followed, oldest first.
 * Both are the same calls in the same order, but either may miss some: each live call is the next
 * stored one of its name. The state stays the live events'. [found] is told each match.
 */
internal fun TurnActivity.withToolDetail(turn: List<Message>, found: (StoredCall) -> Unit = {}): TurnActivity {
    val results = turn.toolResults()
    val known = turn.flatMapIndexed { index, row -> row.toolCalls.orEmpty().mapIndexed { call, it -> KnownCall(row.id, call, it.string("id"), it.toolRun(results[index])) } }
    if (known.isEmpty()) return this
    var from = 0
    val filled = items.map { group ->
        if (group.role != ChatRole.TOOLS) return@map group
        group.copy(
            tools = group.tools.mapIndexed { position, live ->
                val at = (from until known.size).firstOrNull { known[it].run.name == live.name } ?: return@mapIndexed live
                from = at + 1
                val (id, call, callId, run) = known[at]
                if (id != null) found(StoredCall(group.key, position, live.ok, id, call, callId))
                live.copy(args = run.args, output = run.output ?: live.output)
            },
        )
    }
    return copy(items = filled)
}

private data class KnownCall(val id: Long?, val call: Int, val callId: String?, val run: ToolRun)

/** The messages after the last finished answer: what the turn that is running stored so far. */
internal fun List<Message>.sinceAnswer(): List<Message> = drop(answered() + 1)

private fun List<Message>.answered() = indexOfLast { it.role == "assistant" && it.toolCalls.isNullOrEmpty() }

/** A stored call: the message that asks for it and its id there. Some models give the same id to calls of other messages. */
internal data class CallRef(val message: Long?, val id: String?)

/** What a stored message still has to show when some of its calls ([live]) show live: its other calls that ended, and its text unless it is [said] live. */
internal fun Message.besides(live: Set<Int>, said: Boolean, ended: Set<CallRef>): Message = copy(
    content = if (said) "" else content,
    toolCalls = toolCalls?.filterIndexed { index, call -> index !in live && CallRef(id, call.string("id")) in ended },
)

/** The calls that have a result here. */
internal fun List<Message>.endedCalls(): Set<CallRef> =
    toolResults().flatMap { (index, results) -> results.keys.map { CallRef(this[index].id, it) } }.toSet()

/** A stored call without a result yet. */
internal data class OpenCall(val name: String, val ref: CallRef)

/** The calls still without a result. Only the last message with calls can have any: the next one waits for them. */
internal fun List<Message>.openCalls(): List<OpenCall> {
    val results = toolResults()
    val at = indexOfLast { !it.toolCalls.isNullOrEmpty() }
    val last = getOrNull(at) ?: return emptyList()
    return last.toolCalls.orEmpty().filter { it.toolRun(results[at]).output == null }.map { OpenCall(it.toolName(), CallRef(last.id, it.string("id"))) }
}

// The history stores results as "tool"; "tool_result" is kept for older servers.
/** The results of each message with calls, by its index and the call's id: the ones before the next message with calls. */
private fun List<Message>.toolResults(): Map<Int, Map<String?, Message>> {
    val out = mutableMapOf<Int, MutableMap<String?, Message>>()
    var asked = -1
    forEachIndexed { index, message ->
        if (!message.toolCalls.isNullOrEmpty()) asked = index
        if (asked >= 0 && message.toolCallId != null && (message.role == "tool" || message.role == "tool_result")) {
            out.getOrPut(asked) { mutableMapOf() }[message.toolCallId] = message
        }
    }
    return out
}

private fun JsonObject.toolRun(results: Map<String?, Message>?): ToolRun {
    val result = string("id")?.let { results?.get(it) }
    return ToolRun(toolName(), result?.let { it.toolOk ?: !it.content.looksFailed() } ?: true, toolArgs(), result?.content)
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

/**
 * Whether a result reads as a failure: all there is to go by for a call whose end was not heard here
 * when the server does not say how it ended (an older one, or an older message). The texts are the server's.
 */
private fun String.looksFailed(): Boolean {
    val head = trimStart().take(200).lowercase()
    if (head.startsWith("{")) return head.startsWith("{\"error\"") || FAILED_FIELD.containsMatchIn(head)
    return FAILED_STARTS.any(head::startsWith)
}

private val FAILED_FIELD = Regex(""""(ok|success)"\s*:\s*false""")
private val FAILED_STARTS = listOf("error", "interrupted —", "not executed —", "circuit open —")
