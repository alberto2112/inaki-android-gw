package dev.inaki.core.artifacts

import dev.inaki.core.api.Attachment
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** artifacts-iart: what is an artifact, and how a package is unpacked and checked before it is shown. */
class ArtifactStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private var now = 1_000_000L
    private val root by lazy { tmp.newFolder("artifacts") }
    private fun store(keep: Int = 20, maxBytes: Long = 1024 * 1024) =
        ArtifactStore(root, keep = keep, maxBytes = maxBytes, clock = { now })

    private fun zip(vararg entries: Pair<String, String>): File {
        val file = File(tmp.root, "pkg-${System.nanoTime()}.iart")
        ZipOutputStream(file.outputStream()).use { out ->
            entries.forEach { (name, body) ->
                out.putNextEntry(ZipEntry(name))
                out.write(body.toByteArray())
                out.closeEntry()
            }
        }
        return file
    }

    private val page = "index.html" to "<h1>hola</h1>"

    @Test
    fun `an artifact is told by its mime, or by its extension when the mime was lost`() {
        assertTrue(Attachment("f", "grafico.iart", ArtifactFormat.MIME, 1).isArtifact)
        assertTrue(Attachment("f", "grafico", "application/vnd.inaki.artifact+zip; charset=binary", 1).isArtifact)
        assertTrue(Attachment("f", "GRAFICO.IART", "application/octet-stream", 1).isArtifact)
        assertFalse(Attachment("f", "fotos.zip", "application/zip", 1).isArtifact)
        assertFalse(Attachment("f", "index.html", "text/html", 1).isArtifact)
    }

    @Test
    fun `a valid package is unpacked with its assets under their relative paths`() {
        val result = store().open("srv/f1", zip(page, "assets/app.js" to "go()", "assets/css/site.css" to "body{}"))

        val ready = assertIs<ArtifactResult.Ready>(result)
        assertEquals("<h1>hola</h1>", File(ready.root, "index.html").readText())
        assertEquals("go()", File(ready.root, "assets/app.js").readText())
        assertEquals("body{}", File(ready.root, "assets/css/site.css").readText())
    }

    @Test
    fun `a package without index html at its root is refused and leaves nothing behind`() {
        val result = store().open("srv/f1", zip("site/index.html" to "<p>", "app.js" to ""))

        assertEquals(ArtifactResult.Invalid(ArtifactProblem.NO_INDEX), result)
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `an entry that climbs out of the folder is refused and nothing is written outside`() {
        val result = store().open("srv/f1", zip(page, "../../evil.txt" to "pwned"))

        assertEquals(ArtifactResult.Invalid(ArtifactProblem.UNSAFE_ENTRY), result)
        assertFalse(File(tmp.root, "evil.txt").exists())
        assertFalse(File(root.parentFile, "evil.txt").exists())
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `absolute paths, drives and backslashes are refused`() {
        listOf("/etc/passwd", "C:/x.txt", "assets\\..\\..\\x.txt", "a/../../x").forEach { name ->
            val result = store().open("srv/$name", zip(page, name to "x"))
            assertEquals(ArtifactResult.Invalid(ArtifactProblem.UNSAFE_ENTRY), result, name)
        }
        assertFalse(isSafeEntryName(""))
        assertTrue(isSafeEntryName("./assets/a.js"))
        assertTrue(isSafeEntryName("assets/..hidden/a.js"))
    }

    @Test
    fun `a file that is not a zip is unreadable`() {
        val junk = File(tmp.root, "junk.iart").apply { writeText("not a zip") }

        assertEquals(ArtifactResult.Invalid(ArtifactProblem.UNREADABLE), store().open("srv/junk", junk))
    }

    @Test
    fun `more bytes than allowed is too large`() {
        val big = "x".repeat(2_000)

        assertEquals(ArtifactResult.Invalid(ArtifactProblem.TOO_LARGE), store(maxBytes = 1_000).open("srv/f", zip(page, "big.txt" to big)))
    }

    @Test
    fun `the same key reuses the folder already unpacked`() {
        val first = assertIs<ArtifactResult.Ready>(store().open("srv/f1", zip(page)))
        File(first.root, "marker").writeText("kept")

        // A different package under the same key: the unpacked folder is what is shown.
        val second = assertIs<ArtifactResult.Ready>(store().open("srv/f1", zip("index.html" to "<h1>otro</h1>")))

        assertEquals(first.root, second.root)
        assertEquals("kept", File(second.root, "marker").readText())
        assertEquals("<h1>hola</h1>", File(second.root, "index.html").readText())
    }

    @Test
    fun `past the folders to keep, the least recently opened goes`() {
        val store = store(keep = 2)
        val a = assertIs<ArtifactResult.Ready>(store.open("a", zip(page))).root
        now += 10
        val b = assertIs<ArtifactResult.Ready>(store.open("b", zip(page))).root
        now += 10
        store.open("a", zip(page)) // opened again: now the newest
        now += 10
        val c = assertIs<ArtifactResult.Ready>(store.open("c", zip(page))).root

        assertTrue(a.isDirectory)
        assertFalse(b.exists())
        assertTrue(c.isDirectory)
    }

    @Test
    fun `a stream opened from another app is keyed by its content`() {
        val bytes = zip(page).readBytes()

        val first = assertIs<ArtifactResult.Ready>(store().open(bytes.inputStream()))
        val second = assertIs<ArtifactResult.Ready>(store().open(bytes.inputStream()))

        assertEquals(first.root, second.root)
        assertEquals(listOf(first.root.name), root.listFiles().orEmpty().map { it.name })
    }

    @Test
    fun `a plain zip opened from another app without index html is not shown`() {
        val bytes = zip("fotos/1.jpg" to "jpg").readBytes()

        assertEquals(ArtifactResult.Invalid(ArtifactProblem.NO_INDEX), store().open(bytes.inputStream()))
    }
}
