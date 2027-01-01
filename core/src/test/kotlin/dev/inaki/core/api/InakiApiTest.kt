package dev.inaki.core.api

import dev.inaki.core.devicetools.AgentToolGrant
import dev.inaki.core.devicetools.DeviceTool
import dev.inaki.core.devicetools.DeviceToolCatalog
import dev.inaki.core.devicetools.DeviceToolOutcome
import dev.inaki.core.devicetools.DeviceToolset
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InakiApiTest {
    private val server = MockWebServer()
    private lateinit var api: InakiApi
    private var token: String? = "device-token"

    @Before
    fun setUp() {
        server.start()
        api = InakiApi(server.url("/"), OkHttpClient()) { token }
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun respond(code: Int, body: String, vararg headers: Pair<String, String>) {
        val builder = MockResponse.Builder().code(code).body(body)
            .addHeader("Content-Type", "application/json")
        headers.forEach { (k, v) -> builder.setHeader(k, v) }
        server.enqueue(builder.build())
    }

    private fun RecordedRequest.json(): JsonObject =
        Json.parseToJsonElement(body!!.utf8()).jsonObject

    private fun <T> ApiResult<T>.ok(): T {
        assertIs<ApiResult.Ok<T>>(this, "expected Ok, got $this")
        return value
    }

    // --- media library (files list, thumbnails, around/after) ----------------------------

    @Test
    fun `attachment parses origen and stays null when absent`() {
        val withOrigin = InakiApi.JSON.decodeFromString<Attachment>(
            """{"file_id":"f1","nombre":"a.jpg","mime":"image/jpeg","tamano":1,"origen":"agente"}""",
        )
        val without = InakiApi.JSON.decodeFromString<Attachment>(
            """{"file_id":"f1","nombre":"a.jpg","mime":"image/jpeg","tamano":1}""",
        )
        assertEquals("agente", withOrigin.origin)
        assertEquals(FileOrigin.AGENT, withOrigin.fileOrigin)
        assertNull(without.origin)
        assertNull(without.fileOrigin)
    }

    @Test
    fun `listFiles with no filters sends no query parameters and parses the page`() = runTest {
        respond(
            200,
            """{"ficheros":[
                {"file_id":"f2","nombre":"b.png","mime":"image/png","tamano":20,"ancho":10,"alto":5,
                 "origen":"usuario","session_id":"s1","mensaje_id":7,"creado":"2026-12-01T10:00:00+01:00"},
                {"file_id":"f1","nombre":"a.pdf","mime":"application/pdf","tamano":10,
                 "session_id":"s2","mensaje_id":null,"creado":"2026-11-30T23:30:00+00:00"}],
               "siguiente":"abc123"}""",
        )

        val page = api.listFiles(FilesQuery()).ok()

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/v1/files", request.url.encodedPath)
        assertNull(request.url.query)
        assertEquals("Bearer device-token", request.headers["Authorization"])
        assertEquals("abc123", page.next)
        assertEquals(listOf("f2", "f1"), page.files.map { it.fileId })
        val first = page.files[0]
        assertEquals("b.png", first.name)
        assertEquals("image/png", first.mime)
        assertEquals(20L, first.size)
        assertEquals(10, first.width)
        assertEquals(5, first.height)
        assertEquals("usuario", first.origin)
        assertEquals("s1", first.sessionId)
        assertEquals(7L, first.messageId)
        assertEquals("2026-12-01T10:00:00+01:00", first.created)
        assertEquals(java.time.Instant.parse("2026-12-01T09:00:00Z"), first.createdAt)
        assertEquals(FileKind.IMAGE, first.kind)
        val second = page.files[1]
        assertNull(second.origin)
        assertNull(second.messageId)
        assertNull(second.width)
        assertEquals(FileKind.DOCUMENT, second.kind)
    }

    @Test
    fun `listFiles sends every set parameter with the server's names and values`() = runTest {
        respond(200, """{"ficheros":[],"siguiente":null}""")

        val page = api.listFiles(
            FilesQuery(
                sessionId = "s1",
                kind = FileKind.AUDIO,
                origin = FileOrigin.USER,
                q = "ñandú 1",
                before = "cur sor/+=",
                limit = 30,
            ),
        ).ok()

        val url = server.takeRequest().url
        assertEquals("s1", url.queryParameter("session_id"))
        assertEquals("audio", url.queryParameter("kind"))
        assertEquals("user", url.queryParameter("origin"))
        assertEquals("ñandú 1", url.queryParameter("q"))
        assertEquals("cur sor/+=", url.queryParameter("before"))
        assertEquals("30", url.queryParameter("limit"))
        assertEquals(6, url.querySize)
        assertTrue(page.files.isEmpty())
        assertNull(page.next)
    }

    @Test
    fun `listFiles sends oldest first and after_file, and parses whether an item is a voice note`() = runTest {
        respond(
            200,
            """{"ficheros":[
                {"file_id":"v1","nombre":"voice.m4a","mime":"audio/mp4","tamano":20,
                 "session_id":"s1","mensaje_id":7,"creado":"2026-12-01T10:00:00+01:00","voz":true},
                {"file_id":"a1","nombre":"tema.mp3","mime":"audio/mpeg","tamano":10,
                 "session_id":"s1","mensaje_id":8,"creado":"2026-12-01T11:00:00+01:00"}],
               "siguiente":null}""",
        )

        val page = api.listFiles(FilesQuery(sessionId = "s1", order = FilesOrder.OLDEST, afterFile = "f0")).ok()

        val url = server.takeRequest().url
        assertEquals("oldest", url.queryParameter("order"))
        assertEquals("f0", url.queryParameter("after_file"))
        assertEquals(3, url.querySize)
        assertEquals(listOf(true, false), page.files.map { it.voice })
    }

    @Test
    fun `listFiles leaves the default newest first order out of the query`() = runTest {
        respond(200, """{"ficheros":[],"siguiente":null}""")

        api.listFiles(FilesQuery(order = FilesOrder.NEWEST)).ok()

        assertNull(server.takeRequest().url.query)
    }

    @Test
    fun `listFiles omits blank q and maps each kind and origin wire value`() = runTest {
        respond(200, """{"ficheros":[],"siguiente":null}""")
        api.listFiles(FilesQuery(q = "  ")).ok()
        assertNull(server.takeRequest().url.query)

        for ((kind, wire) in listOf(FileKind.IMAGE to "image", FileKind.VIDEO to "video", FileKind.AUDIO to "audio", FileKind.DOCUMENT to "document")) {
            respond(200, """{"ficheros":[],"siguiente":null}""")
            api.listFiles(FilesQuery(kind = kind)).ok()
            assertEquals(wire, server.takeRequest().url.queryParameter("kind"))
        }
        respond(200, """{"ficheros":[],"siguiente":null}""")
        api.listFiles(FilesQuery(origin = FileOrigin.AGENT)).ok()
        assertEquals("agent", server.takeRequest().url.queryParameter("origin"))
    }

    @Test
    fun `listFiles rejects an invalid session id without a request and maps http errors`() = runTest {
        assertEquals(ApiResult.INVALID_REQUEST, assertIs<ApiResult.HttpError>(api.listFiles(FilesQuery(sessionId = "../x"))).error)
        assertEquals(0, server.requestCount)

        respond(422, """{"error":"solicitud_invalida","detalle":"kind"}""")
        assertEquals(422, assertIs<ApiResult.HttpError>(api.listFiles(FilesQuery())).status)
    }

    @Test
    fun `downloadThumbnailTo streams the jpeg from the thumb path with the bearer`() = runTest {
        server.enqueue(MockResponse.Builder().code(200).body("JPEG").addHeader("Content-Type", "image/jpeg").build())
        val target = java.io.File.createTempFile("thumb", ".part").apply { deleteOnExit() }

        val info = api.downloadThumbnailTo("f1", target).ok()

        val request = server.takeRequest()
        assertEquals("/v1/files/f1/thumb", request.url.encodedPath)
        assertEquals("Bearer device-token", request.headers["Authorization"])
        assertEquals(DownloadedFileInfo("image/jpeg", null, 4L), info)
        assertEquals("JPEG", target.readText())
    }

    @Test
    fun `downloadThumbnailTo treats 404 as no thumbnail and leaves the target untouched`() = runTest {
        respond(404, """{"error":"miniatura_no_disponible","detalle":"x"}""")
        respond(404, """{"error":"archivo_no_encontrado","detalle":"x"}""")
        val target = java.io.File.createTempFile("thumb", ".part").apply { deleteOnExit() }

        assertNull(api.downloadThumbnailTo("f1", target).ok())
        assertNull(api.downloadThumbnailTo("f2", target).ok())
        assertEquals(0L, target.length())
    }

    @Test
    fun `downloadThumbnailTo keeps other errors and rejects invalid ids`() = runTest {
        respond(500, """{"error":"interno","detalle":"x"}""")
        val target = java.io.File.createTempFile("thumb", ".part").apply { deleteOnExit() }

        assertEquals(500, assertIs<ApiResult.HttpError>(api.downloadThumbnailTo("f1", target)).status)
        assertEquals(ApiResult.INVALID_REQUEST, assertIs<ApiResult.HttpError>(api.downloadThumbnailTo("../x", target)).error)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `messages with only before keeps the old query and recientes is null`() = runTest {
        respond(200, """{"mensajes":[{"id":40,"role":"user","content":"x"}],"siguiente":40}""")

        val page = api.messages("01J2", before = 43, limit = 3).ok()

        val url = server.takeRequest().url
        assertEquals(2, url.querySize)
        assertEquals("43", url.queryParameter("before"))
        assertEquals("3", url.queryParameter("limit"))
        assertNull(url.queryParameter("around"))
        assertNull(url.queryParameter("after"))
        assertEquals(40L, page.next)
        assertNull(page.recientes)
    }

    @Test
    fun `messages around sends around and parses recientes`() = runTest {
        respond(200, """{"mensajes":[{"id":12,"role":"user","content":"x"}],"siguiente":10,"recientes":12}""")

        val page = api.messages("01J2", limit = 20, around = 11).ok()

        val url = server.takeRequest().url
        assertEquals("11", url.queryParameter("around"))
        assertEquals("20", url.queryParameter("limit"))
        assertNull(url.queryParameter("before"))
        assertNull(url.queryParameter("after"))
        assertEquals(10L, page.next)
        assertEquals(12L, page.recientes)
    }

    @Test
    fun `messages after sends after and a null recientes means the newest was reached`() = runTest {
        respond(200, """{"mensajes":[],"siguiente":null,"recientes":null}""")

        val page = api.messages("01J2", after = 50).ok()

        val url = server.takeRequest().url
        assertEquals("50", url.queryParameter("after"))
        assertNull(url.queryParameter("before"))
        assertNull(page.recientes)
    }

    @Test
    fun `messages refuses before, around and after together without a request`() = runTest {
        for (result in listOf(
            api.messages("01J2", before = 1, around = 2),
            api.messages("01J2", before = 1, after = 2),
            api.messages("01J2", around = 1, after = 2),
        )) {
            assertEquals(ApiResult.INVALID_REQUEST, assertIs<ApiResult.HttpError>(result).error)
        }
        assertEquals(0, server.requestCount)
    }

    // --- pairing and identity ---------------------------------------------------------

    @Test
    fun `pair posts the registration token without authorization and parses the device token`() = runTest {
        respond(
            200,
            """{"token_dispositivo":"tok","device_id":"abcd1234abcd1234",
               "usuario":{"id":"marta","nombre":"Marta","rol":"usuario"},
               "agentes":[{"id":"inaki","nombre":"Iñaki","descripcion":"General"}]}""",
        )

        val paired = api.pair(registrationToken = "reg-123", deviceName = "Pixel 8").ok()

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/pair", request.url.encodedPath)
        assertNull(request.headers["Authorization"])
        assertEquals("reg-123", request.json()["token_registro"]!!.jsonPrimitive.content)
        assertEquals("Pixel 8", request.json()["nombre_dispositivo"]!!.jsonPrimitive.content)
        assertEquals("tok", paired.deviceToken)
        assertEquals("abcd1234abcd1234", paired.deviceId)
        assertEquals(User(id = "marta", name = "Marta", role = "usuario"), paired.user)
        assertEquals(listOf(Agent(id = "inaki", name = "Iñaki", description = "General")), paired.agents)
    }

    @Test
    fun `pair with a used token surfaces token_invalido`() = runTest {
        respond(401, """{"error":"token_invalido","detalle":"El token de registro no existe, venció o ya se usó."}""")

        val result = api.pair("used", "Pixel")

        val error = assertIs<ApiResult.HttpError>(result)
        assertEquals(401, error.status)
        assertEquals("token_invalido", error.error)
        assertEquals("El token de registro no existe, venció o ya se usó.", error.detail)
    }

    @Test
    fun `me sends the device bearer and parses user and agents`() = runTest {
        respond(
            200,
            """{"usuario":{"id":"op","nombre":"Operador","rol":"operator"},
               "agentes":[{"id":"a","nombre":"A","descripcion":""},{"id":"b","nombre":"B","descripcion":"bee"}]}""",
        )

        val me = api.me().ok()

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/v1/me", request.url.encodedPath)
        assertEquals("Bearer device-token", request.headers["Authorization"])
        assertEquals("operator", me.user.role)
        assertEquals(listOf("a", "b"), me.agents.map { it.id })
    }

    @Test
    fun `a call without a stored token reports no_autenticado without touching the network`() = runTest {
        token = null

        val error = assertIs<ApiResult.HttpError>(api.me())

        assertEquals(401, error.status)
        assertEquals(ApiResult.NOT_AUTHENTICATED, error.error)
        assertEquals(0, server.requestCount)
    }

    // --- sessions -----------------------------------------------------------------------

    @Test
    fun `listSessions parses persistent and inbox sessions`() = runTest {
        respond(
            200,
            """{"sesiones":[
                {"session_id":"01J1","agent_id":"inaki","tipo":"bandeja","titulo":"Bandeja",
                 "creada":"2026-12-01T10:00:00+00:00","actualizada":"2026-12-01T11:00:00+00:00",
                 "no_leidos":2,"trabajando":false},
                {"session_id":"01J2","agent_id":"inaki","tipo":"persistente","titulo":null,
                 "creada":"2026-12-01T10:00:00+00:00","actualizada":"2026-12-01T10:00:00+00:00",
                 "no_leidos":0,"trabajando":true,"campo_nuevo":1}]}""",
        )

        val sessions = api.listSessions().ok()

        assertEquals("/v1/sessions", server.takeRequest().url.encodedPath)
        assertEquals(2, sessions.size)
        assertTrue(sessions[0].isInbox)
        assertEquals(2, sessions[0].unread)
        assertNull(sessions[1].title)
        assertTrue(sessions[1].working)
        assertEquals("2026-12-01T10:00:00+00:00", sessions[1].createdAt)
    }

    @Test
    fun `createSession posts the agent and returns the new session`() = runTest {
        respond(
            201,
            """{"sesion":{"session_id":"01J3","agent_id":"inaki","tipo":"persistente","titulo":null,
               "creada":"2026-12-01T10:00:00+00:00","actualizada":"2026-12-01T10:00:00+00:00","no_leidos":0}}""",
        )

        val session = api.createSession("inaki").ok()

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/sessions", request.url.encodedPath)
        assertEquals("inaki", request.json()["agent_id"]!!.jsonPrimitive.content)
        assertEquals("01J3", session.id)
        assertEquals(false, session.working)
    }

    @Test
    fun `renameSession patches the title and maps the inbox conflict`() = runTest {
        respond(
            200,
            """{"sesion":{"session_id":"01J3","agent_id":"inaki","tipo":"persistente","titulo":"Viaje",
               "creada":"2026-12-01T10:00:00+00:00","actualizada":"2026-12-01T10:05:00+00:00","no_leidos":0}}""",
        )
        respond(409, """{"error":"bandeja_no_renombrable","detalle":"La Bandeja tiene un título fijo."}""")

        assertEquals("Viaje", api.renameSession("01J3", "Viaje").ok().title)
        val conflict = assertIs<ApiResult.HttpError>(api.renameSession("01J1", "X"))

        val request = server.takeRequest()
        assertEquals("PATCH", request.method)
        assertEquals("/v1/sessions/01J3", request.url.encodedPath)
        assertEquals("Viaje", request.json()["titulo"]!!.jsonPrimitive.content)
        assertEquals("bandeja_no_renombrable", conflict.error)
    }

    @Test
    fun `sessionInstructions gets the session's own instructions`() = runTest {
        respond(200, """{"session_id":"01J3","instrucciones":"Sé breve."}""")

        assertEquals("Sé breve.", api.sessionInstructions("01J3").ok())

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/v1/sessions/01J3/instructions", request.url.encodedPath)
    }

    @Test
    fun `setSessionInstructions puts the text and returns what the server kept`() = runTest {
        respond(200, """{"session_id":"01J3","instrucciones":"Sé breve."}""")
        respond(404, """{"error":"sesion_no_encontrada","detalle":"La sesión no existe."}""")

        assertEquals("Sé breve.", api.setSessionInstructions("01J3", " Sé breve. ").ok())
        val gone = assertIs<ApiResult.HttpError>(api.setSessionInstructions("nope", "x"))

        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/v1/sessions/01J3/instructions", request.url.encodedPath)
        assertEquals(" Sé breve. ", request.json()["instrucciones"]!!.jsonPrimitive.content)
        assertEquals("sesion_no_encontrada", gone.error)
    }

    @Test
    fun `folders come with their sessions, and every change says only what it changes`() = runTest {
        val kept = """{"carpeta_id":"f1","nombre":"Casa","posicion":-3,"sesiones":["s1"]}"""
        respond(200, """{"carpetas":[$kept]}""")
        repeat(2) { respond(200, """{"carpeta":$kept}""") }
        server.enqueue(MockResponse.Builder().code(204).build())
        repeat(2) { respond(200, """{"session_id":"s1","carpeta_id":null}""") }
        val folder = RemoteFolder("f1", "Casa", -3, listOf("s1"))

        assertEquals(listOf(folder), api.folders().ok())
        assertEquals(folder, api.createFolder("f1", "Casa", -3).ok())
        assertEquals(folder, api.changeFolder("f1", name = "Casa").ok())
        assertEquals(Unit, api.deleteFolder("f1").ok())
        assertEquals(Unit, api.fileSession("s1", "f1").ok())
        assertEquals(Unit, api.fileSession("s1", null).ok())

        val asked = List(6) { server.takeRequest() }.map { Triple(it.method, it.url.encodedPath, it.body?.utf8().orEmpty()) }
        assertEquals(
            listOf(
                Triple("GET", "/v1/folders", ""),
                Triple("POST", "/v1/folders", """{"carpeta_id":"f1","nombre":"Casa","posicion":-3}"""),
                Triple("PATCH", "/v1/folders/f1", """{"nombre":"Casa"}"""),
                Triple("DELETE", "/v1/folders/f1", ""),
                Triple("PUT", "/v1/sessions/s1/folder", """{"carpeta_id":"f1"}"""),
                Triple("PUT", "/v1/sessions/s1/folder", """{"carpeta_id":null}"""),
            ),
            asked,
        )
    }

    @Test
    fun `messages pages with before and limit and parses attachments and tool calls`() = runTest {
        respond(
            200,
            """{"mensajes":[
                {"id":42,"role":"user","content":"hola","timestamp":"2026-12-01T10:00:00+00:00",
                 "adjuntos":[{"file_id":"f1","nombre":"foto.jpg","mime":"image/jpeg","tamano":1234}]},
                {"id":41,"role":"assistant","content":"","timestamp":null,
                 "tool_calls":[{"id":"c1","function":{"name":"memory"}}]},
                {"id":40,"role":"tool_result","content":"ok","timestamp":null,"tool_call_id":"c1","tool_ok":false}],
               "siguiente":null}""",
        )

        val page = api.messages("01J2", before = 43, limit = 3).ok()

        val url = server.takeRequest().url
        assertEquals("/v1/sessions/01J2/messages", url.encodedPath)
        assertEquals("43", url.queryParameter("before"))
        assertEquals("3", url.queryParameter("limit"))
        assertNull(page.next)
        assertEquals(listOf(42L, 41L, 40L), page.messages.map { it.id })
        assertEquals(Attachment("f1", "foto.jpg", "image/jpeg", 1234), page.messages[0].attachments.single())
        assertEquals("c1", page.messages[1].toolCalls!!.single()["id"]!!.jsonPrimitive.content)
        assertEquals("c1", page.messages[2].toolCallId)
        assertEquals(false, page.messages[2].toolOk)
    }

    @Test
    fun `messages exposes the next page cursor`() = runTest {
        respond(200, """{"mensajes":[{"id":40,"role":"user","content":"x"}],"siguiente":40}""")

        assertEquals(40L, api.messages("01J2", limit = 1).ok().next)
    }

    @Test
    fun `messages without a cursor omits before`() = runTest {
        respond(200, """{"mensajes":[],"siguiente":null}""")

        api.messages("01J2").ok()

        val url = server.takeRequest().url
        assertNull(url.queryParameter("before"))
        assertNull(url.queryParameter("limit"))
    }

    @Test
    fun `a slash command the server answered reads as a command`() = runTest {
        respond(200, """{"estado":"comando"}""")

        assertEquals(SendState.COMMAND, api.sendText("01J2", "/backup export").ok().state)
    }

    @Test
    fun `sendText posts json texto and returns the accepted state`() = runTest {
        respond(202, """{"estado":"encolado"}""")

        val sent = api.sendText("01J2", "¿qué tal?").ok()

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/sessions/01J2/messages", request.url.encodedPath)
        assertTrue(request.headers["Content-Type"]!!.startsWith("application/json"))
        assertEquals("¿qué tal?", request.json()["texto"]!!.jsonPrimitive.content)
        assertEquals(SendState.QUEUED, sent.state)
    }

    @Test
    fun `a message sent again says whether the agent has still to read it`() = runTest {
        respond(202, """{"estado":"duplicado","mensaje_id":7,"client_message_id":"c1","entrega":"encolado"}""")

        assertEquals(SendResult(SendState.DUPLICATE, messageId = 7, delivery = Message.QUEUED), api.sendText("01J2", "x").ok())
    }

    @Test
    fun `withdraw names the messages and returns the ones taken back`() = runTest {
        respond(200, """{"retirados":["c1","c2"]}""")

        assertEquals(listOf("c1", "c2"), api.withdraw("01J2", listOf("c1", "c2")).ok())

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/sessions/01J2/messages/withdraw", request.url.encodedPath)
        assertEquals("""{"client_message_ids":["c1","c2"]}""", request.body!!.utf8())
    }

    @Test
    fun `sendText with a rewind point sends rebobinar_desde next to texto`() = runTest {
        respond(202, """{"estado":"iniciado"}""")

        api.sendText("01J2", "otra", rewindFrom = 17).ok()

        val json = server.takeRequest().json()
        assertEquals("otra", json["texto"]!!.jsonPrimitive.content)
        assertEquals("17", json["rebobinar_desde"]!!.jsonPrimitive.content)
    }

    @Test
    fun `sendText without a rewind point sends only texto`() = runTest {
        respond(202, """{"estado":"iniciado"}""")

        api.sendText("01J2", "hola").ok()

        assertEquals(setOf("texto"), server.takeRequest().json().keys)
    }

    @Test
    fun `sendMultipart with a rewind point adds the rebobinar_desde field`() = runTest {
        respond(202, """{"estado":"iniciado"}""")

        api.sendMultipart("01J2", text = "otra", rewindFrom = 17).ok()

        val body = server.takeRequest().body!!.utf8()
        assertTrue(body.contains("name=\"rebobinar_desde\""), body)
        assertTrue(body.contains("17"), body)
    }

    @Test
    fun `sendMultipart without a rewind point has no rebobinar_desde field`() = runTest {
        respond(202, """{"estado":"iniciado"}""")

        api.sendMultipart("01J2", text = "hola").ok()

        assertTrue(!server.takeRequest().body!!.utf8().contains("rebobinar_desde"))
    }

    @Test
    fun `a rewind refused by the server comes back typed`() = runTest {
        respond(409, """{"error":"turno_en_curso"}""")

        val error = assertIs<ApiResult.HttpError>(api.sendText("01J2", "otra", rewindFrom = 3))

        assertEquals(409, error.status)
        assertEquals("turno_en_curso", error.error)
    }

    @Test
    fun `sendMultipart uploads texto files and returns stored attachments`() = runTest {
        respond(
            202,
            """{"estado":"iniciado","adjuntos":[{"file_id":"f9","nombre":"a.pdf","mime":"application/pdf","tamano":3}]}""",
        )
        val pdf = Upload("a.pdf", "application/pdf", "pdf".toByteArray().toRequestBody("application/pdf".toMediaType()))

        val sent = api.sendMultipart("01J2", text = "mirá esto", files = listOf(pdf)).ok()

        val request = server.takeRequest()
        assertTrue(request.headers["Content-Type"]!!.startsWith("multipart/form-data"))
        val body = request.body!!.utf8()
        assertTrue(body.contains("name=\"texto\""), body)
        assertTrue(body.contains("mirá esto"), body)
        assertTrue(body.contains("name=\"files[]\"; filename=\"a.pdf\""), body)
        assertEquals(SendState.STARTED, sent.state)
        assertEquals("f9", sent.attachments.single().fileId)
    }

    @Test
    fun `sendMultipart with a voice note uses the voz part and keeps the warning`() = runTest {
        respond(202, """{"estado":"depositado","aviso":"transcripcion_fallida"}""")
        val voice = Upload("nota.m4a", "audio/mp4", "aac".toByteArray().toRequestBody("audio/mp4".toMediaType()))

        val sent = api.sendMultipart("01J2", voice = voice).ok()

        val body = server.takeRequest().body!!.utf8()
        assertTrue(body.contains("name=\"voz\"; filename=\"nota.m4a\""), body)
        assertTrue(!body.contains("name=\"texto\""), body)
        assertEquals(SendState.DEPOSITED, sent.state)
        assertEquals("transcripcion_fallida", sent.warning)
    }

    @Test
    fun `sendMultipart without text files or voice is rejected without a request`() = runTest {
        val error = assertIs<ApiResult.HttpError>(api.sendMultipart("01J2"))

        assertEquals(422, error.status)
        assertEquals(ApiResult.INVALID_REQUEST, error.error)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `sendMultipart rejects a voice note combined with files like the server does`() = runTest {
        val part = Upload("a", "audio/mp4", "a".toByteArray().toRequestBody("audio/mp4".toMediaType()))

        val error = assertIs<ApiResult.HttpError>(api.sendMultipart("01J2", files = listOf(part), voice = part))

        assertEquals(ApiResult.INVALID_REQUEST, error.error)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `an unknown send state is kept as unknown instead of failing`() = runTest {
        respond(202, """{"estado":"algo_nuevo"}""")

        assertEquals(SendState.UNKNOWN, api.sendText("01J2", "hola").ok().state)
    }

    @Test
    fun `cancel and markRead hit their routes`() = runTest {
        respond(200, """{"cancelado":true}""")
        respond(200, """{"session_id":"01J2","no_leidos":0}""")

        assertEquals(true, api.cancel("01J2").ok())
        assertEquals(0, api.markRead("01J2", seq = 77).ok())

        assertEquals("/v1/sessions/01J2/cancel", server.takeRequest().url.encodedPath)
        val read = server.takeRequest()
        assertEquals("/v1/sessions/01J2/read", read.url.encodedPath)
        assertEquals("77", read.json()["seq"]!!.jsonPrimitive.content)
    }

    // --- delete (diseño §8) ---------------------------------------------------------------

    @Test
    fun `deleteSession without a choice surfaces sin_consolidar with the pending count`() = runTest {
        respond(
            409,
            """{"error":"sin_consolidar","detalle":"La sesión tiene mensajes sin consolidar en la memoria.","pendientes":3}""",
        )

        val error = assertIs<ApiResult.HttpError>(api.deleteSession("01J2", consolidate = null))

        assertNull(server.takeRequest().url.queryParameter("consolidar"))
        assertEquals(409, error.status)
        assertEquals("sin_consolidar", error.error)
        assertEquals(3, error.pending)
    }

    @Test
    fun `deleteSession maps the user's choice to consolidar si or no`() = runTest {
        respond(200, """{"session_id":"01J2","consolidado":true}""")
        respond(200, """{"session_id":"01J2","consolidado":false}""")

        assertEquals(true, api.deleteSession("01J2", consolidate = true).ok())
        assertEquals(false, api.deleteSession("01J2", consolidate = false).ok())

        val learn = server.takeRequest()
        assertEquals("DELETE", learn.method)
        assertEquals("si", learn.url.queryParameter("consolidar"))
        assertEquals("no", server.takeRequest().url.queryParameter("consolidar"))
    }

    @Test
    fun `deleteEphemeral accepts 204 and maps 404`() = runTest {
        server.enqueue(MockResponse.Builder().code(204).build())
        respond(404, """{"error":"efimera_no_encontrada","detalle":"La conversación efímera no existe."}""")

        api.deleteEphemeral("eph_12345678").ok()
        val missing = assertIs<ApiResult.HttpError>(api.deleteEphemeral("eph_87654321"))

        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/v1/ephemeral/eph_12345678", request.url.encodedPath)
        assertEquals("efimera_no_encontrada", missing.error)
    }

    // --- device tools -------------------------------------------------------------------

    @Test
    fun `announceToolset puts the declarations and the grants and returns what was accepted and ignored`() = runTest {
        respond(
            200,
            """{"tools":["notify","send_sms"],"agents":{"dev":{"tools":["notify","send_sms"],"shared_with_operators":true}},""" +
                """"ignored":{"tools":[{"name":"x","reason":"invalid_name"}],"agents":["ghost"],"grants":{"dev":[{"name":"x","reason":"not_declared"}]}}}""",
        )

        val answer = api.announceToolset(
            DeviceToolset("android", DeviceToolCatalog.phone),
            "Ana's phone",
            mapOf(
                "dev" to AgentToolGrant(setOf(DeviceTool.NOTIFY, DeviceTool.SEND_SMS), smsSilent = true, sharedWithOperators = true),
                "ghost" to AgentToolGrant(setOf(DeviceTool.GET_LOCATION)),
            ),
        ).ok()

        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/v1/device/toolset", request.url.encodedPath)
        assertEquals("Bearer device-token", request.headers["Authorization"])
        val body = request.json()
        assertEquals(setOf("platform", "name", "tools", "agents"), body.keys)
        assertEquals("Ana's phone", body["name"]!!.jsonPrimitive.content)
        assertEquals("android", body["platform"]!!.jsonPrimitive.content)
        assertEquals(DeviceToolCatalog.phone.map { it.name }, body["tools"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content })
        val agents = body["agents"]!!.jsonObject
        assertEquals(setOf("dev", "ghost"), agents.keys)
        val dev = agents["dev"]!!.jsonObject
        // sms_silent and sms_contacts_only never go on the wire (S3).
        assertEquals(setOf("tools", "shared_with_operators"), dev.keys)
        assertEquals(setOf("notify", "send_sms"), dev["tools"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet())
        assertEquals(true, dev["shared_with_operators"]!!.jsonPrimitive.boolean)
        assertEquals(false, agents["ghost"]!!.jsonObject["shared_with_operators"]!!.jsonPrimitive.boolean)
        assertEquals(mapOf("dev" to setOf("notify", "send_sms")), answer.accepted)
        assertEquals(listOf("ghost"), answer.ignoredAgents)
    }

    @Test
    fun `announceToolset sends every field of a declaration, also the false ones`() = runTest {
        respond(200, """{"tools":[],"agents":{},"ignored":{"tools":[],"agents":[],"grants":{}}}""")

        api.announceToolset(DeviceToolset("macos", listOf(DeviceToolCatalog.computer.first().copy(shareable = false))), "Mac", emptyMap()).ok()

        val body = server.takeRequest().json()
        assertEquals(0, body["agents"]!!.jsonObject.size)
        val tool = body["tools"]!!.jsonArray.single().jsonObject
        assertEquals(false, tool["shareable"]!!.jsonPrimitive.boolean)
        assertEquals(true, tool["interruptible"]!!.jsonPrimitive.boolean)
        assertEquals("timeout", tool["timeout_arg"]!!.jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun `announceToolset surfaces an older server as a typed 404 or 405`() = runTest {
        respond(404, """{"error":"no_encontrado","detalle":"x"}""")
        respond(405, """{"error":"metodo_no_permitido","detalle":"x"}""")
        val toolset = DeviceToolset("android", DeviceToolCatalog.phone)

        assertEquals(404, assertIs<ApiResult.HttpError>(api.announceToolset(toolset, "Pixel", emptyMap())).status)
        assertEquals(405, assertIs<ApiResult.HttpError>(api.announceToolset(toolset, "Pixel", emptyMap())).status)
    }

    @Test
    fun `the devices of the user come with what each grants the agent`() = runTest {
        respond(
            200,
            """{"devices":[{"id":"mac","name":"Mac","platform":"macos","connected":true,"current":true,"tools":[]},""" +
                """{"id":"old","name":"Tablet","platform":null,"connected":false,"current":false,"tools":["fridge_temperature"]}]}""",
        )

        val devices = api.devices("dev").ok()

        assertEquals(
            listOf(
                UserDevice("mac", "Mac", "macos", connected = true, current = true),
                UserDevice("old", "Tablet", tools = listOf("fridge_temperature")),
            ),
            devices,
        )
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/v1/devices", request.url.encodedPath)
        assertEquals("dev", request.url.queryParameter("agent_id"))
    }

    @Test
    fun `what other operators share comes after the devices of the user, with its owner`() = runTest {
        respond(
            200,
            """{"devices":[{"id":"mac","name":"Mac","current":true}],"shared_devices":[{"id":"px","name":"Pixel","platform":"android",""" +
                """"connected":true,"tools":["get_location"],"owner":{"id":"ana","name":"Ana"}}]}""",
        )

        val devices = api.devices("dev").ok()

        assertEquals(
            listOf(
                UserDevice("mac", "Mac", current = true),
                UserDevice("px", "Pixel", "android", connected = true, tools = listOf("get_location"), owner = UserDevice.Owner("ana", "Ana")),
            ),
            devices,
        )
        assertEquals(listOf("Mac", "Pixel (Ana)"), devices.map { it.label })
    }

    @Test
    fun `without an agent the devices come with when each was last used`() = runTest {
        respond(200, """{"devices":[{"id":"old","name":"Tablet","last_used":"2026-10-03T08:00:00Z"},{"id":"new","name":"Pixel","last_used":null}]}""")

        val devices = api.devices().ok()

        assertEquals(listOf("2026-10-03T08:00:00Z", null), devices.map { it.lastUsed })
        assertNull(server.takeRequest().url.query)
    }

    @Test
    fun `a device is removed by its id`() = runTest {
        respond(204, "")
        respond(404, """{"error":"dispositivo_no_encontrado","detalle":"x"}""")

        api.removeDevice("old").ok()
        assertEquals("dispositivo_no_encontrado", assertIs<ApiResult.HttpError>(api.removeDevice("old")).error)

        val request = server.takeRequest()
        assertEquals("DELETE" to "/v1/devices/old", request.method to request.url.encodedPath)
    }

    @Test
    fun `the devices of a session are read and replaced whole`() = runTest {
        respond(200, """{"device_ids":["phone"]}""")
        respond(200, """{"device_ids":[]}""")
        respond(404, """{"error":"dispositivo_no_encontrado","detalle":"x"}""")

        assertEquals(listOf("phone"), api.sessionDevices("s1").ok())
        assertEquals(emptyList(), api.chooseSessionDevices("s1", emptyList()).ok())
        assertEquals("dispositivo_no_encontrado", assertIs<ApiResult.HttpError>(api.chooseSessionDevices("s1", listOf("x"))).error)

        val asked = List(3) { server.takeRequest() }.map { Triple(it.method, it.url.encodedPath, it.body?.utf8().orEmpty()) }
        assertEquals(
            listOf(
                Triple("GET", "/v1/sessions/s1/devices", ""),
                Triple("PUT", "/v1/sessions/s1/devices", """{"device_ids":[]}"""),
                Triple("PUT", "/v1/sessions/s1/devices", """{"device_ids":["x"]}"""),
            ),
            asked,
        )
    }

    @Test
    fun `a server that retired the flat set has emptied it all the same`() = runTest {
        respond(410, """{"error":"anuncio_retirado","detalle":"x"}""")

        api.clearLegacyDeviceTools().ok()
    }

    @Test
    fun `clearLegacyDeviceTools puts an empty flat set on the old route`() = runTest {
        respond(200, """{"tools":[],"shared_with_operators":false}""")

        api.clearLegacyDeviceTools().ok()

        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/v1/device/tools", request.url.encodedPath)
        assertEquals("""{"tools":[]}""", request.body!!.utf8())
    }

    @Test
    fun `answerDeviceToolCall posts an ok result and accepts 204`() = runTest {
        server.enqueue(MockResponse.Builder().code(204).build())

        api.answerDeviceToolCall("call_1-x", DeviceToolOutcome.Ok(buildJsonObject { put("shown", true) })).ok()

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/device/tool-calls/call_1-x", request.url.encodedPath)
        assertEquals("Bearer device-token", request.headers["Authorization"])
        assertEquals(setOf("status", "result"), request.json().keys)
        assertEquals("ok", request.json()["status"]!!.jsonPrimitive.content)
        assertEquals(true, request.json()["result"]!!.jsonObject["shown"]!!.jsonPrimitive.boolean)
        assertNull(request.json()["error"])
    }

    @Test
    fun `answerDeviceToolCall posts an error with its detail, and omits a null detail`() = runTest {
        server.enqueue(MockResponse.Builder().code(204).build())
        server.enqueue(MockResponse.Builder().code(204).build())

        api.answerDeviceToolCall("c1", DeviceToolOutcome.Error("invalid_args", "to is empty")).ok()
        api.answerDeviceToolCall("c2", DeviceToolOutcome.Error("tool_disabled")).ok()

        val first = server.takeRequest().json()
        assertEquals("error", first["status"]!!.jsonPrimitive.content)
        assertEquals("invalid_args", first["error"]!!.jsonPrimitive.content)
        assertEquals("to is empty", first["detail"]!!.jsonPrimitive.content)
        assertNull(first["result"])
        val second = server.takeRequest().json()
        assertEquals("tool_disabled", second["error"]!!.jsonPrimitive.content)
        assertNull(second["detail"])
    }

    @Test
    fun `answerDeviceToolCall uploads a capture as the raw jpeg`() = runTest {
        server.enqueue(MockResponse.Builder().code(204).build())

        api.answerDeviceToolCall("c1", DeviceToolOutcome.Image(byteArrayOf(-1, -40, -1, 7))).ok()

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/device/tool-calls/c1/image", request.url.encodedPath)
        assertEquals("image/jpeg", request.headers["Content-Type"])
        assertEquals(listOf<Byte>(-1, -40, -1, 7), request.body!!.toByteArray().toList())
    }

    @Test
    fun `answerDeviceToolCall maps unknown and already resolved calls to typed errors`() = runTest {
        respond(404, """{"error":"llamada_desconocida","detalle":"x"}""")
        respond(409, """{"error":"llamada_resuelta","detalle":"x"}""")
        val outcome = DeviceToolOutcome.Error("tool_disabled")

        val unknown = assertIs<ApiResult.HttpError>(api.answerDeviceToolCall("c1", outcome))
        val resolved = assertIs<ApiResult.HttpError>(api.answerDeviceToolCall("c1", outcome))

        assertEquals(404 to "llamada_desconocida", unknown.status to unknown.error)
        assertEquals(409 to "llamada_resuelta", resolved.status to resolved.error)
    }

    @Test
    fun `answerDeviceToolCall refuses a call id that is not one path segment`() = runTest {
        val outcome = DeviceToolOutcome.Error("tool_disabled")
        for (bad in listOf("a/b", "..", "", "x?y")) {
            assertEquals(ApiResult.INVALID_REQUEST, assertIs<ApiResult.HttpError>(api.answerDeviceToolCall(bad, outcome)).error, bad)
        }
        assertEquals(0, server.requestCount)
    }

    // --- files --------------------------------------------------------------------------

    @Test
    fun `downloadFile returns bytes, mime and the server file name`() = runTest {
        server.enqueue(
            MockResponse.Builder().code(200).body("JPEGDATA")
                .addHeader("Content-Type", "image/jpeg")
                .addHeader("Content-Disposition", "inline; filename=\"foto.jpg\"")
                .build(),
        )

        val file = api.downloadFile("f1").ok()

        val request = server.takeRequest()
        assertEquals("/v1/files/f1", request.url.encodedPath)
        assertEquals("Bearer device-token", request.headers["Authorization"])
        assertEquals("image/jpeg", file.mimeType)
        assertEquals("foto.jpg", file.fileName)
        assertEquals("JPEGDATA", file.bytes.decodeToString())
    }

    @Test
    fun `downloadFile decodes an RFC 5987 non-ascii file name`() = runTest {
        server.enqueue(
            MockResponse.Builder().code(200).body("x")
                .addHeader("Content-Type", "image/png")
                .addHeader("Content-Disposition", "inline; filename*=utf-8''%C3%B1and%C3%BA.png")
                .build(),
        )

        assertEquals("ñandú.png", api.downloadFile("f2").ok().fileName)
    }

    @Test
    fun `downloadFile without content disposition has no file name`() = runTest {
        server.enqueue(MockResponse.Builder().code(200).body("x").build())

        assertNull(api.downloadFile("f3").ok().fileName)
    }

    @Test
    fun `downloadFileTo streams the body into the target file and reports mime, name and size`() = runTest {
        server.enqueue(
            MockResponse.Builder().code(200).body("JPEGDATA")
                .addHeader("Content-Type", "image/jpeg")
                .addHeader("Content-Disposition", "inline; filename=\"foto.jpg\"")
                .build(),
        )
        val target = java.io.File.createTempFile("download", ".part").apply { deleteOnExit() }

        val info = api.downloadFileTo("f1", target).ok()

        assertEquals("/v1/files/f1", server.takeRequest().url.encodedPath)
        assertEquals("image/jpeg", info.mimeType)
        assertEquals("foto.jpg", info.fileName)
        assertEquals(8L, info.size)
        assertEquals("JPEGDATA", target.readText())
    }

    @Test
    fun `downloadFileTo with an HTTP error leaves the target untouched`() = runTest {
        respond(404, """{"error":"archivo_no_encontrado"}""")
        val target = java.io.File.createTempFile("download", ".part").apply { deleteOnExit() }

        assertIs<ApiResult.HttpError>(api.downloadFileTo("f1", target))

        assertEquals(0L, target.length())
    }

    @Test
    fun `downloadFileTo rejects an invalid file id without a request`() = runTest {
        val target = java.io.File.createTempFile("download", ".part").apply { deleteOnExit() }

        assertEquals(ApiResult.INVALID_REQUEST, assertIs<ApiResult.HttpError>(api.downloadFileTo("../x", target)).error)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `an attachment without media metadata parses with null dimensions and duration`() {
        val attachment = InakiApi.JSON.decodeFromString(
            Attachment.serializer(),
            """{"file_id":"f1","nombre":"foto.jpg","mime":"image/jpeg","tamano":1234}""",
        )

        assertNull(attachment.width)
        assertNull(attachment.height)
        assertNull(attachment.durationMs)
    }

    @Test
    fun `an attachment with media metadata keeps width, height and duration`() {
        val attachment = InakiApi.JSON.decodeFromString(
            Attachment.serializer(),
            """{"file_id":"f1","nombre":"a.mp3","mime":"audio/mpeg","tamano":9,"ancho":640,"alto":480,"duracion_ms":61000}""",
        )

        assertEquals(640, attachment.width)
        assertEquals(480, attachment.height)
        assertEquals(61_000L, attachment.durationMs)
        // The device copy of the history is this JSON again: the keys survive the round trip.
        val again = InakiApi.JSON.decodeFromString(Attachment.serializer(), InakiApi.JSON.encodeToString(Attachment.serializer(), attachment))
        assertEquals(attachment, again)
    }

    // --- error envelope (S3) ----------------------------------------------------------

    @Test
    fun `rate limit keeps Retry-After seconds`() = runTest {
        respond(
            429,
            """{"error":"limite_excedido","detalle":"Demasiadas peticiones: reintentá en unos segundos."}""",
            "Retry-After" to "12",
        )

        val error = assertIs<ApiResult.HttpError>(api.listSessions())

        assertEquals("limite_excedido", error.error)
        assertEquals(12L, error.retryAfterSeconds)
    }

    @Test
    fun `a non-json error body is reported with a stable client class`() = runTest {
        server.enqueue(
            MockResponse.Builder().code(502).body("<html>Bad gateway</html>")
                .addHeader("Content-Type", "text/html").build(),
        )

        val error = assertIs<ApiResult.HttpError>(api.me())

        assertEquals(502, error.status)
        assertEquals(ApiResult.UNPARSEABLE_RESPONSE, error.error)
    }

    @Test
    fun `a malformed success body is reported as unparseable`() = runTest {
        respond(200, """{"usuario":"not an object"}""")

        val error = assertIs<ApiResult.HttpError>(api.me())

        assertEquals(200, error.status)
        assertEquals(ApiResult.UNPARSEABLE_RESPONSE, error.error)
    }

    @Test
    fun `a non-numeric pendientes does not break the error envelope`() = runTest {
        respond(409, """{"error":"sin_consolidar","detalle":"x","pendientes":{"n":3}}""")

        val error = assertIs<ApiResult.HttpError>(api.deleteSession("01J2", consolidate = null))

        assertEquals("sin_consolidar", error.error)
        assertNull(error.pending)
    }

    // --- identifiers (review R1-001 / R3-003) ---------------------------------------------

    @Test
    fun `identifiers that could escape their path segment are rejected without a request`() = runTest {
        for (bad in listOf("a/b", "..", ".", "", "x?y", "a%2Fb")) {
            assertEquals(ApiResult.INVALID_REQUEST, assertIs<ApiResult.HttpError>(api.messages(bad)).error, bad)
            assertEquals(ApiResult.INVALID_REQUEST, assertIs<ApiResult.HttpError>(api.downloadFile(bad)).error, bad)
            assertEquals(ApiResult.INVALID_REQUEST, assertIs<ApiResult.HttpError>(api.deleteEphemeral(bad)).error, bad)
        }

        assertEquals(0, server.requestCount)
    }

    @Test
    fun `server-shaped identifiers go through as a single segment`() = runTest {
        respond(200, """{"mensajes":[],"siguiente":null}""")

        api.messages("0193a5b2c4d1e2f3a4b5c6d7").ok()

        assertEquals("/v1/sessions/0193a5b2c4d1e2f3a4b5c6d7/messages", server.takeRequest().url.encodedPath)
    }

    @Test
    fun `an unreachable server is a network error`() = runTest {
        val url = server.url("/")
        server.close()
        val offline = InakiApi(url, OkHttpClient()) { "t" }

        assertIs<ApiResult.NetworkError>(offline.me())
    }

    // --- agent avatars (agent-avatar S9) ------------------------------------------------------

    private fun tempDir() = java.nio.file.Files.createTempDirectory("avatar").toFile().apply { deleteOnExit() }

    @Test
    fun `Agent parses with and without avatar`() {
        val with = InakiApi.JSON.decodeFromString<Agent>("""{"id":"a","nombre":"A","avatar":"0123456789ab"}""")
        val none = InakiApi.JSON.decodeFromString<Agent>("""{"id":"a","nombre":"A","avatar":null}""")
        val old = InakiApi.JSON.decodeFromString<Agent>("""{"id":"a","nombre":"A"}""")
        assertEquals("0123456789ab", with.avatar)
        assertNull(none.avatar)
        assertNull(old.avatar)
    }

    @Test
    fun `downloadAgentAvatarTo writes the file and returns the etag version`() = runTest {
        server.enqueue(MockResponse.Builder().code(200).body("WEBP").addHeader("Content-Type", "image/webp").addHeader("ETag", "\"0123456789ab\"").build())
        val target = java.io.File(tempDir(), "a.dl")

        val got = api.downloadAgentAvatarTo("agent-1", target, etag = null).ok()

        val request = server.takeRequest()
        assertEquals("/v1/agents/agent-1/avatar", request.url.encodedPath)
        assertEquals("Bearer device-token", request.headers["Authorization"])
        assertNull(request.headers["If-None-Match"])
        assertEquals(AvatarDownload.Fresh("0123456789ab", 4L), got)
        assertEquals("WEBP", target.readText())
        assertEquals(listOf("a.dl"), target.parentFile.list()!!.toList())
    }

    @Test
    fun `downloadAgentAvatarTo sends If-None-Match and a 304 keeps the file`() = runTest {
        server.enqueue(MockResponse.Builder().code(304).build())
        val target = java.io.File(tempDir(), "a.dl").apply { writeText("OLD") }

        val got = api.downloadAgentAvatarTo("agent-1", target, etag = "0123456789ab").ok()

        assertEquals("\"0123456789ab\"", server.takeRequest().headers["If-None-Match"])
        assertEquals(AvatarDownload.NotModified, got)
        assertEquals("OLD", target.readText())
    }

    @Test
    fun `downloadAgentAvatarTo treats 404 as no avatar and writes nothing`() = runTest {
        respond(404, """{"error":"avatar_no_encontrado","detalle":"x"}""")
        val dir = tempDir()

        assertNull(api.downloadAgentAvatarTo("agent-1", java.io.File(dir, "a.dl"), null).ok())
        assertEquals(emptyList(), dir.list()!!.toList())
    }

    @Test
    fun `downloadAgentAvatarTo without an etag header leaves no file and fails as unparseable`() = runTest {
        server.enqueue(MockResponse.Builder().code(200).body("WEBP").build())
        val dir = tempDir()

        val error = assertIs<ApiResult.HttpError>(api.downloadAgentAvatarTo("agent-1", java.io.File(dir, "a.dl"), null))

        assertEquals(ApiResult.UNPARSEABLE_RESPONSE, error.error)
        assertEquals(emptyList(), dir.list()!!.toList())
    }

    @Test
    fun `avatar calls url-encode the agent id and reject invalid ones`() = runTest {
        val error = assertIs<ApiResult.HttpError>(api.deleteAgentAvatar("../x"))
        assertEquals(ApiResult.INVALID_REQUEST, error.error)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `uploadAgentAvatar sends the raw bytes with their content type and returns the version`() = runTest {
        respond(200, """{"avatar":"aaaaaaaaaaaa"}""")

        val version = api.uploadAgentAvatar("agent-1", byteArrayOf(1, 2, 3), "image/png").ok()

        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/v1/agents/agent-1/avatar", request.url.encodedPath)
        assertEquals("Bearer device-token", request.headers["Authorization"])
        assertEquals("image/png", request.headers["Content-Type"])
        assertEquals(listOf<Byte>(1, 2, 3), request.body!!.toByteArray().toList())
        assertEquals("aaaaaaaaaaaa", version)
    }

    @Test
    fun `uploadAgentAvatar failures map to avatar problems`() = runTest {
        respond(403, """{"error":"solo_operadores","detalle":"x"}""")
        respond(400, """{"error":"imagen_invalida","detalle":"x"}""")
        respond(413, """{"error":"avatar_demasiado_grande","detalle":"x"}""")
        respond(500, """{"error":"interno","detalle":"x"}""")

        val problems = (1..4).map { AvatarProblem.of(assertIs<ApiResult.HttpError>(api.uploadAgentAvatar("a", byteArrayOf(1), "image/png"))) }

        assertEquals(listOf(AvatarProblem.NOT_OPERATOR, AvatarProblem.INVALID_IMAGE, AvatarProblem.TOO_LARGE, null), problems)
    }

    @Test
    fun `deleteAgentAvatar sends DELETE and accepts 204`() = runTest {
        server.enqueue(MockResponse.Builder().code(204).build())

        api.deleteAgentAvatar("agent-1").ok()

        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/v1/agents/agent-1/avatar", request.url.encodedPath)
        assertEquals("Bearer device-token", request.headers["Authorization"])
    }
}
