package dev.inaki.app.ui.chat

import dev.inaki.core.api.AgentFileBody
import dev.inaki.core.api.Message
import dev.inaki.core.api.MessageBody
import dev.inaki.core.servers.KeptMessages

/**
 * Older history opened on one of its messages, oldest first: pages of the server shown apart from
 * the device copy until they meet it.
 */
internal data class HistoryWindow(
    val messages: List<Message>,
    /** Cursors of the pages before and after; null when there are no more. */
    val older: Long?,
    val newer: Long?,
)

/** A message sent from here, once the copy holds it: it keeps the [key] it was shown with. */
internal data class Mine(val key: String, val acknowledged: Boolean)

/** What there is to show: the conversation, and the running turn with its latest steps. */
internal data class Shown(val messages: List<ChatBubble>, val turn: TurnActivity?)

/**
 * What an open chat shows, worked out from three things: the device copy of the session, what the
 * agent is saying and calling right now, and what was sent from here and the copy does not hold
 * yet. Messages are only ever added by the copy (or a [window] on older history): an event or a
 * page changes the copy, never the screen.
 */
internal data class ChatContent(
    /** Null until it is read, or while the chat decides where to open. */
    val kept: KeptMessages? = null,
    val window: HistoryWindow? = null,
    /**
     * The steps of the turn followed live and the messages sent from here, in the order they came.
     * They stay after the turn ends, until the copy is up to date ([fromCopy]).
     */
    val live: TurnActivity = TurnActivity(0),
    val running: Boolean = false,
    /**
     * The newest message there was when [live] began to be followed: a step may be both live and in
     * the copy only after it. Null: nothing is followed.
     */
    private val since: Long? = null,
    /**
     * The calls without a result that the copy held up to [since]: it shows them, so what
     * the server tells of them adds nothing live.
     */
    private val open: List<OpenCall> = emptyList(),
    /** How the calls heard ending here ended: an older server does not store it. */
    private val outcomes: Map<CallRef, Boolean> = emptyMap(),
    /** The keys the groups followed live were shown with, by the key of their copy: they keep them, so what is open on them stays. */
    private val groupKeys: Map<String, String> = emptyMap(),
    /** The newest message there was when each bubble of [live] came: it goes before the ones after it. */
    private val places: Map<String, Long> = emptyMap(),
    /** The ids the server gave to messages sent from here, by key. */
    private val sentIds: Map<String, Long> = emptyMap(),
    /** The messages sent from here that the copy holds, by id. */
    private val mine: Map<Long, Mine> = emptyMap(),
    private val history: HistoryBubbles = HistoryBubbles(),
) {
    val older: Long? get() = if (window != null) window.older else kept?.oldest?.takeIf { kept.hasOlder }
    val newer: Long? get() = window?.newer

    private val newest: Long? get() = if (kept == null && window == null) null else maxOf(kept?.newest ?: 0, window?.messages?.lastOrNull()?.id ?: 0)

    /** The messages on screen, oldest first. */
    private val rows: List<Message>
        get() = when {
            window == null -> kept?.messages.orEmpty()
            // At the newest end, but not met with the copy yet: what comes next is in the copy.
            window.newer == null -> window.messages + kept?.messages.orEmpty().filter { it.after(window.messages.lastOrNull()?.id ?: 0) }
            else -> window.messages
        }

    /** Puts the page before the window in it, with the cursor of the next one. */
    fun withOlder(page: List<Message>, cursor: Long?): ChatContent = window?.let { w ->
        val first = w.messages.firstOrNull()?.id ?: Long.MAX_VALUE
        copy(window = w.copy(messages = page.filterNot { it.after(first - 1) } + w.messages, older = cursor))
    } ?: this

    /** Puts the page after the window in it, with the cursor of the next one. */
    fun withNewer(page: List<Message>, cursor: Long?): ChatContent = window?.let { w ->
        copy(window = w.copy(messages = w.messages + page.filter { it.after(w.messages.lastOrNull()?.id ?: 0) }, newer = cursor))
    } ?: this

    /** Whether the message [id] was there and is no more: neither on screen nor in older history. */
    fun lost(id: Long): Boolean =
        kept != null && id !in kept && window?.messages?.any { it.id == id } != true && (!kept.hasOlder || id >= (kept.oldest ?: 0))

    // --- the copy ------------------------------------------------------------------------------

    fun withCopy(now: KeptMessages): ChatContent =
        copy(kept = now).let { if (kept == null && running && since == null) it.followed() else it }

    /** The turn is followed from here: what the copy holds of it by now, the copy shows. */
    private fun followed(): ChatContent {
        val turn = kept?.messages.orEmpty().sinceAnswer()
        if (since == null && live.tools.isNotEmpty()) {
            // Steps told before the copy was read may be in it: after the message that asked for them,
            // as a turn cut without an answer may come before it.
            val asked = turn.lastOrNull { it.role == "user" }?.id ?: 0
            val first = turn.firstOrNull { it.after(asked) && !it.toolCalls.isNullOrEmpty() }?.id
            return copy(since = first?.minus(1) ?: newest ?: 0, open = emptyList())
        }
        return copy(since = newest ?: 0, open = turn.openCalls())
    }

    /**
     * The copy is up to date, so its rows take the place of the steps shown live until now. While
     * the turn runs, what it does not hold stays live: a step told while the server answered, or
     * all of them on a server that does not store them. One taken for another of the same name is
     * not lost: it shows as soon as the copy holds it.
     */
    fun fromCopy(): ChatContent {
        val confirmed = confirmedKeys()
        // Nothing was followed: the copy's calls are not the live ones.
        val turn = if (!running && since == null) emptyList() else kept?.messages.orEmpty().filter { it.after(since ?: 0) }
        val calls = mutableListOf<StoredCall>()
        live.withToolDetail(turn) { calls += it }
        val stored = calls.groupBy({ it.key }, { it.position }).mapValues { it.value.toSet() }
        val whole = live.items.filter { it.role == ChatRole.TOOLS && stored[it.key]?.size == it.tools.size }.map { it.key }.toSet()
        val noted = copy(
            outcomes = outcomes + calls.mapNotNull { call -> call.ok?.let { CallRef(call.id, call.callId) to it } },
            // Only a group that leaves the live ones whole: a key must never be on screen twice.
            groupKeys = groupKeys + calls.filter { it.position == 0 && it.key in whole }.map { groupKey(it.id) to it.key },
        )
        if (!running) {
            val left = live.items.filter { it.role == ChatRole.USER && it.key !in confirmed }
            return noted.copy(live = live.copy(items = left), since = null, open = emptyList())
        }
        val said = turn.mapNotNull { it.toBubble()?.text }.toSet()
        val lastStored = live.items.indexOfLast { it.key in stored }
        val left = live.items.mapIndexedNotNull { index, bubble ->
            when (bubble.role) {
                ChatRole.USER -> bubble.takeIf { it.key !in confirmed }
                ChatRole.AGENT -> bubble.takeIf { index > lastStored && it.text !in said }
                ChatRole.TOOLS -> bubble.copy(tools = bubble.tools.filterIndexed { at, _ -> at !in stored[bubble.key].orEmpty() }).takeIf { it.tools.isNotEmpty() }
            }
        }
        return noted.copy(live = live.copy(items = left)).followed()
    }

    /** The messages from [fromId] on were erased, with everything that came after them. One still on its way stays. */
    fun truncated(fromId: Long): ChatContent {
        val erased = mine.filterKeys { it >= fromId }.values.map { it.key }.toSet()
        val left = live.items.filter {
            if (it.role == ChatRole.USER) it.key !in erased else (places[it.key] ?: 0) < fromId
        }
        return copy(
            kept = kept?.let { it.copy(messages = it.messages.filterNot { row -> row.after(fromId - 1) }) },
            window = window?.let { w -> w.copy(messages = w.messages.filterNot { it.after(fromId - 1) }, newer = w.newer?.takeIf { it < fromId }) }
                ?.takeIf { it.messages.isNotEmpty() },
            live = live.copy(items = left),
            since = since?.coerceAtMost(fromId - 1),
            open = emptyList(),
            places = places.mapValues { (_, place) -> place.coerceAtMost(fromId - 1) },
            mine = mine.filterKeys { it < fromId },
        )
    }

    // --- the running turn ------------------------------------------------------------------------

    fun started(now: Long): ChatContent {
        if (running) return this
        val turn = copy(running = true, live = live.copy(startedAt = now, thinking = false, stopping = false))
        return if (since != null || newest == null) turn else turn.followed()
    }

    /** The agent did something: [change] says what. It also tells of a turn that began unseen. */
    fun doing(now: Long, change: (TurnActivity) -> TurnActivity): ChatContent = started(now).followed(change)

    private fun followed(change: (TurnActivity) -> TurnActivity) = copy(live = change(live)).placed()

    /** The agent says [text] along the way. */
    fun saying(now: Long, text: String): ChatContent = started(now).run {
        // Told late: the copy shows it already, with the calls it goes before.
        val shown = open.isNotEmpty() && kept?.messages?.lastOrNull { !it.toolCalls.isNullOrEmpty() }?.toBubble()?.text == text
        if (shown) this else followed { it.withIntermediate(text) }
    }

    /** The agent calls a tool: under the calls before it, unless a message from elsewhere came in between. */
    fun calling(now: Long, name: String): ChatContent = started(now).run {
        if (open.any { it.name == name }) return this
        val place = live.items.lastOrNull()?.let { places[it.key] }
        val apart = place != null && kept?.messages.orEmpty().any { it.role == "user" && it.after(place) && it.id !in mine }
        // The calls of a message start once the ones of the message before it ended.
        copy(open = emptyList()).followed { it.withToolStarted(name, apart) }
    }

    /** A call ended: one [open] in the copy, or a live one. */
    fun called(now: Long, name: String, ok: Boolean?): ChatContent = started(now).run {
        val call = open.firstOrNull { it.name == name } ?: return@run followed { it.withToolFinished(name, ok) }
        copy(open = open - call, outcomes = if (ok == null) outcomes else outcomes + (call.ref to ok))
    }

    fun ended(): ChatContent = copy(running = false)

    /** The person asked to stop the running turn, or that request came to nothing. */
    fun stopping(on: Boolean): ChatContent = if (running) copy(live = live.copy(stopping = on)) else this

    // --- sent from here --------------------------------------------------------------------------

    /** [bubble] goes after everything there is, or after the message [place]. */
    fun sent(bubble: ChatBubble, place: Long? = null): ChatContent =
        copy(live = live.copy(items = live.items + bubble), places = if (place == null) places else places + (bubble.key to place)).placed()

    /** The server took the message [key]: as [id], when it says it. */
    fun taken(key: String, id: Long?, joined: Boolean = false): ChatContent =
        copy(sentIds = if (id == null) sentIds else sentIds + (key to id)).let { if (joined) it.acknowledged(key, null) else it }

    /** The message [key] is not shown as sent any more, unless the copy holds it. */
    fun unsent(key: String): ChatContent =
        if (key in confirmedKeys()) this else copy(live = live.copy(items = live.items.filterNot { it.key == key }))

    /** The agent took the message [key] (with the server's [id], if it has one) into the running turn. */
    fun acknowledged(key: String, id: Long?): ChatContent = copy(
        live = live.copy(items = live.items.map { if (it.key == key) it.copy(acknowledged = true) else it }),
        mine = mine.mapValues { (_, own) -> if (own.key == key) own.copy(acknowledged = true) else own }
            .let { if (id == null || id in it) it else it + (id to Mine(key, true)) },
    )

    /** Notes which messages sent from here the copy holds by now. */
    fun settled(): ChatContent {
        val confirmed = confirmedKeys()
        val waiting = live.items.filter { it.role == ChatRole.USER && it.key !in confirmed }
        if (waiting.isEmpty() || kept == null) return this
        val theirs = kept.messages.filter { it.role == "user" && it.id !in mine }.mapNotNull { it.toBubble() }.toMutableList()
        val found = waiting.mapNotNull { sent ->
            theirs.firstOrNull { sent.isIn(it) }?.let { row ->
                theirs -= row
                row.id!! to Mine(sent.key, sent.acknowledged)
            }
        }
        return if (found.isEmpty()) this else copy(mine = mine + found)
    }

    /** Whether [row] is the server's copy of this message: by its id, or by its text when the server gives none. */
    private fun ChatBubble.isIn(row: ChatBubble): Boolean {
        val id = sentIds[key]
        return when {
            clientMessageId != null && row.clientMessageId != null -> clientMessageId == row.clientMessageId
            id != null -> id == row.id
            else -> row.id!! > (places[key] ?: 0) && text == row.text && voice == row.voice
        }
    }

    private fun confirmedKeys() = mine.values.map { it.key }.toSet()

    private fun placed(): ChatContent {
        val now = newest ?: Long.MAX_VALUE
        return copy(places = live.items.associate { it.key to (places[it.key] ?: now) })
    }

    // --- on screen --------------------------------------------------------------------------------

    fun shown(): Shown {
        val turn = if (since == null) emptyList() else kept?.messages.orEmpty().filter { it.after(since) }
        // Where the copy holds a step, that is its place, whenever the event came.
        val rowOf = mutableMapOf<String, Long>()
        val liveRows = mutableMapOf<Long, LiveRow>()
        val texts = turn.filter { !it.toolCalls.isNullOrEmpty() }.associate { it.id to it.toBubble()?.text }
        val followed = live.withToolDetail(turn) { call ->
            rowOf.getOrPut(call.key) { call.id }
            val before = live.items.takeWhile { it.key != call.key }.lastOrNull { it.role != ChatRole.USER }
            // Its text may come a bit different live (the paths in it), but never be another message's.
            val said = call.position == 0 && before?.role == ChatRole.AGENT && (before.text == texts[call.id] || before.text !in texts.values)
            if (said) rowOf[before!!.key] = call.id
            val row = liveRows[call.id] ?: LiveRow()
            liveRows[call.id] = LiveRow(row.calls + call.call, row.said || said)
        }
        val said = history.of(rows, liveRows, running, outcomes).map { bubble ->
            if (bubble.role == ChatRole.TOOLS) return@map groupKeys[bubble.key]?.let { bubble.copy(key = it) } ?: bubble
            mine[bubble.id]?.let { bubble.copy(key = it.key, acknowledged = it.acknowledged) } ?: bubble
        }
        val stored = if (since == null) emptySet() else said.filter { it.role == ChatRole.AGENT && it.after(since) }.map { it.text }.toSet()
        val confirmed = confirmedKeys()
        fun ChatBubble.isStored() = when (role) {
            ChatRole.USER -> key in confirmed
            ChatRole.AGENT -> text in stored
            ChatRole.TOOLS -> false
        }
        val messages = said.toMutableList()
        val last = mutableListOf<ChatBubble>()
        if (newer != null) {
            // Newer history is still to be paged in: the steps would land out of order, and come with it.
            last += followed.items.filter { !it.isStored() && (running || it.role == ChatRole.USER) }
        } else {
            // Each one goes after the one before it, whether that one is live or in the copy already.
            var from = 0
            for (bubble in followed.items) {
                if (bubble.isStored()) {
                    val row = messages.indexOfFirst { if (bubble.role == ChatRole.USER) it.key == bubble.key else it.after(since) && it.text == bubble.text }
                    from = maxOf(from, row + 1)
                    continue
                }
                val place = rowOf[bubble.key] ?: places[bubble.key] ?: Long.MAX_VALUE
                val at = (from until messages.size).firstOrNull { index -> messages[index].id?.let { it > place } == true }
                if (at == null) {
                    last += bubble
                } else {
                    messages.add(at, bubble)
                    from = at + 1
                }
            }
        }
        return if (running) Shown(messages, followed.copy(items = last)) else Shown(messages + last, null)
    }
}

