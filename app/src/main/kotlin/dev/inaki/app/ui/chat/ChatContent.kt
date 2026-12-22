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
     * The newest message there was when [live] began to be followed: the steps the copy holds after
     * it are the ones [live] shows, so they are not shown again. Null: nothing is followed.
     */
    private val since: Long? = null,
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
        copy(kept = now, since = since ?: if (kept == null && running) now.newest ?: 0 else null)

    /**
     * The copy is up to date, so its rows take the place of the steps shown live until now. Only what
     * the agent is still writing stays: the server stores it when it is whole.
     */
    fun fromCopy(): ChatContent {
        val lastCall = live.items.indexOfLast { it.role == ChatRole.TOOLS }
        val said = if (since == null) emptySet() else kept?.messages.orEmpty().filter { it.after(since) }.mapNotNull { it.toBubble()?.text }.toSet()
        val confirmed = confirmedKeys()
        val left = live.items.filterIndexed { index, bubble ->
            when (bubble.role) {
                ChatRole.USER -> bubble.key !in confirmed
                ChatRole.AGENT -> running && index > lastCall && bubble.text !in said
                ChatRole.TOOLS -> false
            }
        }
        return copy(live = live.copy(items = left), since = if (running) newest ?: 0 else null, places = places.filterKeys { key -> left.any { it.key == key } })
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
            places = places.mapValues { (_, place) -> place.coerceAtMost(fromId - 1) },
            mine = mine.filterKeys { it < fromId },
        )
    }

    // --- the running turn ------------------------------------------------------------------------

    fun started(now: Long): ChatContent =
        if (running) this else copy(running = true, live = live.copy(startedAt = now, thinking = false), since = since ?: newest)

    /** The agent did something: [change] says what. It also tells of a turn that began unseen. */
    fun doing(now: Long, change: (TurnActivity) -> TurnActivity): ChatContent = started(now).let { it.copy(live = change(it.live)).placed() }

    /** The agent calls a tool: under the calls before it, unless a message from elsewhere came in between. */
    fun calling(now: Long, name: String): ChatContent {
        val place = live.items.lastOrNull()?.let { places[it.key] }
        val apart = place != null && kept?.messages.orEmpty().any { it.role == "user" && it.after(place) && it.id !in mine }
        return doing(now) { it.withToolStarted(name, apart) }
    }

    fun ended(): ChatContent = copy(running = false)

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
        val said = history.of(rows, since, running).map { bubble ->
            mine[bubble.id]?.let { bubble.copy(key = it.key, acknowledged = it.acknowledged) } ?: bubble
        }
        val turn = if (since == null) emptyList() else kept?.messages.orEmpty().filter { it.after(since) }
        // Where the copy holds a step, that is its place, whenever the event came.
        val rowOf = mutableMapOf<String, Long>()
        val followed = live.withToolDetail(turn) { key, id -> rowOf[key] = id }
        for (step in turn.filter { !it.toolCalls.isNullOrEmpty() && it.content.isNotBlank() }) {
            followed.items.firstOrNull { it.role == ChatRole.AGENT && it.key !in rowOf && it.text == step.toBubble()?.text }?.let { rowOf[it.key] = step.id!! }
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

/** The bubbles of the kept rows, worked out again only when those change: the agent's writing changes far more often. */
internal class HistoryBubbles {
    private var rows: List<Message>? = null
    private var since: Long? = null
    private var running = false
    private var bubbles = emptyList<ChatBubble>()

    /** The calls after [since] are left out: they show live. */
    fun of(rows: List<Message>, since: Long?, running: Boolean): List<ChatBubble> {
        if (rows !== this.rows || since != this.since || running != this.running) {
            val steps = { row: Message -> since != null && row.after(since) && row.role == "assistant" && !row.toolCalls.isNullOrEmpty() }
            bubbles = rows.filterNot(steps).toTrail(running) { it.toBubble() }
            this.rows = rows
            this.since = since
            this.running = running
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
