package dev.inaki.desktop

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl
import okhttp3.MultipartReader
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import okio.BufferedSink
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** An Iñaki server with its own certificate that pairs whoever brings [token]. */
class FakeServer(private val token: String = "ABCD-EFGH") : AutoCloseable {
    private val certificate = HeldCertificate.Builder().addSubjectAlternativeName("harness.invalid").build()
    val requests = CopyOnWriteArrayList<RecordedRequest>()

    private val web = MockWebServer().apply {
        useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory())
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                if (down) return json(503, """{"error":"no_disponible","detalle":"no"}""")
                return turnedAway() ?: answer(request).also { answered += request.url.encodedPath }
            }
        }
        start()
    }

    val url: String get() = "https://${web.hostName}"
    val port: Int get() = web.port

    /** The requests that carried the token to register, however many tries. */
    val pairings get() = requests.filter { it.url.encodedPath == "/v1/pair" }

    /** What `GET /v1/sessions` lists, by id. */
    val sessions = ConcurrentHashMap<String, String>()

    /** What was said in each session, oldest first: the id of each message and the message. */
    private val said = ConcurrentHashMap<String, CopyOnWriteArrayList<Pair<Long, String>>>()

    /** The most messages in one page. */
    @Volatile
    var pageSize = 100

    /** What a sent message is answered instead of being taken: a status and an error. */
    @Volatile
    var refusal: Pair<Int, String>? = null

    /** Why voice notes are kept without an answer. */
    @Volatile
    var voiceWarning: String? = null

    /** Holds the answer to a sent message until it is counted down. */
    @Volatile
    var sendingHeld: CountDownLatch? = null

    /** Holds the answer to who listens to the server until it is counted down: the rest is served. */
    @Volatile
    var listeningHeld: CountDownLatch? = null

    /** A turn runs: what is sent waits for the agent to read it, and can be taken back until [read]. */
    @Volatile
    var busy = false
    var agents = AGENTS

    /** What the user may do: with `operator`, all the commands. */
    @Volatile
    var role = "usuario"

    /** How many messages of a session the agent has not learned: deleting it asks what to do with them. */
    @Volatile
    var unlearned = 0

    /** What a deletion is answered instead of being done: a status and an error. */
    @Volatile
    var deletionRefusal: Pair<Int, String>? = null

    /** The agent reads what waited for it; the app may not be [told] yet. */
    fun read(session: String, told: Boolean = true) {
        val waiting = said[session].orEmpty().filter { QUEUED in it.second }
        said[session]?.replaceAll { (id, message) -> id to message.replace(QUEUED, "") }
        if (!told) return
        val ids = waiting.map { Json.parseToJsonElement(it.second).jsonObject.getValue("client_message_id").jsonPrimitive.content }
        say("messages.taken", """{"session_id":"$session","ids":${waiting.map { it.first }},"client_message_ids":[${ids.joinToString { "\"$it\"" }}]}""")
    }

    /** Takes back what the agent has not read, or nothing when it read the first one. */
    private fun withdraw(session: String, asked: List<String>): MockResponse {
        fun row(id: String) = said[session].orEmpty().firstOrNull { "\"$id\"" in it.second }
        if (row(asked.first())?.let { QUEUED in it.second } == false) return json(409, """{"error":"mensaje_entregado","detalle":"no"}""")
        val back = asked.filter { row(it) != null }
        val rows = back.map { row(it)!! }
        said[session]?.removeAll(rows)
        val ids = back.joinToString { "\"$it\"" }
        if (rows.isNotEmpty()) say("messages.withdrawn", """{"session_id":"$session","ids":${rows.map { it.first }},"client_message_ids":[$ids]}""")
        return json(200, """{"retirados":[$ids]}""")
    }

    /** The messages that were sent here, whatever the answer. */
    val sent get() = requests.filter { it.method == "POST" && it.url.encodedPath.endsWith("/messages") }

    /** Adds a message to a session, with the [more] fields a tool call or its result has. */
    fun write(session: String, role: String, text: String, more: String = "", at: String = "2026-01-02T10:00:00Z"): Long {
        val id = nextId.incrementAndGet()
        val content = JsonPrimitive(text)
        said.getOrPut(session, ::CopyOnWriteArrayList) +=
            id to """{"id":$id,"role":"$role","content":$content,"timestamp":"$at"$more}"""
        return id
    }

    /** Adds a message and tells the ones that are listening. */
    fun arrive(session: String, role: String, text: String, more: String = "") {
        val id = write(session, role, text, more)
        say("message.created", """{"session_id":"$session","message":${said.getValue(session).first { it.first == id }.second}}""", seq = id)
    }

    /** The most files in one page of the library. */
    @Volatile
    var filesPageSize = 50

    /** What `GET /v1/files` answers instead of the files: a status and an error. */
    @Volatile
    var filesRefusal: Pair<Int, String>? = null

    /** `GET /v1/files`: the files of the messages, with the filters and the order it is asked for. */
    private fun library(asked: HttpUrl): String {
        val all = said.flatMap { (session, messages) ->
            messages.flatMap { (id, message) ->
                val whole = Json.parseToJsonElement(message).jsonObject
                val origin = if (whole.getValue("role").jsonPrimitive.content == "user") "usuario" else "agente"
                whole["adjuntos"]?.jsonArray.orEmpty().map {
                    JsonObject(mapOf("origen" to JsonPrimitive(origin)) + it.jsonObject + mapOf("session_id" to JsonPrimitive(session), "mensaje_id" to JsonPrimitive(id), "creado" to whole.getValue("timestamp")))
                }
            }
        }
        fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content
        fun kind(mime: String) = mime.substringBefore('/').takeIf { it in setOf("image", "video", "audio") } ?: "document"
        val origin = mapOf("user" to "usuario", "agent" to "agente")[asked.queryParameter("origin")]
        val found = all
            .filter { file -> asked.queryParameter("session_id")?.let { it == file.text("session_id") } ?: true }
            .filter { file -> asked.queryParameter("kind")?.let { it == kind(file.text("mime")) } ?: true }
            .filter { file -> origin == null || origin == file.text("origen") }
            .filter { file -> file.text("nombre").contains(asked.queryParameter("q").orEmpty(), ignoreCase = true) }
            .sortedWith(compareBy({ it.text("creado") }, { it.text("mensaje_id").toLong() }))
            .let { if (asked.queryParameter("order") == "oldest") it else it.reversed() }
        val from = (asked.queryParameter("after_file") ?: asked.queryParameter("before"))?.let { last -> found.indexOfFirst { it.text("file_id") == last } + 1 } ?: 0
        val page = found.drop(from).take(asked.queryParameter("limit")?.toInt() ?: filesPageSize)
        val next = page.lastOrNull()?.text("file_id")?.takeIf { from + page.size < found.size }
        return """{"ficheros":[${page.joinToString()}],"siguiente":${next?.let { "\"$it\"" }}}"""
    }

    /** A page as the server cuts it, the newest message first. */
    private fun page(session: String, before: Long?, after: Long?, limit: Int?): String {
        val all = said[session].orEmpty()
        val size = minOf(limit ?: pageSize, pageSize)
        val there = all.filter { (id, _) -> (before == null || id < before) && (after == null || id > after) }
        val page = if (after != null) there.take(size) else there.takeLast(size)
        val older = page.firstOrNull()?.first?.takeIf { first -> all.any { it.first < first } }
        val newer = page.lastOrNull()?.first?.takeIf { last -> after != null && all.any { it.first > last } }
        return """{"mensajes":[${page.reversed().joinToString { it.second }}],"siguiente":$older,"recientes":$newer}"""
    }

    /** What `GET /v1/files/{id}` gives, by file id, which is also the thumbnail of a picture. */
    val files = ConcurrentHashMap<String, ByteArray>()

    private val nextId = AtomicLong()

    /** Out of reach: its streams end and nothing is answered. */
    @Volatile
    var down = false

    /** The streams open before this many changes say nothing more, as after a sleep: only a new one works. */
    private val silenced = AtomicLong()

    /** The open streams go silent without ending. */
    fun silence() {
        silenced.incrementAndGet()
    }

    /** How many requests it takes in each [window], turning away the rest; null for all of them. */
    @Volatile
    var limit: Int? = null

    /** The server's is a minute. */
    @Volatile
    var window = 60_000L

    private val taken = ArrayDeque<Long>()

    /** The paths of the requests it took. */
    val answered = CopyOnWriteArrayList<String>()

    /** The requests turned away by [limit]. */
    val turnedAway = AtomicLong()

    /** Counts like the server: over the time gone by, and not the ones it turns away. */
    private fun turnedAway(): MockResponse? = synchronized(taken) {
        val limit = limit ?: return null
        val now = System.nanoTime() / 1_000_000
        while (taken.isNotEmpty() && now - taken.first() >= window) taken.removeFirst()
        if (taken.size < limit) {
            taken += now
            return null
        }
        turnedAway.incrementAndGet()
        json(429, """{"error":"limite_excedido","detalle":"no"}""", "Retry-After" to "${(window - (now - taken.first())) / 1_000 + 1}")
    }

    /** Holds the answer to a pairing until it is counted down. */
    @Volatile
    var pairingHeld: CountDownLatch? = null

    private val events = LinkedBlockingQueue<String>()

    /** How many times somebody started to listen. */
    val listening = AtomicLong()

    @Volatile
    private var closed = false

    fun session(id: String, title: String?, unread: Int = 0, kind: String = "persistente", updated: String = "2026-01-02T10:00:00Z") =
        """{"session_id":"$id","agent_id":"atlas","tipo":"$kind","titulo":${title?.let { "\"$it\"" }},"creada":"2026-01-01T10:00:00Z","actualizada":"$updated","no_leidos":$unread}"""

    /** Sends an event by the open stream, with its [seq] if it is one the server keeps. */
    fun say(type: String, data: String, seq: Long? = null) {
        events += "${seq?.let { "id: $it\n" }.orEmpty()}event: $type\ndata: $data\n\n"
    }

    /** The photo of each agent, by its id. */
    val avatars = ConcurrentHashMap<String, ByteArray>()

    /** What a photo is answered instead of being kept: a status and an error. */
    @Volatile
    var avatarRefusal: Pair<Int, String>? = null

    /** The instructions of each session. */
    val instructions = ConcurrentHashMap<String, String>()

    /** Whether it knows `/backup`: an older one gives it to the agent. */
    @Volatile
    var knowsBackup = true

    /** Whether it knows `run_on_user_computer`. */
    @Volatile
    var knowsCommands = true

    /** The tools each agent was last given on the app's computer. */
    @Volatile
    var toolsGiven: Map<String, List<String>>? = null

    /** The devices of the user, as `GET /v1/devices` lists them; null for a server that does not. */
    @Volatile
    var devices: String? = null

    /** Whether it lets the user remove them, as newer servers do. */
    @Volatile
    var removesDevices = false

    /** What other operators share, as the same list has it. */
    @Volatile
    var sharedDevices = ""

    /** The devices it was asked to remove. */
    val removedDevices = CopyOnWriteArrayList<String>()

    /** The devices chosen in each session. */
    val chosenDevices = ConcurrentHashMap<String, List<String>>()

    private fun sessionDevices(request: RecordedRequest): MockResponse {
        val id = request.url.pathSegments[2]
        if (request.method == "PUT") chosenDevices[id] = Json.parseToJsonElement(request.body!!.utf8()).jsonObject.getValue("device_ids").jsonArray.map { it.jsonPrimitive.content }
        return json(200, """{"device_ids":[${chosenDevices[id].orEmpty().joinToString { "\"$it\"" }}]}""")
    }

    /** What the app answered to each call, by its id. */
    val toolAnswers = CopyOnWriteArrayList<Pair<String, JsonObject>>()

    /** What the app last said of its computer. */
    @Volatile
    var announced: JsonObject? = null

    private fun agentTools(request: RecordedRequest): MockResponse {
        val said = Json.parseToJsonElement(request.body!!.utf8()).jsonObject.also { announced = it }
        val given = said.getValue("agents").jsonObject
            .mapValues { (_, grant) -> grant.jsonObject.getValue("tools").jsonArray.map { it.jsonPrimitive.content } }
        toolsGiven = given
        val taken = if (knowsCommands) given else emptyMap()
        return json(200, """{"agents":{${taken.entries.joinToString { (id, tools) -> """"$id":{"tools":[${tools.joinToString { "\"$it\"" }}],"shared_with_operators":false}""" }}},"ignored":{"agents":[]}}""")
    }

    /** An agent asks the app's computer to run [command], for the other operator [by] when it says one. */
    fun askToRun(id: String, command: String, agent: String = "atlas", wait: Long = 250, by: String? = null) = say(
        "device.tool_call",
        """{"call_id":"$id","tool":"run_on_user_computer","args":{"command":${JsonPrimitive(command)},"timeout":120},"agent":{"id":"$agent","name":"Atlas"}${by?.let { ""","requested_by":{"id":"x","name":"$it"}""" }.orEmpty()},"expires_at":"${java.time.Instant.now().plusSeconds(wait)}"}""",
    )

    /** An agent asks for the screen of the app's computer. */
    fun askForScreen(id: String) = say(
        "device.tool_call",
        """{"call_id":"$id","tool":"take_screenshot","args":{},"agent":{"id":"atlas","name":"Atlas"},"expires_at":"${java.time.Instant.now().plusSeconds(120)}"}""",
    )

    /** The pictures that answered, by the id of the call. */
    val pictures = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    private fun version(photo: ByteArray) = "%012x".format(photo.contentHashCode().toLong() and 0xffffffffL)

    /** The [agents], each with the version of its photo. */
    private fun agents() = Json.parseToJsonElement(agents).jsonArray.joinToString(",", "[", "]") { agent ->
        val photo = avatars[agent.jsonObject.getValue("id").jsonPrimitive.content]
        JsonObject(agent.jsonObject + ("avatar" to JsonPrimitive(photo?.let(::version)))).toString()
    }

    private fun avatar(request: RecordedRequest): MockResponse {
        val id = request.url.pathSegments[2]
        return when (request.method) {
            "GET" -> avatars[id]?.let { MockResponse.Builder().code(200).addHeader("ETag", "\"${version(it)}\"").body(Buffer().write(it)).build() } ?: json(404, """{"error":"sin_avatar","detalle":"no"}""")
            "PUT" -> avatarRefusal?.let { (status, error) -> json(status, """{"error":"$error","detalle":"no"}""") } ?: request.body!!.toByteArray().let {
                avatars[id] = it
                json(200, """{"avatar":"${version(it)}"}""")
            }
            else -> json(204, "").also { avatars -= id }
        }
    }

    /** What was sent to ephemeral conversations, as it came. */
    val turns = CopyOnWriteArrayList<String>()

    /** The ephemeral conversations that were closed. */
    val closedTurns = CopyOnWriteArrayList<String>()
    private val turnEvents = LinkedBlockingQueue<Pair<String, String>>()
    private val turnRuns = AtomicBoolean()

    /** Tells the running ephemeral turn something: `final` and `turn.failed` end it, and `cut` breaks it. */
    fun turn(type: String, data: String = "{}") {
        turnEvents += type to data
    }

    /** Ends the ephemeral turn: [asked] was answered with [reply]. */
    fun answerTurn(asked: String, reply: String, title: String? = null) = turn(
        "final",
        """{"respuesta":"$reply","mensajes_nuevos":[{"role":"user","content":"$asked","timestamp":"2026-01-02T10:00:00Z"},{"role":"assistant","content":"$reply","timestamp":"2026-01-02T10:00:01Z"}],"estado":{"sticky_tools":{"n":1}},"titulo":${title?.let { "\"$it\"" }}}""",
    )

    private fun ephemeralTurn(request: RecordedRequest): MockResponse {
        turns += request.body!!.utf8()
        val joins = !turnRuns.compareAndSet(false, true)
        return MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body(
            object : MockResponseBody {
                override val contentLength = -1L

                override fun writeTo(sink: BufferedSink) {
                    if (joins) {
                        sink.writeUtf8("event: inflight.ack\ndata: {}\n\n").flush()
                        return
                    }
                    try {
                        sink.writeUtf8("event: turn.started\ndata: {}\n\n").flush()
                        while (!closed) {
                            val (type, data) = turnEvents.poll(50, TimeUnit.MILLISECONDS) ?: run {
                                sink.writeUtf8(": \n\n").flush()
                                null
                            } ?: continue
                            if (type == "cut") return
                            sink.writeUtf8("event: $type\ndata: $data\n\n").flush()
                            if (type == "final" || type == "turn.failed") return
                        }
                    } catch (_: IOException) {
                        // The app went away, or stopped it.
                    } finally {
                        turnRuns.set(false)
                    }
                }
            },
        ).build()
    }

    /** The event stream: open until the server closes, with what [say] gives it. */
    private fun stream() = MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body(
        object : MockResponseBody {
            override val contentLength = -1L

            override fun writeTo(sink: BufferedSink) {
                val opened = silenced.get()
                val mine = synchronized(events) { listening.incrementAndGet() }
                try {
                    while (!closed && !down && listening.get() == mine) {
                        if (silenced.get() == opened) {
                            // One left behind by an app that closed takes a while to know. It must not take what is for the
                            // next one, not even if that one came while it waited: looking and taking are one step.
                            val event = synchronized(events) { if (listening.get() == mine) events.poll() else null }
                            sink.writeUtf8(event ?: ": \n\n").flush()
                            if (event != null) continue
                        }
                        Thread.sleep(20)
                    }
                } catch (_: IOException) {
                    // The app went away.
                }
            }
        },
    ).build()

    private fun answer(request: RecordedRequest): MockResponse = when {
        request.method == "HEAD" -> json(401, "{}")
        request.url.encodedPath == "/v1/pair" ->
            pairingHeld?.await().let { if (token in request.body!!.utf8()) json(200, """{"token_dispositivo":"device-tok","device_id":"dev1","usuario":$USER,"agentes":${agents()}}""")
            else json(401, """{"error":"token_invalido","detalle":"no"}""") }
        request.headers["Authorization"] != "Bearer device-tok" -> json(401, """{"error":"token_invalido","detalle":"no"}""")
        request.url.encodedPath == "/v1/me" -> json(200, """{"usuario":${USER.replace("usuario", role)},"agentes":${agents()},"capacidades":["client_message_id","message_queue"${if (devices != null) ""","device_toolsets"""" else ""}${if (removesDevices) ""","device_removal"""" else ""}]}""")
        request.url.encodedPath == "/v1/events" -> run { listeningHeld?.await(); stream() }
        request.url.encodedPath == "/v1/sessions" && request.method == "POST" -> {
            sessions["created"] = session("created", null, updated = "2026-01-03T10:00:00Z")
            say("session.created", """{"session":${sessions["created"]}}""")
            json(201, """{"sesion":${sessions["created"]}}""")
        }
        request.url.encodedPath == "/v1/sessions" -> json(200, """{"sesiones":[${sessions.values.joinToString()}]}""")
        request.url.encodedPath.endsWith("/messages") && request.method == "GET" -> json(
            200,
            page(
                request.url.pathSegments[2],
                request.url.queryParameter("before")?.toLong(),
                request.url.queryParameter("after")?.toLong(),
                request.url.queryParameter("limit")?.toInt(),
            ),
        )
        request.url.encodedPath.endsWith("/messages") -> run { sendingHeld?.await(); refusal }?.let { (status, error) -> json(status, """{"error":"$error","detalle":"no"}""") } ?: run {
            val (text, attached) = request.message()
            val session = request.url.pathSegments[2]
            Regex("\"rebobinar_desde\":(\\d+)").find(request.body!!.utf8())?.groupValues?.get(1)?.toLong()?.let { from ->
                said[session]?.removeAll { it.first >= from }
                say("messages.truncated", """{"session_id":"$session","desde_id":$from}""")
            }
            val mine = Regex("\"client_message_id\":\"[^\"]+\"").find(request.body!!.utf8())?.value?.let { ",$it" }.orEmpty()
            val waits = if (busy) QUEUED else ""
            if (knowsBackup && text.startsWith("/backup")) return json(200, """{"estado":"comando","mensaje_id":${write(session, "user", text)}}""")
            json(202, """{"estado":"${if (busy) "encolado" else "iniciado"}"$waits,"mensaje_id":${write(session, "user", text, attached + mine + waits)}${voiceWarning?.let { ""","aviso":"$it"""" }.orEmpty()}}""")
        }
        request.url.encodedPath.startsWith("/v1/devices/") && request.method == "DELETE" && removesDevices -> {
            removedDevices += request.url.pathSegments[2]
            MockResponse.Builder().code(204).build()
        }
        request.url.encodedPath == "/v1/devices" && devices != null -> json(200, """{"devices":[$devices],"shared_devices":[$sharedDevices]}""")
        request.url.encodedPath.startsWith("/v1/sessions/") && request.url.encodedPath.endsWith("/devices") -> sessionDevices(request)
        request.url.encodedPath.endsWith("/avatar") -> avatar(request)
        request.url.encodedPath.endsWith("/instructions") -> request.url.pathSegments[2].let { id ->
            if (request.method == "PUT") instructions[id] = Json.parseToJsonElement(request.body!!.utf8()).jsonObject.getValue("instrucciones").jsonPrimitive.content
            json(200, """{"instrucciones":${JsonPrimitive(instructions[id].orEmpty())}}""")
        }
        request.url.encodedPath == "/v1/ephemeral/turn" -> ephemeralTurn(request)
        request.method == "DELETE" && request.url.encodedPath.startsWith("/v1/ephemeral/") -> json(200, "{}").also { closedTurns += request.url.pathSegments[2] }
        request.url.encodedPath.endsWith("/withdraw") -> withdraw(request.url.pathSegments[2], Regex("\"([^\"]+)\"").findAll(request.body!!.utf8()).map { it.groupValues[1] }.drop(1).toList())
        request.method == "DELETE" -> deletionRefusal?.let { (status, error) -> json(status, """{"error":"$error","detalle":"no"}""") } ?: run {
            val asked = request.url.queryParameter("consolidar")
            if (unlearned > 0 && asked == null) return json(409, """{"error":"sin_consolidar","detalle":"no","pendientes":$unlearned}""")
            val id = request.url.pathSegments[2]
            sessions -= id
            said -= id
            say("session.deleted", """{"session_id":"$id"}""")
            json(200, """{"consolidado":${asked == "si"}}""")
        }
        request.url.encodedPath == "/v1/files" -> filesRefusal?.let { (status, error) -> json(status, """{"error":"$error","detalle":"no"}""") } ?: json(200, library(request.url))
        request.url.encodedPath.startsWith("/v1/files/") -> files[request.url.pathSegments[2]]
            ?.let { MockResponse.Builder().code(200).addHeader("Content-Type", "application/octet-stream").body(Buffer().write(it)).build() }
            ?: json(404, """{"error":"fichero_no_encontrado","detalle":"no"}""")
        request.url.encodedPath == "/v1/device/toolset" -> agentTools(request)
        request.url.encodedPath.startsWith("/v1/device/tool-calls/") && request.url.encodedPath.endsWith("/image") ->
            MockResponse.Builder().code(204).build().also { pictures[request.url.pathSegments[3]] = request.body!!.toByteArray() }
        request.url.encodedPath.startsWith("/v1/device/tool-calls/") -> json(200, "{}").also { toolAnswers += request.url.pathSegments[3] to Json.parseToJsonElement(request.body!!.utf8()).jsonObject }
        request.url.encodedPath.endsWith("/cancel") -> json(200, """{"cancelado":true}""")
        request.url.encodedPath.endsWith("/read") -> json(200, """{"no_leidos":0}""")
        request.method == "PATCH" -> {
            val id = request.url.pathSegments[2]
            val title = Regex("\"titulo\":\"([^\"]*)\"").find(request.body!!.utf8())!!.groupValues[1]
            sessions[id] = session(id, title)
            json(200, """{"sesion":${sessions[id]}}""")
        }
        request.url.encodedPath.endsWith("/unread") -> json(200, """{"no_leidos":${if ("true" in request.body!!.utf8()) 1 else 0}}""")
        else -> json(404, """{"error":"no_encontrado","detalle":"no"}""")
    }

    /** What was sent: its text, and its files as the server tells them back. It keeps the files in [files]. */
    private fun RecordedRequest.message(): Pair<String, String> {
        val kind = headers["Content-Type"].orEmpty()
        if (!kind.startsWith("multipart/")) return Json.parseToJsonElement(body!!.utf8()).jsonObject.getValue("texto").jsonPrimitive.content to ""
        var text = ""
        val attached = mutableListOf<String>()
        MultipartReader(Buffer().write(body!!), kind.substringAfter("boundary=")).use { reader ->
            while (true) {
                val part = reader.nextPart() ?: break
                val field = part.headers["Content-Disposition"].orEmpty()
                val name = Regex("filename=\"([^\"]*)\"").find(field)?.groupValues?.get(1)
                if (name != null) {
                    val id = "sent-${nextId.incrementAndGet()}"
                    files[id] = part.body.readByteArray()
                    attached += """{"file_id":"$id","nombre":"$name","mime":"${part.headers["Content-Type"]}","tamano":${files.getValue(id).size}}"""
                    if ("name=\"voz\"" in field) text = "@audio $name (audio/wav) at file:$id\n@transcription: what was said"
                } else if ("\"texto\"" in field) {
                    text = part.body.readUtf8()
                }
            }
        }
        return text to ""","adjuntos":[${attached.joinToString()}]"""
    }

    private fun json(status: Int, body: String, vararg headers: Pair<String, String>) =
        MockResponse.Builder().code(status).addHeader("Content-Type", "application/json")
            .apply { headers.forEach { (name, value) -> addHeader(name, value) } }.body(body).build()

    override fun close() {
        closed = true
        pairingHeld?.countDown()
        sendingHeld?.countDown()
        listeningHeld?.countDown()
        web.close()
    }

    private companion object {
        const val QUEUED = ""","entrega":"encolado""""
        const val USER = """{"id":"marta","nombre":"Marta","rol":"usuario"}"""
        const val AGENTS = """[{"id":"atlas","nombre":"Atlas","descripcion":""}]"""
    }
}