/** A kept message that shows live: which of its [calls], and whether what the agent [said] with them does. */
internal data class LiveRow(val calls: Set<Int> = emptySet(), val said: Boolean = false)

/** The bubbles of the kept rows, worked out again only when those change: the agent's writing changes far more often. */
internal class HistoryBubbles {
    private var rows: List<Message>? = null
    private var live = emptyMap<Long, LiveRow>()
    private var running = false
    private var outcomes = emptyMap<CallRef, Boolean>()
    private var bubbles = emptyList<ChatBubble>()

    /** What shows [live] is left out. */
    fun of(rows: List<Message>, live: Map<Long, LiveRow>, running: Boolean, outcomes: Map<CallRef, Boolean>): List<ChatBubble> {
        if (rows != this.rows || live != this.live || running != this.running || outcomes != this.outcomes) {
            val ended = if (live.isEmpty()) emptySet() else rows.endedCalls()
            bubbles = rows.map { row -> live[row.id]?.let { row.besides(it.calls, it.said, ended) } ?: row }.toTrail(running, outcomes) { it.toBubble() }
            this.rows = rows
            this.live = live
            this.running = running
            this.outcomes = outcomes
        }
        return bubbles
    }
}

private fun Message.after(id: Long) = this.id != null && this.id!! > id
private fun ChatBubble.after(id: Long?) = id != null && this.id != null && this.id > id

/** Oldest first, only what a person reads: their messages and the agent's answers. */
internal fun List<Message>.bubbles(): List<ChatBubble> = toTrail { it.toBubble() }

private fun Message.toBubble(): ChatBubble? {
    val role = when (role) {
        "user" -> ChatRole.USER
        "assistant" -> ChatRole.AGENT
        else -> return null
    }
    if (content.isBlank() && attachments.isEmpty()) return null
    val key = id?.let { "m$it" } ?: "t$timestamp-${content.hashCode()}"
    val sentAt = parseServerTime(timestamp)
    if (role == ChatRole.AGENT) {
        // A message with files (send_file) carries their `@…` lines: the caption goes with the files.
        // An answer that only echoes them (no files of its own) drops them: its files are shown already.
        val files = AgentFileBody.parse(content)
        val caption = files.caption.takeIf { attachments.isNotEmpty() }
        return ChatBubble(key, role, files.text, attachments, id = id, sentAt = sentAt, caption = caption, filePaths = files.paths)
    }
    val body = MessageBody.parse(content)
    return ChatBubble(key, role, body.text, attachments, clientMessageId = clientMessageId, id = id, voice = body.voice, transcription = body.transcription, sentAt = sentAt)
}
