package dev.inaki.desktop

import dev.inaki.core.api.RemoteFolder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import java.util.concurrent.CopyOnWriteArrayList

/** The folders of an Iñaki server, with the rules of the real one (`inaki/channels/gateway/folders.py`). */
class FolderServer(certificates: HandshakeCertificates) : AutoCloseable {
    private class Folder(val id: String, var name: String, var position: Int)

    private val folders = mutableListOf<Folder>()
    private val filed = mutableMapOf<String, String>()

    /** What changed it, one line each. */
    val changes = CopyOnWriteArrayList<String>()

    @Volatile
    var capable = true

    @Volatile
    var down = false

    /** Takes the next change, but its answer is lost on the way. */
    @Volatile
    var losesAnswer = false

    /** Runs while a request is being answered. */
    @Volatile
    var meanwhile: (String) -> Unit = {}

    private val web = MockWebServer().apply {
        useHttps(certificates.sslSocketFactory())
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (down) return error(503, "no_disponible")
                val answer = synchronized(folders) { answer(request) }
                meanwhile("${request.method} ${request.url.encodedPath}")
                if (request.method != "GET") {
                    changes += request.method!!
                    if (losesAnswer) {
                        losesAnswer = false
                        return error(503, "no_disponible")
                    }
                }
                return answer
            }
        }
        start()
    }

    val url get() = web.url("/").toString()

    /** What it has, as it tells it. */
    fun all(): List<RemoteFolder> = synchronized(folders) {
        folders.sortedWith(compareBy({ it.position }, { it.name }))
            .map { RemoteFolder(it.id, it.name, it.position, filed.filterValues { id -> id == it.id }.keys.sorted()) }
    }

    private fun json(code: Int, body: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun error(code: Int, error: String) = json(code, """{"error":"$error","detalle":""}""")

    private fun told(folder: RemoteFolder) =
        """{"carpeta_id":"${folder.id}","nombre":${JsonPrimitive(folder.name)},"posicion":${folder.position},"sesiones":[${folder.sessions.joinToString { "\"$it\"" }}]}"""

    private fun told(folder: Folder) = json(200, """{"carpeta":${told(all().first { it.id == folder.id })}}""")

    private fun answer(request: RecordedRequest): MockResponse {
        val path = request.url.pathSegments.drop(1)
        val body = request.body?.utf8()?.takeIf { it.isNotEmpty() }?.let { Json.parseToJsonElement(it).jsonObject } ?: JsonObject(emptyMap())
        val name = body["nombre"]?.jsonPrimitive?.content
        val position = body["posicion"]?.jsonPrimitive?.int
        return when {
            path == listOf("me") ->
                json(200, """{"usuario":{"id":"marta","nombre":"Marta","rol":"usuario"},"agentes":[],"capacidades":[${if (capable) "\"folders\"" else ""}]}""")
            !capable -> error(404, "no_encontrado")
            request.method == "GET" -> json(200, """{"carpetas":[${all().joinToString { told(it) }}]}""")
            request.method == "POST" -> {
                val id = body.getValue("carpeta_id").jsonPrimitive.content
                told(folders.firstOrNull { it.id == id } ?: folders.firstOrNull { it.name == name } ?: Folder(id, name!!, position!!).also { folders += it })
            }
            request.method == "PATCH" -> {
                val folder = folders.firstOrNull { it.id == path[1] } ?: return error(404, "carpeta_no_encontrada")
                if (folders.any { it !== folder && it.name == name }) return error(409, "carpeta_existente")
                name?.let { folder.name = it }
                position?.let { folder.position = it }
                told(folder)
            }
            request.method == "DELETE" -> {
                folders.removeAll { it.id == path[1] }
                filed.values.removeAll { it == path[1] }
                MockResponse.Builder().code(204).build()
            }
            else -> {
                val folder = body.getValue("carpeta_id").jsonPrimitive.contentOrNull
                if (folder != null && folders.none { it.id == folder }) return error(404, "carpeta_no_encontrada")
                if (folder == null) filed -= path[1] else filed[path[1]] = folder
                json(200, """{"session_id":"${path[1]}","carpeta_id":${folder?.let { "\"$it\"" }}}""")
            }
        }
    }

    override fun close() = web.close()
}
