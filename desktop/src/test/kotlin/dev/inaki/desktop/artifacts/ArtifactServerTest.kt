package dev.inaki.desktop.artifacts

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** What a page gets from its server, and what nobody else does. */
class ArtifactServerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var server: ArtifactServer

    /** Keeps the cookies, like the page's view. */
    private val page = OkHttpClient.Builder().cookieJar(object : CookieJar {
        private var kept = emptyList<Cookie>()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) { kept = cookies }
        override fun loadForRequest(url: HttpUrl) = kept
    }).build()
    private val stranger = OkHttpClient()

    @Before
    fun serve() {
        folder.newFile("secret.txt").writeText("not yours")
        val root = folder.newFolder("page")
        root.resolve("index.html").writeText("<h1>Hello</h1>")
        root.resolve("a b/ñ").mkdirs()
        root.resolve("a b/ñ/app.js").writeText("run()")
        root.resolve("empty.css").writeText("")
        root.resolve("song.mp3").writeText("0123456789")
        server = ArtifactServer(root)
    }

    @After
    fun close() = server.close()

    private fun OkHttpClient.get(url: String, vararg headers: Pair<String, String>) =
        newCall(Request.Builder().url(url).apply { headers.forEach { header(it.first, it.second) } }.build()).execute()

    @Test
    fun `the page and its files are served, with a policy that keeps it here and on the secure web`() {
        page.get(server.start).use {
            assertEquals("<h1>Hello</h1>", it.body.string())
            assertEquals("/index.html", it.request.url.encodedPath)
            assertTrue(it.header("Content-Type")!!.startsWith("text/html"))
            val policy = it.header("Content-Security-Policy")!!
            assertTrue("https:" in policy && "'self'" in policy)
            assertTrue("http:" !in policy && "*" !in policy, policy)
        }
        page.get("${server.origin}/a b/ñ/app.js").use {
            assertEquals("run()", it.body.string())
            assertEquals("text/javascript", it.header("Content-Type"))
        }
        assertEquals("", page.get("${server.origin}/empty.css").use { it.body.string() })
        assertEquals(404, page.get("${server.origin}/other.html").use { it.code })
    }

    @Test
    fun `nothing is given to whoever did not open it here`() {
        assertEquals(403, stranger.get("${server.origin}/index.html").use { it.code })
        assertEquals(403, stranger.get("${server.origin}/index.html", "Cookie" to "other=1").use { it.code })
        page.get(server.start).close()
        // A site that makes its name lead to this computer.
        assertEquals(403, page.get("${server.origin}/index.html", "Host" to "evil.example").use { it.code })
    }

    @Test
    fun `nothing outside its folder is served`() {
        page.get(server.start).use { opened ->
            val sent = opened.priorResponse!!.header("Set-Cookie")!!.substringBefore(';')
            for (path in listOf("/../secret.txt", "/%2e%2e/secret.txt", "/a%20b/..%2f..%2fsecret.txt", "//etc/passwd", "/a%20b")) {
                val answer = Socket(InetAddress.getByName("127.0.0.1"), server.origin.substringAfterLast(':').toInt()).use {
                    it.getOutputStream().write("GET $path HTTP/1.1\r\nHost: ${server.origin.removePrefix("http://")}\r\nCookie: $sent\r\nConnection: close\r\n\r\n".toByteArray())
                    it.getInputStream().readBytes().decodeToString()
                }
                assertTrue(answer.startsWith("HTTP/1.1 40"), "$path: $answer")
            }
        }
    }

    @Test
    fun `sound and video are given in parts`() {
        page.get(server.start).close()
        fun part(range: String) = page.get("${server.origin}/song.mp3", "Range" to range).use { Triple(it.code, it.body.string(), it.header("Content-Range")) }
        assertEquals(Triple(206, "234", "bytes 2-4/10"), part("bytes=2-4"))
        assertEquals(Triple(206, "789", "bytes 7-9/10"), part("bytes=7-"))
        assertEquals(Triple(206, "89", "bytes 8-9/10"), part("bytes=-2"))
        assertEquals(Triple(206, "89", "bytes 8-9/10"), part("bytes=8-99"))
        assertEquals(416, part("bytes=10-").first)
        // What is not understood is ignored: the whole of it.
        assertEquals(200, part("bytes=1-2,4-5").first)
    }

    @Test
    fun `an artifact is always at the same address, so it finds what it saved, and another is not`() {
        assertEquals(artifactPort("home/s1/list.iart"), artifactPort("home/s1/list.iart"))
        assertNotEquals(artifactPort("home/s1/list.iart"), artifactPort("home/s1/game.iart"))
        assertTrue((0..500).map { artifactPort("$it") }.all { it in 20_000..48_999 })
    }

    @Test
    fun `when its address is taken it opens at another`() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { taken ->
            ArtifactServer(folder.root.resolve("page"), taken.localPort).use {
                assertNotEquals("http://127.0.0.1:${taken.localPort}", it.origin)
                assertEquals(200, page.get(it.start).use { answer -> answer.code })
            }
        }
    }

    @Test
    fun `closed, its address is free at once`() {
        val port = server.origin.substringAfterLast(':').toInt()
        page.get(server.start).close()
        server.close()
        assertFailsWith<IOException> { stranger.get(server.start).close() }
        ArtifactServer(folder.root.resolve("page"), port).use { assertEquals("http://127.0.0.1:$port", it.origin) }
    }
}
